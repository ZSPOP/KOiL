package com.llpop.koil

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.oil.CrudeOilEstimator
import com.llpop.koil.data.oil.KOiLUsdCnyRateRepository
import com.llpop.koil.data.oil.KOiLUsdCnyRateSnapshot
import com.llpop.koil.data.oil.KOiLUsdCnyRateSource
import com.llpop.koil.data.oil.OilPriceNetwork
import com.llpop.koil.data.oil.SingleDayReason
import com.llpop.koil.data.oil.SourceCodes
import com.llpop.koil.data.oil.KOiLUsdCnyRateResult
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.AppClock
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression for estimateDetailed's outcome classification (Robolectric: DataStore / Room need a real Context).
 *
 * It covers the reasoning chain behind the UI's empty states — a failure must carry a reason, otherwise "the FX rate was not fetched (numbers come once the snapshot lands)"
 * and "both EIA and Tencent are unavailable" can only collapse into one empty state in the UI:
 * - only the FX rate unavailable → FxUnavailable
 * - Tencent is down too → Unavailable
 * - FX available + Tencent available → Success (carrying the snapshot this run actually relied on, which the UI uses for the stale judgement instead of re-reading later)
 *
 * The FX rate is injected as a fake rather than read from the real repository: Robolectric cases in one configuration share the DataStore singleton,
 * so a cache written by another test class would let the "all failed" path read a value, and the result would drift with execution order.
 * The repository's own fetch / fallback chain is covered by [KOiLUsdCnyRateRepositoryTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class CrudeOilEstimatorOutcomeTest {

    private lateinit var db: AppDatabase
    private lateinit var settings: AppSettings

    /**
     * The FX rate returns a fixed injected value (null = simulating "no cache and every source failed");
     * [rateForCalls] counts synchronous fetch attempts — with no cache on a fresh install every rateForDetailed
     * is a 15s-class synchronous wait, and the estimator allows only one per round.
     */
    private inner class FakeFx(private val rate: Double?) :
        KOiLUsdCnyRateRepository(
            ApplicationProvider.getApplicationContext<Context>(),
            MockEngine { respond("", HttpStatusCode.InternalServerError) },
        ) {
        var rateForCalls = 0
        val fxSnapshot = KOiLUsdCnyRateSnapshot(
            month = "1998-11",
            rate = 6.6712,
            sampleDays = 21,
            dataThrough = "1998-11-10",
            fallbackMonth = "1998-10",
            fallbackRate = 6.66,
            fetchedAt = System.currentTimeMillis(),
            source = KOiLUsdCnyRateSource.SDMX,
        )

        override suspend fun rateForDetailed(date: String): KOiLUsdCnyRateResult? {
            rateForCalls++ // every call = one 15s-class synchronous attempt (the no-cache case)
            return rate?.let { KOiLUsdCnyRateResult(it, fxSnapshot) }
        }

        override suspend fun currentSnapshot(): KOiLUsdCnyRateSnapshot? = null
    }

    /** The Tencent source returns a fixed 105.0 / 104.0 (1 USD/bbl up); passing null simulates it being down */
    private inner class FakeNetwork(private val quote: Pair<Double, Double>?) : OilPriceNetwork() {
        override suspend fun fetchTencentBrent(): Pair<Double, Double>? = quote
    }

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settings = AppSettings(context)
        settings.setEiaEnabled(false) // Tencent path only; the EIA path's window logic is in CrudeOilEstimatorTest
    }

    @After
    fun tearDown() = runBlocking {
        db.close()
        // The DataStore is shared across this class's cases: leave the source switch off and the window calendar empty
        // so the cases below cannot inherit each other's settings
        settings.setEiaEnabled(false)
        settings.setPriceDbAdjustDates(emptyList())
        AppClock.setTestClock(null)
    }

    private fun estimator(network: OilPriceNetwork, fx: KOiLUsdCnyRateRepository) =
        CrudeOilEstimator(network, settings, db.koilPriceDao(), fx)

    @Test
    fun `FX unavailable while Tencent works reports FxUnavailable rather than a plain null`() = runBlocking {
        val outcome = estimator(FakeNetwork(105.0 to 104.0), FakeFx(null)).estimateDetailed()
        assertEquals(CrudeOilEstimator.EstimateOutcome.FxUnavailable, outcome)
    }

    @Test
    fun `Tencent down too reports Unavailable`() = runBlocking {
        val outcome = estimator(FakeNetwork(null), FakeFx(null)).estimateDetailed()
        assertEquals(CrudeOilEstimator.EstimateOutcome.Unavailable, outcome)
    }

    @Test
    fun `FX available and Tencent available succeeds and converts at the rate`() = runBlocking {
        val fx = 6.6712
        val fxRepo = FakeFx(fx)
        val outcome = estimator(FakeNetwork(105.0 to 104.0), fxRepo).estimateDetailed()
        val success = outcome as? CrudeOilEstimator.EstimateOutcome.Success
        val estimate = success?.estimate
        assertNotNull(estimate)
        assertEquals("tencent", estimate!!.sourceLabel)
        // ΔP=1.0 USD/bbl × 7.33 barrels/tonne × the rate
        assertEquals(1.0 * 7.33 * fx, estimate.amountPerTon, 0.01)
        // Success must carry the snapshot this run actually relied on: the UI uses it for the stale judgement and does not re-read later (there is a race with the background refresh)
        assertSame(fxRepo.fxSnapshot, success.fxSnapshot)
    }

    @Test
    fun `after the FX failure on the EIA path the Tencent path reuses it and does not fetch synchronously again`() = runBlocking {
        settings.setEiaEnabled(true) // the built-in key is non-empty by default → the EIA path runs
        val eiaPoints = (1..25).map { d ->
            val day = d.toString().padStart(2, '0')
            "1998-10-$day" to (70.0 + d * 0.1)
        }
        var tencentCalls = 0
        val network = object : OilPriceNetwork() {
            override suspend fun fetchEiaBrentDaily(apiKey: String, length: Int) =
                com.llpop.koil.data.oil.KOiLEiaBrentSeries(eiaPoints)

            override suspend fun fetchTencentBrent(): Pair<Double, Double> {
                tencentCalls++
                return 105.0 to 104.0
            }
        }
        val fxRepo = FakeFx(null) // no cache and every source failed
        val outcome = estimator(network, fxRepo).estimateDetailed()
        // The EIA path already failed synchronously; even with a usable Tencent quote it must not wait another 15s — rateForDetailed must stop at 1
        assertEquals(CrudeOilEstimator.EstimateOutcome.FxUnavailable, outcome)
        assertEquals(1, fxRepo.rateForCalls)
        // Review round 2 blocker 3: after fxFailed the Tencent result is dropped and the request should not happen either —
        // otherwise the worst cold load becomes "EIA 8s + FX 15s + Tencent 8s", still over the 15s budget
        assertEquals(0, tencentCalls)
    }

    // ---------- Item 2: the EIA series is cached, so a recompute does not re-request what cannot have changed ----------

    /** 10:00 in Asia/Shanghai, pinned so both "today" and the elapsed-time assertions stay deterministic */
    private fun todayAt10Millis(daysAfterWindowDay: Int = 0): Long =
        todayDate.plusDays(daysAfterWindowDay.toLong()).atTime(10, 0)
            .atZone(java.time.ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()

    /** A fixed "now" in Asia/Shanghai whose milliseconds the test can advance: the cache is judged by elapsed time, not by the date */
    private class AdvanceableClock(startMillis: Long) : java.time.Clock() {
        var millis: Long = startMillis
        private val zone = java.time.ZoneId.of("Asia/Shanghai")

        override fun getZone() = zone
        override fun withZone(zone: java.time.ZoneId) = this
        override fun instant(): java.time.Instant = java.time.Instant.ofEpochMilli(millis)
        override fun millis(): Long = millis
    }

    /**
     * The pinned window: 1998-12-17 as "today", a series of 30 consecutive days ending there.
     * A fixed date keeps the window arithmetic identical however far the test advances the clock, so the cache assertions cannot drift.
     */
    private val todayDate = java.time.LocalDate.of(1998, 12, 17)
    private fun seriesDays(count: Int): List<String> =
        (count - 1 downTo 0).map { todayDate.minusDays(it.toLong()).toString() }

    private fun flatSeries(days: List<String>): List<Pair<String, Double>> =
        days.mapIndexed { i, d -> d to (100.0 + i * 0.1) }

    /** Counts EIA requests; [fail] makes the request throw, standing in for the free key's intermittent failures */
    private inner class CountingNetwork(
        private val series: List<Pair<String, Double>>,
    ) : OilPriceNetwork() {
        var eiaCalls = 0
        var tencentCalls = 0
        var fail = false

        override suspend fun fetchEiaBrentDaily(apiKey: String, length: Int): com.llpop.koil.data.oil.KOiLEiaBrentSeries {
            eiaCalls++
            if (fail) throw java.io.IOException("EIA request failed")
            return com.llpop.koil.data.oil.KOiLEiaBrentSeries(series)
        }

        override suspend fun fetchTencentBrent(): Pair<Double, Double> {
            tencentCalls++
            return 105.0 to 104.0
        }
    }

    @Test
    fun `a second recompute inside the TTL reuses the cached series instead of requesting EIA again`() = runBlocking {
        settings.setEiaEnabled(true)
        val days = seriesDays(30)
        // Nine trading days in the window: enough to compute, so this case is about the cache and nothing else
        settings.setPriceDbAdjustDates(listOf(days[days.size - 10]))
        val network = CountingNetwork(flatSeries(days))
        val estimator = estimator(network, FakeFx(6.6712))
        AppClock.setTestClock(AdvanceableClock(todayAt10Millis()))

        val first = estimator.estimateDetailed()
        val second = estimator.estimateDetailed()

        // The second call would otherwise be a second request for a series EIA publishes once a day
        assertEquals(1, network.eiaCalls)
        assertTrue(first is CrudeOilEstimator.EstimateOutcome.Success)
        assertTrue(second is CrudeOilEstimator.EstimateOutcome.Success)
        // Same series on the same day → the re-multiplied value must be identical, not merely non-null
        assertEquals(
            (first as CrudeOilEstimator.EstimateOutcome.Success).estimate.amountPerTon,
            (second as CrudeOilEstimator.EstimateOutcome.Success).estimate.amountPerTon,
            0.0,
        )
    }

    @Test
    fun `an explicit pull drops the cached series so the request really happens`() = runBlocking {
        settings.setEiaEnabled(true)
        val days = seriesDays(30)
        settings.setPriceDbAdjustDates(listOf(days[days.size - 10]))
        val network = CountingNetwork(flatSeries(days))
        val estimator = estimator(network, FakeFx(6.6712))
        AppClock.setTestClock(AdvanceableClock(todayAt10Millis()))

        estimator.estimateDetailed()
        assertEquals(1, network.eiaCalls)

        // The TTL exists to stop repeated *automatic* recomputes; a manual pull must still go to the network,
        // otherwise "refresh" re-multiplies an hour-old series and the user sees the same number.
        estimator.invalidateEiaCache()
        val refreshed = estimator.estimateDetailed()

        assertEquals(2, network.eiaCalls)
        assertTrue(refreshed is CrudeOilEstimator.EstimateOutcome.Success)
    }

    @Test
    fun `past the TTL a failed re-fetch reuses the last good series, and past the bound it degrades`() = runBlocking {
        settings.setEiaEnabled(true)
        val days = seriesDays(30)
        settings.setPriceDbAdjustDates(listOf(days[days.size - 10]))
        val clock = AdvanceableClock(todayAt10Millis())
        val network = CountingNetwork(flatSeries(days))
        val estimator = estimator(network, FakeFx(6.6712))
        try {
            AppClock.setTestClock(clock)
            val warm = estimator.estimateDetailed() as CrudeOilEstimator.EstimateOutcome.Success

            // Two hours later the TTL is over, so a request happens — and it fails. Inside the bound the mechanism value stays:
            // swapping the card to a daily tick and back later is the flip this cache exists to remove.
            clock.millis += 2L * 60 * 60 * 1000
            network.fail = true
            val reused = estimator.estimateDetailed()

            assertTrue(reused is CrudeOilEstimator.EstimateOutcome.Success)
            assertEquals("EIA", (reused as CrudeOilEstimator.EstimateOutcome.Success).estimate.sourceLabel)
            assertEquals(warm.estimate.amountPerTon, reused.estimate.amountPerTon, 0.0)
            assertEquals(0, network.tencentCalls)

            // Past the bound the cached series is too old to stand behind: the caller degrades as before rather than serving stale numbers
            clock.millis += 23L * 60 * 60 * 1000
            val degraded = estimator.estimateDetailed()
            assertTrue(degraded is CrudeOilEstimator.EstimateOutcome.Success)
            assertEquals("tencent", (degraded as CrudeOilEstimator.EstimateOutcome.Success).estimate.sourceLabel)
        } finally {
            AppClock.setTestClock(null)
        }
    }

    // ---------- Item 3: a started window reports its own days; an empty window uses the live daily source ----------

    @Test
    fun `a window with four trading days reports that window's own average`() = runBlocking {
        settings.setEiaEnabled(true)
        val days = seriesDays(30)
        // Four trading days in the window: the days right after an adjustment, before EIA's T+1 batch has caught up
        settings.setPriceDbAdjustDates(listOf(days[days.size - 5]))
        val network = CountingNetwork(flatSeries(days))
        val fx = FakeFx(6.6712)
        AppClock.setTestClock(AdvanceableClock(todayAt10Millis()))
        try {
            // The 5-day floor is gone: a started window is a real average of the days in it, so it reports a value
            val outcome = estimator(network, fx).estimateDetailed()
            assertTrue(outcome is CrudeOilEstimator.EstimateOutcome.Success)
            outcome as CrudeOilEstimator.EstimateOutcome.Success
            assertEquals("EIA", outcome.estimate.sourceLabel)
            assertEquals(4, outcome.estimate.sampleDays)
            // The FX request happens only because there is something to convert
            assertEquals(1, fx.rateForCalls)
            // And still no single-day fallback: a daily tick is a different quantity
            assertEquals(0, network.tencentCalls)
        } finally {
            AppClock.setTestClock(null)
        }
    }

    @Test
    fun `an empty first day uses the live single-day source instead of the previous round`() = runBlocking {
        settings.setEiaEnabled(true)
        // Series ends 12-15; the 12-15 adjustment opened a window whose trading days have not landed yet (EIA is T+1),
        // while the clock already stands on the 16th.
        val seriesEnd = java.time.LocalDate.of(1998, 12, 15)
        val days = (29 downTo 0).map { seriesEnd.minusDays(it.toLong()).toString() }
        settings.setPriceDbAdjustDates(listOf("1998-12-05", "1998-12-15"))
        val network = CountingNetwork(flatSeries(days))
        val fx = FakeFx(6.6712)
        AppClock.setTestClock(
            AdvanceableClock(
                java.time.LocalDate.of(1998, 12, 16).atTime(10, 0)
                    .atZone(java.time.ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli(),
            ),
        )
        try {
            // The previous round's average must not be presented as this round. The live daily quote belongs to the
            // current cut-off and is explicitly marked as a single-day reference for an empty window.
            val outcome = estimator(network, fx).estimateDetailed()
            assertTrue(outcome is CrudeOilEstimator.EstimateOutcome.Success)
            outcome as CrudeOilEstimator.EstimateOutcome.Success
            assertEquals(SourceCodes.TENCENT, outcome.estimate.sourceLabel)
            assertNull(outcome.estimate.dataDate)
            assertNull(outcome.estimate.sampleDays)
            assertEquals(SingleDayReason.WINDOW_EMPTY, outcome.estimate.singleDayReason)
            assertEquals(1, network.tencentCalls)
            assertEquals(1, fx.rateForCalls)
        } finally {
            AppClock.setTestClock(null)
        }
    }

    @Test
    fun `a library with a single adjustment date still reports a daily reference during the T+1 gap`() = runBlocking {
        settings.setEiaEnabled(true)
        val days = seriesDays(30)
        settings.setPriceDbAdjustDates(listOf(todayDate.toString()))
        val network = CountingNetwork(flatSeries(days))
        AppClock.setTestClock(AdvanceableClock(todayAt10Millis(daysAfterWindowDay = 1)))
        try {
            // The only adjustment date is yesterday and EIA has not published a day after it yet. There is no current
            // window average and no earlier round to synthesize, so the live daily source keeps the card populated.
            val outcome = estimator(network, FakeFx(6.6712)).estimateDetailed()
            assertTrue(outcome is CrudeOilEstimator.EstimateOutcome.Success)
            outcome as CrudeOilEstimator.EstimateOutcome.Success
            assertEquals(SourceCodes.TENCENT, outcome.estimate.sourceLabel)
            assertNull(outcome.estimate.dataDate)
            assertNull(outcome.estimate.sampleDays)
            assertEquals(SingleDayReason.WINDOW_EMPTY, outcome.estimate.singleDayReason)
            assertEquals(1, network.tencentCalls)
        } finally {
            AppClock.setTestClock(null)
        }
    }
}
