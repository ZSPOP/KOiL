package com.llpop.koil

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.oil.CrudeOilEstimator
import com.llpop.koil.data.oil.KOiLEiaBrentSeries
import com.llpop.koil.data.oil.KOiLUsdCnyRateRepository
import com.llpop.koil.data.oil.KOiLUsdCnyRateResult
import com.llpop.koil.data.oil.KOiLUsdCnyRateSnapshot
import com.llpop.koil.data.oil.KOiLUsdCnyRateSource
import com.llpop.koil.data.oil.OilPriceNetwork
import com.llpop.koil.data.oil.SingleDayReason
import com.llpop.koil.data.oil.SourceCodes
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.AppClock
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * What a round that has started but holds no published EIA day yet (the T+1 gap right after an adjustment) shows.
 *
 * It must never be an earlier round's magnitude: on screen nothing distinguishes that number from this round's own
 * estimate, so the caption does not help. The live single-day source stands in instead — the value belongs to today,
 * and the reason travels with it so the card can say "this round has no data yet" rather than "the source is broken".
 *
 * Two shapes are covered: a series that has not reached the open window at all (the fallback case) and one that has
 * (the ordinary case, which must be answered by the window itself).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class ForecastEmptyWindowTest {

    private lateinit var db: AppDatabase
    private lateinit var settings: AppSettings

    private inner class FakeFx(private val rate: Double?) :
        KOiLUsdCnyRateRepository(
            ApplicationProvider.getApplicationContext<Context>(),
            MockEngine { respond("", HttpStatusCode.InternalServerError) },
        ) {
        private val fxSnapshot = KOiLUsdCnyRateSnapshot(
            month = "1998-12",
            rate = 7.0,
            sampleDays = 21,
            dataThrough = "1998-12-10",
            fallbackMonth = "1998-11",
            fallbackRate = 7.0,
            fetchedAt = 1_766_000_000_000L,
            source = KOiLUsdCnyRateSource.SDMX,
        )

        override suspend fun rateForDetailed(date: String): KOiLUsdCnyRateResult? =
            rate?.let { KOiLUsdCnyRateResult(it, fxSnapshot) }

        override suspend fun currentSnapshot(): KOiLUsdCnyRateSnapshot? = null
    }

    private inner class FakeNetwork(
        private val series: KOiLEiaBrentSeries,
        private val tencent: Pair<Double, Double>? = 63.0 to 62.0,
    ) : OilPriceNetwork() {
        override suspend fun fetchEiaBrentDaily(apiKey: String, length: Int): KOiLEiaBrentSeries = series

        override suspend fun fetchTencentBrent(): Pair<Double, Double>? = tencent
    }

    /** Plain weekday series so the window arithmetic has real gaps at the weekend, like the published one */
    private fun weekdays(from: String, to: String): List<Pair<String, Double>> {
        var day = LocalDate.parse(from)
        val end = LocalDate.parse(to)
        var price = 88.0
        val out = mutableListOf<Pair<String, Double>>()
        while (!day.isAfter(end)) {
            if (day.dayOfWeek.value <= 5) {
                out += day.toString() to price
                price += 0.1
            }
            day = day.plusDays(1)
        }
        return out
    }

    private fun pinToday(date: String) {
        AppClock.setTestClock(Clock.fixed(Instant.parse("${date}T04:00:00Z"), ZoneId.of("Asia/Shanghai")))
    }

    private fun estimator(
        series: List<Pair<String, Double>>,
        tencent: Pair<Double, Double>? = 63.0 to 62.0,
    ) = CrudeOilEstimator(
        FakeNetwork(KOiLEiaBrentSeries(series, "1998-12-12"), tencent),
        settings,
        db.koilPriceDao(),
        FakeFx(7.0),
    )

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settings = AppSettings(context)
        settings.setEiaEnabled(true)
        settings.setEiaApiKey("test-key")
    }

    @After
    fun tearDown() = runBlocking {
        db.close()
        settings.setEiaEnabled(false)
        settings.setEiaApiKey(AppSettings.DEFAULT_EIA_API_KEY)
        settings.setPriceDbAdjustDates(emptyList())
        AppClock.setTestClock(null)
    }

    @Test
    fun `a round with no published day yet is answered by the single-day source, never by an earlier round`() =
        runBlocking {
            pinToday("1998-12-15")
            // 12-11 is the last window day; the series stops there, so the open round (12-11, 12-15] holds nothing
            settings.setPriceDbAdjustDates(listOf("1998-11-27", "1998-12-11"))
            val outcome = estimator(weekdays("1998-11-02", "1998-12-11")).estimateDetailed()

            val estimate = (outcome as CrudeOilEstimator.EstimateOutcome.Success).estimate
            assertEquals(SourceCodes.TENCENT, estimate.sourceLabel)
            // No window date and no sample count: this is a live delta, not a window average of any round
            assertNull(estimate.dataDate)
            assertNull(estimate.sampleDays)
            assertEquals(SingleDayReason.WINDOW_EMPTY, estimate.singleDayReason)
        }

    @Test
    fun `the single-day fallback carries its own value, so the card cannot print a stale round`() = runBlocking {
        pinToday("1998-12-15")
        settings.setPriceDbAdjustDates(listOf("1998-11-27", "1998-12-11"))
        val outcome = estimator(weekdays("1998-11-02", "1998-12-11"), tencent = 65.0 to 62.0).estimateDetailed()

        val estimate = (outcome as CrudeOilEstimator.EstimateOutcome.Success).estimate
        // (65 - 62) USD/bbl x 7.33 bbl/t x 7.0 CNY/USD
        assertEquals(3.0 * 7.33 * 7.0, estimate.amountPerTon, 0.001)
    }

    @Test
    fun `a round that already holds trading days is answered by the window itself`() = runBlocking {
        pinToday("1998-12-15")
        settings.setPriceDbAdjustDates(listOf("1998-12-01"))
        val outcome = estimator(weekdays("1998-11-02", "1998-12-14")).estimateDetailed()

        val estimate = (outcome as CrudeOilEstimator.EstimateOutcome.Success).estimate
        assertEquals("EIA", estimate.sourceLabel)
        assertEquals("1998-12-14", estimate.dataDate)
        assertNull(estimate.singleDayReason)
        assertTrue("the window must have counted its own days", (estimate.sampleDays ?: 0) > 0)
    }

    @Test
    fun `an unreachable source keeps the degraded wording instead of claiming the round is empty`() = runBlocking {
        pinToday("1998-12-15")
        settings.setPriceDbAdjustDates(listOf("1998-12-01"))
        val outcome = estimator(emptyList()).estimateDetailed()

        val estimate = (outcome as CrudeOilEstimator.EstimateOutcome.Success).estimate
        assertEquals(SourceCodes.TENCENT, estimate.sourceLabel)
        assertEquals(SingleDayReason.EIA_UNREACHABLE, estimate.singleDayReason)
    }
}
