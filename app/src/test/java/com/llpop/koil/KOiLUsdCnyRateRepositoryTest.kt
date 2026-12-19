package com.llpop.koil

import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.oil.KOiLUsdCnyRateRepository
import com.llpop.koil.data.oil.KOiLUsdCnyRateSnapshot
import com.llpop.koil.data.oil.KOiLUsdCnyRateSource
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * Rate repository regression (Robolectric: DataStore needs a real Context).
 *
 * Three layers covered: single-source parsing → monthly averaging with guards → the three-level fallback chain.
 * Every sample is a **trimmed version of a real response** from each source, not ideal constructed data —
 * ideal data cannot expose real constraints such as "SDMX's two series aligned per day" or "the XML gives only one day".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class KOiLUsdCnyRateRepositoryTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    // ---------- Samples ----------

    /** Trimmed SDMX csvdata: 3 days each of CNY/EUR and USD/EUR. The real response has 35 columns; the shape of the first 9 is kept here */
    private val sdmxCsv = """
        KEY,FREQ,CURRENCY,CURRENCY_DENOM,EXR_TYPE,EXR_SUFFIX,TIME_PERIOD,OBS_VALUE,OBS_STATUS
        EXR.D.CNY.EUR.SP00.A,D,CNY,EUR,SP00,A,2026-11-05,7.4846,A
        EXR.D.CNY.EUR.SP00.A,D,CNY,EUR,SP00,A,2026-11-06,7.4485,A
        EXR.D.CNY.EUR.SP00.A,D,CNY,EUR,SP00,A,2026-11-09,7.4689,A
        EXR.D.USD.EUR.SP00.A,D,USD,EUR,SP00,A,2026-11-05,1.1224,A
        EXR.D.USD.EUR.SP00.A,D,USD,EUR,SP00,A,2026-11-06,1.1165,A
        EXR.D.USD.EUR.SP00.A,D,USD,EUR,SP00,A,2026-11-09,1.1193,A
    """.trimIndent()

    /** Trimmed ECB official XML: a single <Cube time>, i.e. the latest trading day */
    private val ecbXml = """
        <gesmes:Envelope xmlns:gesmes="http://www.gesmes.org/xml/2002-08-01">
          <Cube>
            <Cube time='2026-11-09'>
              <Cube currency='USD' rate='1.1193'/>
              <Cube currency='CNY' rate='7.4689'/>
              <Cube currency='JPY' rate='176.79'/>
            </Cube>
          </Cube>
        </gesmes:Envelope>
    """.trimIndent()

    /** currency-api: the aggregate source, only usd.cny is taken, and the date comes from the response body */
    private val currencyApiJson = """{"date":"2026-11-07","usd":{"cny":6.6642,"eur":0.89065292}}"""

    private fun repository(
        sdmx: Pair<HttpStatusCode, String>? = null,
        xml: Pair<HttpStatusCode, String>? = null,
        api: Pair<HttpStatusCode, String>? = null,
    ): KOiLUsdCnyRateRepository {
        val engine = MockEngine { request ->
            val url = request.url.toString()
            val chosen = when {
                url.contains("data-api.ecb.europa.eu") -> sdmx
                url.contains("eurofxref") -> xml
                url.contains("currency-api") -> api
                else -> null
            }
            if (chosen == null) {
                respond("", HttpStatusCode.NotFound)
            } else {
                respond(chosen.second, chosen.first)
            }
        }
        return KOiLUsdCnyRateRepository(context, engine)
    }

    // ---------- Parsing ----------

    @Test
    fun `SDMX divides per day rather than averaging first and dividing later`() {
        val repo = repository()
        val points = repo.parseSdmx(sdmxCsv)
        assertEquals(3, points.size)
        // per day: 7.4846÷1.1224, 7.4485÷1.1165, 7.4689÷1.1193
        assertEquals("2026-11-05", points[0].first)
        assertEquals(6.6684, points[0].second, 0.0002)
        assertEquals(6.6728, points[2].second, 0.0002)
    }

    @Test
    fun `SDMX missing one series or a dirty value for that day skips only that day`() {
        val repo = repository()
        // on 11-06 there is CNY but no USD → no cross rate that day, it is skipped; the other two days are unaffected
        val body = sdmxCsv.lineSequence()
            .filterNot { it.startsWith("EXR.D.USD.") && it.contains("2026-11-06") }
            .joinToString("\n")
        val points = repo.parseSdmx(body)
        assertEquals(listOf("2026-11-05", "2026-11-09"), points.map { it.first })
    }

    @Test
    fun `the ECB XML produces exactly one point, the latest day`() {
        val repo = repository()
        val points = repo.parseEcbXml(ecbXml)
        assertEquals(1, points.size)
        assertEquals("2026-11-09", points[0].first)
        assertEquals(6.6728, points[0].second, 0.0002)
    }

    @Test
    fun `the ECB XML returns empty rather than half a value when CNY is missing`() {
        val repo = repository()
        assertTrue(repo.parseEcbXml(ecbXml.replace("currency='CNY'", "currency='XXX'")).isEmpty())
    }

    @Test
    fun `currency-api only trusts the date in the response body`() {
        val repo = repository()
        val points = repo.parseCurrencyApi(currencyApiJson)
        // the request happens today (2026-11-10) but the body says 11-07 — 11-07 must be used,
        // otherwise Friday's data would be labelled Saturday and dataThrough would be fabricated
        assertEquals("2026-11-07", points[0].first)
        assertEquals(6.6642, points[0].second, 0.0001)
    }

    @Test
    fun `currency-api returns empty when cny is missing or the date is invalid`() {
        val repo = repository()
        assertTrue(repo.parseCurrencyApi("""{"date":"2026-11-07","usd":{"eur":0.89}}""").isEmpty())
        assertTrue(repo.parseCurrencyApi("""{"date":"","usd":{"cny":6.66}}""").isEmpty())
        assertTrue(repo.parseCurrencyApi("not json").isEmpty())
    }

    // ---------- Aggregation and guards ----------

    @Test
    fun `aggregation takes the monthly mean and marks the sample days and data day`() {
        val repo = repository()
        val points = repo.parseSdmx(sdmxCsv)
        val snap = repo.aggregate(points, KOiLUsdCnyRateSource.SDMX, null)!!
        assertEquals("2026-11", snap.month)
        assertEquals(3, snap.sampleDays)
        assertEquals("2026-11-09", snap.dataThrough)
        // (6.6684 + 6.6713 + 6.6728) / 3
        assertEquals(6.6708, snap.rate, 0.0005)
    }

    @Test
    fun `last month's mean is the fallback when the sample is too small`() {
        val repo = repository()
        val points = listOf(
            "2026-10-29" to 6.6850,
            "2026-10-30" to 6.6850,
            "2026-11-02" to 6.6483, // only 1 day this month
        )
        val snap = repo.aggregate(points, KOiLUsdCnyRateSource.SDMX, null)!!
        assertEquals(1, snap.sampleDays)
        assertEquals("2026-10", snap.fallbackMonth)
        assertEquals(6.6850, snap.fallbackRate, 0.0001)
        // sampleDays < 3 → fall back to last month instead of passing a single day off as a monthly mean
        assertEquals(6.6850, repo.pick(snap, "2026-11-05")!!, 0.0001)
    }

    @Test
    fun `a rate outside the plausible range drops the whole result`() {
        val repo = repository()
        // a hijacked or misparsed response may give magnitudes like 60 or 660; rather fail this refresh than write it to the cache
        assertNull(repo.aggregate(listOf("2026-11-09" to 60.0), KOiLUsdCnyRateSource.SDMX, null))
        assertNull(repo.aggregate(listOf("2026-11-09" to 0.0), KOiLUsdCnyRateSource.SDMX, null))
        assertNull(repo.aggregate(listOf("2026-11-09" to -6.6), KOiLUsdCnyRateSource.SDMX, null))
    }

    @Test
    fun `a deviation over three percent from the last cache drops this result`() {
        val repo = repository()
        val previous = KOiLUsdCnyRateSnapshot(
            month = "2026-11",
            rate = 6.6676,
            sampleDays = 6,
            dataThrough = "2026-11-09",
            fallbackMonth = "2026-10",
            fallbackRate = 6.6850,
            fetchedAt = System.currentTimeMillis(),
            source = KOiLUsdCnyRateSource.SDMX,
        )
        // 6.6676 → 7.0000 is 5%, over the threshold: judged anomalous and the old value is kept
        assertNull(repo.aggregate(listOf("2026-11-09" to 7.0), KOiLUsdCnyRateSource.SDMX, previous))
        // 6.6676 → 6.7000 is 0.5%, normal drift, accepted
        assertNotNull(repo.aggregate(listOf("2026-11-09" to 6.70), KOiLUsdCnyRateSource.SDMX, previous))
    }

    @Test
    fun `across months it takes the rate of the target month rather than a future month`() {
        val repo = repository()
        val snap = KOiLUsdCnyRateSnapshot(
            month = "2026-11",
            rate = 6.6676,
            sampleDays = 6,
            dataThrough = "2026-11-09",
            fallbackMonth = "2026-10",
            fallbackRate = 6.6850,
            fetchedAt = System.currentTimeMillis(),
            source = KOiLUsdCnyRateSource.SDMX,
        )
        // the target month is older than the cached month (EIA stops at 10-31 while the rate is already at November): the October mean 6.6850 must be used.
        // The old implementation returned snapshot.rate (the November value), i.e. converting historical data with a future month's rate,
        // contrary to CrudeOilEstimator's note "take the month of the data's last day, not today".
        assertEquals(6.6850, repo.pick(snap, "2026-10-15")!!, 0.0001)
        assertEquals(6.6850, repo.pick(snap, "2026-10-31")!!, 0.0001)
        // the current month with enough samples → the monthly mean
        assertEquals(6.6676, repo.pick(snap, "2026-11-05")!!, 0.0001)
        // the target month is newer than the cached month (the cache is stale): only the cached value can approximate
        assertEquals(6.6676, repo.pick(snap, "2026-12-02")!!, 0.0001)
    }

    @Test
    fun `across months with an invalid last-month value it falls back to the cache rather than returning an invalid number`() {
        val repo = repository()
        val snap = KOiLUsdCnyRateSnapshot(
            month = "2026-11",
            rate = 6.6676,
            sampleDays = 6,
            dataThrough = "2026-11-09",
            fallbackMonth = "2026-10",
            fallbackRate = 0.0, // last month was not fetched (the old implementation would store 0.0)
            fetchedAt = System.currentTimeMillis(),
            source = KOiLUsdCnyRateSource.SDMX,
        )
        assertEquals(6.6676, repo.pick(snap, "2026-10-15")!!, 0.0001)
        assertEquals(6.6676, repo.pick(snap, "2026-11-05")!!, 0.0001)
    }

    // ---------- Fallback chain ----------

    @Test
    fun `SDMX is used while the primary source works`() = runBlocking {
        val repo = repository(sdmx = HttpStatusCode.OK to sdmxCsv)
        val snap = repo.refreshNow()!!
        assertEquals(KOiLUsdCnyRateSource.SDMX, snap.source)
        assertEquals(3, snap.sampleDays)
    }

    @Test
    fun `it falls back to the ECB XML when SDMX fails`() = runBlocking {
        val repo = repository(
            sdmx = HttpStatusCode.InternalServerError to "",
            xml = HttpStatusCode.OK to ecbXml,
        )
        val snap = repo.refreshNow()!!
        assertEquals(KOiLUsdCnyRateSource.ECB_XML, snap.source)
        assertEquals(1, snap.sampleDays) // the XML gives the latest day only
        assertEquals("2026-11-09", snap.dataThrough)
    }

    @Test
    fun `it falls back to currency-api when both SDMX and the XML fail`() = runBlocking {
        val repo = repository(
            sdmx = HttpStatusCode.InternalServerError to "",
            xml = HttpStatusCode.InternalServerError to "",
            api = HttpStatusCode.OK to currencyApiJson,
        )
        val snap = repo.refreshNow()!!
        assertEquals(KOiLUsdCnyRateSource.CURRENCY_API, snap.source)
        assertEquals("2026-11-07", snap.dataThrough) // the response body's date wins
    }

    @Test
    fun `all three sources failing returns null rather than a fake value`() = runBlocking {
        val repo = repository(
            sdmx = HttpStatusCode.InternalServerError to "",
            xml = HttpStatusCode.InternalServerError to "",
            api = HttpStatusCode.InternalServerError to "",
        )
        assertNull(repo.refreshNow())
    }

    /**
     * A reset connection, a DNS failure or a read timeout all throw ordinary exceptions, not the
     * TimeoutCancellationException that [withTimeoutOrNull] handles. Without a guard around each single source, the first source that throws breaks the whole chain,
     * and the ECB XML / currency-api behind it never gets a chance to run.
     *
     * The old test covered "failure" with a 500 status, but with Ktor's default expectSuccess=false a 500 does not throw,
     * which conveniently masked this path.
     */
    @Test
    fun `it still falls back to the next source when the primary throws a network exception`() = runBlocking {
        val engine = MockEngine { request ->
            val url = request.url.toString()
            when {
                url.contains("data-api.ecb.europa.eu") -> throw IOException("connection reset")
                url.contains("eurofxref") -> respond(ecbXml, HttpStatusCode.OK)
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val repo = KOiLUsdCnyRateRepository(context, engine)
        val snap = repo.refreshNow(5_000)
        assertNotNull(snap)
        assertEquals(KOiLUsdCnyRateSource.ECB_XML, snap!!.source)
        assertEquals("2026-11-09", snap.dataThrough)
    }

    /**
     * The budget must be the total for the whole fallback chain, not one per source.
     * Three sources at 3s each with an 800ms total budget: a correct implementation returns in about 800ms (with none of the three finished);
     * the old implementation would wait 800×3 = 2400ms in sequence.
     */
    @Test
    fun `the total fallback time is bounded by the total budget, not one share per source`() = runBlocking {
        val engine = MockEngine {
            delay(3_000)
            respond(ecbXml, HttpStatusCode.OK)
        }
        val repo = KOiLUsdCnyRateRepository(context, engine)
        val startedAt = System.currentTimeMillis()
        val snap = repo.refreshNow(800)
        val cost = System.currentTimeMillis() - startedAt
        assertNull(snap)
        // the old implementation (800ms per source) measured 2542ms; the correct one about 800ms. The threshold is 1800ms,
        // leaving nearly 1s of margin on both sides to avoid a false red from CI jitter.
        assertTrue("total time ${cost}ms exceeds the 800ms total budget by too much (the old implementation was 800ms per source)", cost < 1_800)
    }

    /**
     * The budget must favour the primary source. A first ECB connection measured 11.5s: split three ways the primary gets only 5s, so a cold start necessarily
     * gets cut and drops to the "one day only" XML, making "the primary source is SDMX" an empty claim.
     * The old split (thirds) measured this case returning ECB_XML; the reserved split gives the primary 12s, enough to cover 11.5s.
     */
    @Test
    fun `the first-load budget favours the primary source rather than splitting three ways`() = runBlocking {
        val engine = MockEngine { request ->
            when {
                request.url.toString().contains("data-api.ecb.europa.eu") -> {
                    delay(11_500)
                    respond(sdmxCsv, HttpStatusCode.OK)
                }
                request.url.toString().contains("eurofxref") -> respond(ecbXml, HttpStatusCode.OK)
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val repo = KOiLUsdCnyRateRepository(context, engine)
        val snap = repo.refreshNow(KOiLUsdCnyRateRepository.FIRST_LOAD_TIMEOUT_MS)
        assertNotNull(snap)
        assertEquals(KOiLUsdCnyRateSource.SDMX, snap!!.source)
        assertEquals(3, snap.sampleDays)
    }

    /**
     * currentSnapshot is the UI's entry point for "is the rate ready / is it stale", and it differs from the [snapshot] Flow
     * in that the latter only emits on a successful background refresh, while the cache-read path (rateFor hitting DataStore) does not pass through it.
     * If the UI wrongly used the Flow's current value, "a cache exists but no refresh ran this round" would be misjudged as "the rate is not ready".
     * (Robolectric cases in one configuration share the DataStore singleton, so the assertion covers only the property that "the same value should be
     * readable after a refresh", which does not depend on the initial state, and does not assume the cache is empty when the test starts.)
     */
    @Test
    fun `currentSnapshot reads the DataStore cache, not only the in-memory Flow`() = runBlocking {
        val repo = repository(
            sdmx = HttpStatusCode.OK to sdmxCsv,
            xml = HttpStatusCode.OK to ecbXml,
            api = HttpStatusCode.OK to currencyApiJson,
        )
        val fresh = repo.refreshNow(5_000)!!
        assertEquals(fresh, repo.currentSnapshot())
    }
}
