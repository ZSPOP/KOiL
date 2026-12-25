package com.llpop.koil.ui.screen.add

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.local.entity.KOiLPriceEntity
import com.llpop.koil.data.oil.CrudeOilEstimate
import com.llpop.koil.data.oil.CrudeOilEstimator
import com.llpop.koil.data.oil.ForecastSnapshot
import com.llpop.koil.data.oil.KOiLEiaBrentSeries
import com.llpop.koil.data.oil.KOiLUsdCnyRateRepository
import com.llpop.koil.data.oil.KOiLUsdCnyRateResult
import com.llpop.koil.data.oil.KOiLUsdCnyRateSnapshot
import com.llpop.koil.data.oil.KOiLUsdCnyRateSource
import com.llpop.koil.data.oil.OilPriceNetwork
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.AppClock
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
import java.util.concurrent.atomic.AtomicInteger

/**
 * The controller's wiring, exercised end to end: state in, network out, state and snapshot written back.
 *
 * The policy decisions themselves are covered by [com.llpop.koil.data.oil.ForecastRefreshPolicyTest]; what this pins is
 * that the controller feeds them the right values and acts on the verdict — a throttle that swallows the second trigger,
 * an older answer that leaves both the card and the snapshot alone after the cache was flushed and fetched again, a fresh
 * answer that lands in both places, and a cold start that does not refresh twice.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class AddForecastControllerTest {

    private lateinit var db: AppDatabase
    private lateinit var settings: AppSettings
    private lateinit var fx: FakeFx

    private inner class FakeFx(private val rate: Double?) :
        KOiLUsdCnyRateRepository(
            ApplicationProvider.getApplicationContext<Context>(),
            MockEngine { respond("", HttpStatusCode.InternalServerError) },
        ) {
        var detailedCalls = 0
            private set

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

        override suspend fun rateForDetailed(date: String): KOiLUsdCnyRateResult? {
            detailedCalls++
            return rate?.let { KOiLUsdCnyRateResult(it, fxSnapshot) }
        }

        override suspend fun currentSnapshot(): KOiLUsdCnyRateSnapshot? = null
    }

    private inner class FakeNetwork(private val series: KOiLEiaBrentSeries) : OilPriceNetwork() {
        var calls = 0
            private set

        override suspend fun fetchEiaBrentDaily(apiKey: String, length: Int): KOiLEiaBrentSeries {
            calls++
            return series
        }
    }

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

    private fun controller(
        network: FakeNetwork,
        state: MutableStateFlow<AddUiState>,
        date: String,
    ): AddForecastController {
        fx = FakeFx(7.0)
        return AddForecastController(
            priceDao = db.koilPriceDao(),
            settings = settings,
            estimator = CrudeOilEstimator(network, settings, db.koilPriceDao(), fx),
            fxRepository = fx,
            state = state,
            today = { date },
            scope = CoroutineScope(Dispatchers.Unconfined),
        )
    }

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settings = AppSettings(context)
        settings.setEiaEnabled(true)
        settings.setEiaApiKey("test-key")
        settings.setPriceDbAdjustDates(listOf("1998-12-01"))
        // The library row the lookup needs, and the base anchor the estimator snaps back onto 12-01
        db.koilPriceDao().insert(
            KOiLPriceEntity(
                province = AddUiState().province,
                grade = "92",
                effectiveDate = "1998-12-02",
                price = 7.5,
                source = null,
                isVerified = false,
            ),
        )
    }

    @After
    fun tearDown() = runBlocking {
        db.close()
        settings.setEiaEnabled(false)
        settings.setEiaApiKey(AppSettings.DEFAULT_EIA_API_KEY)
        settings.setPriceDbAdjustDates(emptyList())
        settings.setForecastSnapshot("")
        AppClock.setTestClock(null)
    }

    @Test
    fun `a second refresh inside the throttle window is answered without a request`() = runBlocking {
        pinToday("1998-12-15")
        val network = FakeNetwork(KOiLEiaBrentSeries(weekdays("1998-11-02", "1998-12-15"), "1998-12-16"))
        val controller = controller(network, MutableStateFlow(AddUiState()), "1998-12-15")

        assertEquals(ForecastRefreshOutcome.Updated, controller.refresh())
        assertEquals(ForecastRefreshOutcome.Unchanged, controller.refresh())
        assertEquals("one request, not two", 1, network.calls)
    }

    @Test
    fun `a forced refresh bypasses the throttle even when the EIA cache answers`() = runBlocking {
        pinToday("1998-12-15")
        val network = FakeNetwork(KOiLEiaBrentSeries(weekdays("1998-11-02", "1998-12-15"), "1998-12-16"))
        val controller = controller(network, MutableStateFlow(AddUiState()), "1998-12-15")

        assertEquals(ForecastRefreshOutcome.Updated, controller.refresh())
        assertEquals(1, fx.detailedCalls)

        assertEquals(ForecastRefreshOutcome.Unchanged, controller.refresh())
        assertEquals(1, fx.detailedCalls)

        controller.refresh(force = true)
        assertEquals("the source switch recomputes without dropping the EIA series cache", 2, fx.detailedCalls)
        assertEquals(1, network.calls)
    }

    @Test
    fun `an older answer leaves the card and the snapshot alone after the cache flush`() = runBlocking {
        pinToday("1998-12-18")
        val newer = CrudeOilEstimate(amountPerTon = -547.0, sourceLabel = "EIA", dataDate = "1998-12-18", sampleDays = 6)
        settings.setForecastSnapshot(ForecastSnapshot.encode(newer))
        val state = MutableStateFlow(
            AddUiState(
                forecastAmount = -547.0,
                forecastSource = "EIA",
                forecastDataDate = "1998-12-18",
                forecastSampleDays = 6,
            ),
        )
        // The source can only answer through 12-15, three days behind what the card already shows
        val network = FakeNetwork(KOiLEiaBrentSeries(weekdays("1998-11-02", "1998-12-15"), "1998-12-16"))
        val controller = controller(network, state, "1998-12-18")

        assertEquals(ForecastRefreshOutcome.Unchanged, controller.refresh())

        assertEquals("1998-12-18", state.value.forecastDataDate)
        assertEquals(-547.0, state.value.forecastAmount ?: 0.0, 0.001)
        val (raw, at) = settings.forecastSnapshotOnce()
        assertEquals("1998-12-18", ForecastSnapshot.decode(raw, at)?.dataDate)
        assertEquals("the regressed answer is fetched once and then once more after the cache flush", 2, network.calls)
    }

    @Test
    fun `a fresh answer lands on the card and in the snapshot`() = runBlocking {
        pinToday("1998-12-15")
        val network = FakeNetwork(KOiLEiaBrentSeries(weekdays("1998-11-02", "1998-12-15"), "1998-12-16"))
        val state = MutableStateFlow(AddUiState())
        val controller = controller(network, state, "1998-12-15")

        assertEquals(ForecastRefreshOutcome.Updated, controller.refresh())

        assertEquals("1998-12-15", state.value.forecastDataDate)
        assertEquals("EIA", state.value.forecastSource)
        val (raw, at) = settings.forecastSnapshotOnce()
        assertEquals("1998-12-15", ForecastSnapshot.decode(raw, at)?.dataDate)
    }

    @Test
    fun `the cold start resume does not refresh on top of the first run`() = runBlocking {
        pinToday("1998-12-15")
        val network = FakeNetwork(KOiLEiaBrentSeries(weekdays("1998-11-02", "1998-12-15"), "1998-12-16"))
        val controller = controller(network, MutableStateFlow(AddUiState()), "1998-12-15")

        controller.onResumed()
        assertEquals("the first resume is the cold start itself", 0, network.calls)

        controller.onResumed()
        // The resume path goes through scope.launch, so wait for the request instead of reading the counter at once
        var waited = 0
        while (network.calls == 0 && waited < 5_000) {
            delay(50)
            waited += 50
        }
        assertEquals("a later resume does refresh", 1, network.calls)
    }

    /**
     * EIA fetch that parks on a gate per call, so a test can hold a refresh mid-network and cancel it the way a rapid
     * source toggle does. The gate itself is never completed for a cancelled call; cancellation interrupts the await.
     */
    private class BlockingNetwork(private val series: KOiLEiaBrentSeries) : OilPriceNetwork() {
        val calls = AtomicInteger(0)
        val gates = java.util.Collections.synchronizedList(mutableListOf<CompletableDeferred<Unit>>())

        override suspend fun fetchEiaBrentDaily(apiKey: String, length: Int): KOiLEiaBrentSeries {
            calls.incrementAndGet()
            val gate = CompletableDeferred<Unit>()
            gates.add(gate)
            gate.await()
            return series
        }
    }

    private suspend fun waitUntil(timeoutMs: Long = 5_000, condition: () -> Boolean) {
        var waited = 0L
        while (!condition() && waited < timeoutMs) {
            delay(25)
            waited += 25
        }
        assertTrue("condition was not met within ${timeoutMs}ms", condition())
    }

    @Test
    fun `rapid source switches cancel the previous run and the spinner settles with the latest`() = runBlocking {
        pinToday("1998-12-15")
        val network = BlockingNetwork(KOiLEiaBrentSeries(weekdays("1998-11-02", "1998-12-15"), "1998-12-16"))
        val state = MutableStateFlow(AddUiState())
        val fx = FakeFx(7.0)
        val directController = AddForecastController(
            priceDao = db.koilPriceDao(),
            settings = settings,
            estimator = CrudeOilEstimator(network, settings, db.koilPriceDao(), fx),
            fxRepository = fx,
            state = state,
            today = { "1998-12-15" },
            scope = CoroutineScope(Dispatchers.Unconfined),
        )

        directController.onEiaSourceChanged()
        waitUntil { network.gates.size == 1 }

        directController.onEiaSourceChanged()
        waitUntil { network.gates.size == 2 }
        // The cancelled run's busy decrement must not switch the spinner off while the latest run still owns it.
        waitUntil { directController.refreshing.value }

        // A manual tap while a source switch is in flight is dropped at the entry guard rather than queued behind it.
        directController.refreshNow()
        delay(50)
        assertEquals("the manual refresh did not start a third request", 2, network.calls.get())

        network.gates[1].complete(Unit)
        waitUntil { state.value.forecastDataDate == "1998-12-15" }
        waitUntil { !directController.refreshing.value }
    }

    @Test
    fun `cancelling a refresh propagates and never clears the forecast already on screen`() = runBlocking {
        pinToday("1998-12-15")
        val network = BlockingNetwork(KOiLEiaBrentSeries(weekdays("1998-11-02", "1998-12-15"), "1998-12-16"))
        val seeded = AddUiState(
            forecastAmount = -547.0,
            forecastSource = "EIA",
            forecastDataDate = "1998-12-14",
            forecastSampleDays = 6,
        )
        val state = MutableStateFlow(seeded)
        val fx = FakeFx(7.0)
        val controller = AddForecastController(
            priceDao = db.koilPriceDao(),
            settings = settings,
            estimator = CrudeOilEstimator(network, settings, db.koilPriceDao(), fx),
            fxRepository = fx,
            state = state,
            today = { "1998-12-15" },
            scope = CoroutineScope(Dispatchers.Unconfined),
        )

        val job = launch { controller.refresh(force = true) }
        waitUntil { network.gates.size == 1 }
        job.cancelAndJoin()

        assertEquals("a cancelled run must not fall through to the state-clearing branch", "1998-12-14", state.value.forecastDataDate)
        assertEquals(-547.0, state.value.forecastAmount ?: 0.0, 0.001)
    }
}
