package com.llpop.koil.data.oil

import com.llpop.koil.data.settings.KoilDataStores
import com.llpop.koil.util.AppClock
import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.llpop.koil.util.bestEffort
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.YearMonth
import kotlin.math.abs
import com.llpop.koil.data.net.KOiLHttpClient

/**
 * The FX cache lives in its own DataStore file.
 *
 * It is not put into `KOiL_settings`: that file has 48 subscribers (every setting in `AppSettings` is its own collector),
 * and DataStore re-emits the whole Preferences on any key change, so a 6-hour FX refresh would wake every unrelated subscriber.
 */
private val Context.KOiLFxStore
    get() = KoilDataStores.preferences(this, "KOiL_fx_rate")

/** Which chain the rate came from. Used only for logs and cache snapshots, never shown in the UI. */
@Serializable
enum class KOiLUsdCnyRateSource {
    /** ECB official SDMX API (primary): one request returns the USD/EUR and CNY/EUR series and supports any historical range */
    SDMX,

    /** ECB official eurofxref-daily.xml (backup): only the **latest trading day**'s full rate set, cannot rescue a historical month */
    ECB_XML,

    /** fawazahmed0/currency-api Cloudflare Pages channel (third route): a different institution, used only when the other two fail */
    CURRENCY_API,
}

/**
 * USD/CNY monthly-average snapshot.
 *
 * [month] + [rate] is the working-day average of the target month (the month of the latest point); [sampleDays] is the number of working days counted in it,
 * and below [KOiLUsdCnyRateRepository.MIN_SAMPLE_DAYS] it falls back to [fallbackRate] per the decided policy.
 *
 * [dataThrough] always comes from the **date inside the response body**, never the request date — ECB publishes nothing on Saturday,
 * and deriving it from the request date would label Friday's data as Saturday.
 */
@Serializable
data class KOiLUsdCnyRateSnapshot(
    val month: String,
    val rate: Double,
    val sampleDays: Int,
    val dataThrough: String,
    val fallbackMonth: String,
    val fallbackRate: Double,
    val fetchedAt: Long,
    val source: KOiLUsdCnyRateSource,
)

/** Return of [KOiLUsdCnyRateRepository.rateForDetailed]: the rate actually used plus the cache snapshot it was based on */
data class KOiLUsdCnyRateResult(
    val rate: Double,
    val snapshot: KOiLUsdCnyRateSnapshot,
)

/**
 * USD/CNY runtime fetching and caching, replacing the 35-month static table compiled into the code (the former `UsdCnyMonthly.RATES`) —
 * the static table only moves on release, so after three months without one every new month falls back to 1998-11's 6.6676 and the error grows linearly.
 *
 * The primary source is ECB SDMX rather than Frankfurter: the latter mirrors ECB and its v1 response header already carries `deprecation: @1779103800`
 * (flagged deprecated from 1998-05-18), so it cannot be a long-term primary; and v2 **is not the ECB fixing basis** (it returns values for 11-10, which ECB
 * never fixed, and invents a date for Saturdays when ECB has no data), which would point `dataThrough` at a non-existent date and make it incomparable
 * with the backtest basis (133.5 cannot be reproduced) — **switching to v2 is forbidden**. ECB SDMX is the official API and returns `USD/EUR` and
 * `CNY/EUR` in one request over any historical range.
 *
 * The rates are EUR-based and must be cross-converted (SDMX does not publish USD/CNY directly): take `CNY/EUR ÷ USD/EUR`, **dividing per day first and
 * averaging monthly afterwards**, never averaging first and dividing after — the latter amplifies the error in months with a volatile USD/EUR.
 *
 * Cache first, never blocking the first screen: with a cache it returns at once and refreshes in the background (ECB's first connect measured 11.5s, so waiting synchronously
 * leaves the first screen spinning); only a first install without a cache fetches synchronously, with the timeout relaxed to [FIRST_LOAD_TIMEOUT_MS].
 *
 * Fetch boundary: ECB fixes at 14:15 CET and publishes around 16:00 CET = 22:15 Beijing (DST) / 23:15 (standard time),
 * so during the day you always get the previous day's rate. That has no material effect on the estimate (off by 0.3% ≈ 2 CNY/tonne), but
 * [KOiLUsdCnyRateSnapshot.dataThrough] must reflect it truthfully.
 */
open class KOiLUsdCnyRateRepository(
    private val context: Context,
    engine: HttpClientEngine? = null,
) {

    companion object {
        /** Synchronous wait limit on a first install without a cache: ECB's first connect measured 11.5s, which the original 8s simply cut off */
        const val FIRST_LOAD_TIMEOUT_MS = 15_000L

        /** Upper limit for a regular background refresh */
        const val REFRESH_TIMEOUT_MS = 8_000L

        /** The target month needs at least this many working days to be used directly, otherwise the previous complete month is the fallback (decided policy) */
        const val MIN_SAMPLE_DAYS = 3

        /** The cache stays usable past this age but is marked stale */
        const val STALE_DAYS = 90L

        /** A deviation from the previous cached value beyond this ratio counts as abnormal (dirty data / tampering) and the old value is kept */
        const val MAX_DEVIATION = 0.03

        /** Plausible USD/CNY range: anything outside is dirty. The historical range is about 6.0–7.4, so there is margin but 0 or 60 is rejected */
        const val MIN_PLAUSIBLE_RATE = 5.0
        const val MAX_PLAUSIBLE_RATE = 9.0

        /** Minimum interval between two refreshes in the same process (across processes it relies on [KOiLUsdCnyRateSnapshot.fetchedAt]) */
        private const val REFRESH_MIN_INTERVAL_MS = 6L * 60 * 60 * 1000

        /**
         * The minimum time limit for one source within the total budget. The budget is split as "remaining ÷ remaining sources", so if the earlier ones spent most of it,
         * the third route may get only a few hundred milliseconds (a guaranteed timeout, i.e. not tried at all), hence a floor.
         * The outer [withTimeoutOrNull] still caps the total budget, so exceeding it here is harmless.
         */
        private const val MIN_PER_SOURCE_MS = 1_500L

        private val KEY_SNAPSHOT = stringPreferencesKey("KOiL-usd-cny-rate")

        /**
         * The SDMX primary. The `+` in `USD+CNY` is a legal literal character in the **path** (the HTTP spec only treats `+` as a space under form-urlencoded
         * query semantics), and Ktor does not rewrite it; `%2B` works too (both measured 200),
         * but the literal `+` is faster, so it is used. Do not hardcode "must be encoded" as a constraint.
         */
        private const val SDMX_URL =
            "https://data-api.ecb.europa.eu/service/data/EXR/D.USD+CNY.EUR.SP00.A"

        private const val ECB_XML_URL =
            "https://www.ecb.europa.eu/stats/eurofxref/eurofxref-daily.xml"

        private const val CURRENCY_API_URL =
            "https://latest.currency-api.pages.dev/v1/currencies/usd.json"
    }

    private val json = Json { ignoreUnknownKeys = true }

    // 15s is the **ceiling** for the first synchronous fetch: the background refresh is capped separately by an outer withTimeoutOrNull(8s),
    // the two layers each mind one thing — the client timeout keeps a single request from hanging, the outer one keeps a whole refresh from dragging.
    private val client: HttpClient = KOiLHttpClient.create(FIRST_LOAD_TIMEOUT_MS, engine)

    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _snapshot = MutableStateFlow<KOiLUsdCnyRateSnapshot?>(null)

    /** The current cache snapshot; updated after a successful background refresh, for the UI/ViewModel to notice and recompute the estimate */
    val snapshot: StateFlow<KOiLUsdCnyRateSnapshot?> = _snapshot.asStateFlow()

    private val _refreshed = MutableSharedFlow<KOiLUsdCnyRateSnapshot>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /**
     * Emits **only** when a fresh rate actually arrives from the network, never when [snapshot] merely recovers the disk
     * cache. Recomputing on that distinction matters: the disk-cache restore happens after a ViewModel has subscribed,
     * so listening to [snapshot] made every cold start recompute the estimate once for data that had not changed. The
     * cheap conflation above keeps the latest value without suspending the sender.
     */
    val refreshed: Flow<KOiLUsdCnyRateSnapshot> = _refreshed.asSharedFlow()

    @Volatile
    private var lastAttemptAt = 0L

    /**
     * The rate to use for the month of [date] (`yyyy-MM-dd` or `yyyy-MM`).
     *
     * Cache first: with a cache it returns at once and refreshes in the background; only without one does it fetch synchronously (the first-install path).
     * Returns null when everything fails — the caller must show "fetching the rate", never pass off 0/NaN as a rate.
     */
    open suspend fun rateFor(date: String): Double? = rateForDetailed(date)?.rate

    /**
     * The snapshot-carrying version of [rateFor]: it also returns the cache snapshot this value was based on.
     * The estimator passes it back to the UI to judge staleness — do not re-read [currentSnapshot] afterwards: a rateFor cache hit
     * triggers a background refresh, and if that finishes before the re-read, isStale mistakes the old value for new data.
     */
    open suspend fun rateForDetailed(date: String): KOiLUsdCnyRateResult? {
        val cached = loadSnapshot()
        if (cached != null) {
            refreshInBackground()
            return pick(cached, date)?.let { KOiLUsdCnyRateResult(it, cached) }
        }
        val fresh = refreshNow(FIRST_LOAD_TIMEOUT_MS) ?: return null
        return pick(fresh, date)?.let { KOiLUsdCnyRateResult(it, fresh) }
    }

    /** Whether the cache is stale (older than [STALE_DAYS] days): still usable, but the UI may soften its wording accordingly */
    fun isStale(snapshot: KOiLUsdCnyRateSnapshot, now: Long = AppClock.millis()): Boolean =
        now - snapshot.fetchedAt > STALE_DAYS * 24 * 60 * 60 * 1000

    /**
     * The current cache snapshot (memory → DataStore, no network, no background refresh).
     * [snapshot] is published only on a successful background refresh and not on the cache-read path — the UI must come here to judge "is the rate ready /
     * is it stale", otherwise "cached but never refreshed" is misjudged as "rate not ready".
     */
    open suspend fun currentSnapshot(): KOiLUsdCnyRateSnapshot? = loadSnapshot()

    /**
     * Value selection per the decided policy:
     * - the target month is the cached month and the sample is sufficient → the monthly average;
     * - the target month is the cached month with fewer than [MIN_SAMPLE_DAYS] → the previous complete month;
     * - the target month is **older** than the cached month → fallbackRate (the month before the cached month): the cached rate belongs to
     *   a future month, and converting historical data with it would use data that never happened;
     * - the target month is **newer** than the cached month → the cache is stale, so only the cached value approximates it (a bounded value beats returning null and losing the whole estimate).
     */
    internal fun pick(snapshot: KOiLUsdCnyRateSnapshot, date: String): Double? {
        val month = date.take(7)
        val fallback = snapshot.fallbackRate.takeIf { it in MIN_PLAUSIBLE_RATE..MAX_PLAUSIBLE_RATE }
        return when {
            month == snapshot.month ->
                if (snapshot.sampleDays >= MIN_SAMPLE_DAYS) snapshot.rate else fallback ?: snapshot.rate

            month < snapshot.month ->
                // fallbackRate only guarantees "the month before the cached month". For an older target month (two or more months back) it
                // is also an approximation, but that case does not arise: dataDate trails the cached month by at most about a month.
                fallback ?: snapshot.rate

            else -> snapshot.rate
        }
    }

    // ---------- Cache read/write ----------

    private suspend fun loadSnapshot(): KOiLUsdCnyRateSnapshot? {
        _snapshot.value?.let { return it }
        val raw = runCatching { context.KOiLFxStore.data.first()[KEY_SNAPSHOT] }.getOrNull()
            ?: return null
        val parsed = runCatching { json.decodeFromString<KOiLUsdCnyRateSnapshot>(raw) }.getOrNull()
            ?: return null
        _snapshot.value = parsed
        return parsed
    }

    private suspend fun save(snapshot: KOiLUsdCnyRateSnapshot) {
        bestEffort {
            context.KOiLFxStore.edit { it[KEY_SNAPSHOT] = json.encodeToString(snapshot) }
        }
    }

    /** Background refresh: no repeat within 6 hours, one at a time (a failed tryLock yields, never queues) */
    private fun refreshInBackground() {
        val now = AppClock.millis()
        if (now - lastAttemptAt < REFRESH_MIN_INTERVAL_MS) return
        lastAttemptAt = now
        scope.launch { bestEffort { refreshNow(REFRESH_TIMEOUT_MS) } }
    }

    /**
     * One synchronous refresh (for the first install and tests).
     *
     * Returns null at once when a refresh is already running (no queueing), so a ViewModel triggering it repeatedly does not stack requests.
     */
    suspend fun refreshNow(timeoutMs: Long = REFRESH_TIMEOUT_MS): KOiLUsdCnyRateSnapshot? {
        if (!mutex.tryLock()) return null
        try {
            // Record the attempt here as well as in refreshInBackground: the first-install path calls refreshNow directly,
            // so without this the freshly written cache made the very next rateForDetailed call see lastAttemptAt == 0
            // and immediately fire a second request for data it had just fetched.
            lastAttemptAt = AppClock.millis()
            val previous = _snapshot.value ?: loadSnapshot()
            val fresh = fetchFirstAvailable(timeoutMs, previous) ?: return null
            save(fresh)
            _snapshot.value = fresh
            // Only a real refresh tells subscribers to recompute; a disk-cache restore does not (see [refreshed])
            _refreshed.tryEmit(fresh)
            return fresh
        } finally {
            mutex.unlock()
        }
    }

    // ---------- Fallback chain ----------

    /**
     * Takes the first usable result in the order SDMX → ECB XML → currency-api.
     *
     * The first two are the same institution (ECB): when the SDMX API is down the XML still works; but they are **not data-level redundancy** —
     * when ECB's fixing itself is abnormal they fail together. Real cross-institution redundancy comes from the third route.
     */
    private suspend fun fetchFirstAvailable(
        timeoutMs: Long,
        previous: KOiLUsdCnyRateSnapshot?,
    ): KOiLUsdCnyRateSnapshot? = withTimeoutOrNull(timeoutMs) {
        val attempts = listOf<suspend () -> List<Pair<String, Double>>>(
            { fetchSdmx() },
            { fetchEcbXml() },
            { fetchCurrencyApi() },
        )
        val sources = listOf(
            KOiLUsdCnyRateSource.SDMX,
            KOiLUsdCnyRateSource.ECB_XML,
            KOiLUsdCnyRateSource.CURRENCY_API,
        )
        val startedAt = AppClock.millis()
        for (i in attempts.indices) {
            // The budget goes to the current source first, reserving only the minimum fallback for later ones (MIN_PER_SOURCE_MS × remaining).
            // It cannot be split evenly: with an even split the primary gets only 5s of its 15s, while ECB's first connect measured 11.5s, so a cold start necessarily
            // cuts the primary and lands on the "one day only" XML — the total budget then means nothing.
            val remaining = timeoutMs - (AppClock.millis() - startedAt)
            if (remaining <= 0) return@withTimeoutOrNull null
            val reserve = MIN_PER_SOURCE_MS * (attempts.size - i - 1)
            val share = maxOf(remaining - reserve, MIN_PER_SOURCE_MS)
            val points = attemptOrNull(attempts[i], share) ?: continue
            val snapshot = aggregate(points, sources[i], previous) ?: continue
            return@withTimeoutOrNull snapshot
        }
        null
    }

    /**
     * Runs one source, classifying every failure as "this source is unavailable" (returning null and moving on).
     *
     * It must not be written as `runCatching { ... }`: that also swallows [CancellationException],
     * which would defeat both the outer total budget and coroutine cancellation (the inner catch keeps running and the outer timeout means nothing).
     * Connection, DNS and HTTP-timeout failures all throw ordinary exceptions that must be caught here —
     * `withTimeoutOrNull` handles only the timeout it produces itself.
     */
    private suspend fun attemptOrNull(
        call: suspend () -> List<Pair<String, Double>>,
        timeoutMs: Long,
    ): List<Pair<String, Double>>? = try {
        withTimeoutOrNull(timeoutMs) { call() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        null
    }

    /**
     * Daily point set → monthly-average snapshot. Three guard rails live here too:
     * 1. every single point must fall within [MIN_PLAUSIBLE_RATE]~[MAX_PLAUSIBLE_RATE];
     * 2. a deviation above [MAX_DEVIATION] from the previous cached value for the same month counts as abnormal and the whole result is discarded (keeping the old value);
     * 3. [KOiLUsdCnyRateSnapshot.dataThrough] takes the maximum date in the point set, never "today".
     */
    internal fun aggregate(
        points: List<Pair<String, Double>>,
        source: KOiLUsdCnyRateSource,
        previous: KOiLUsdCnyRateSnapshot?,
    ): KOiLUsdCnyRateSnapshot? {
        val usable = points.filter { (date, value) ->
            date.length >= 10 && value.isFinite() && value in MIN_PLAUSIBLE_RATE..MAX_PLAUSIBLE_RATE
        }
        if (usable.isEmpty()) return null
        val sorted = usable.sortedBy { it.first }
        val latest = sorted.last()
        val month = latest.first.take(7)
        val inMonth = sorted.filter { it.first.take(7) == month }
        if (inMonth.isEmpty()) return null
        val rate = inMonth.sumOf { it.second } / inMonth.size

        if (previous != null && previous.month == month && previous.rate > 0 &&
            abs(rate - previous.rate) / previous.rate > MAX_DEVIATION
        ) {
            return null
        }

        val previousMonth = YearMonth.parse(month).minusMonths(1).toString()
        val previousPoints = sorted.filter { it.first.take(7) == previousMonth }
        val fallbackRate = if (previousPoints.isNotEmpty()) {
            previousPoints.sumOf { it.second } / previousPoints.size
        } else {
            previous?.rate ?: 0.0
        }

        return KOiLUsdCnyRateSnapshot(
            month = month,
            rate = rate,
            sampleDays = inMonth.size,
            dataThrough = latest.first,
            fallbackMonth = previousMonth,
            fallbackRate = fallbackRate,
            fetchedAt = AppClock.millis(),
            source = source,
        )
    }

    // ---------- Fetching and parsing of the three sources ----------

    /**
     * Primary: ECB SDMX csvdata.
     *
     * The range is "1st of last month ~ today" so that both the target month and the previous complete month are available — when `sampleDays < 3`
     * the previous month's average is the fallback, and fetching only the current month would leave the fallback with no data.
     */
    private suspend fun fetchSdmx(): List<Pair<String, Double>> {
        val today = AppClock.todayIn(CN_ZONE)
        val start = today.withDayOfMonth(1).minusMonths(1)
        val url = "$SDMX_URL?startPeriod=$start&endPeriod=$today&format=csvdata"
        return parseSdmx(client.get(url).bodyAsText())
    }

    /**
     * Parses SDMX CSV. The columns are fixed:
     * `KEY,FREQ,CURRENCY,CURRENCY_DENOM,EXR_TYPE,EXR_SUFFIX,TIME_PERIOD,OBS_VALUE,...`,
     * followed by a comma-bearing `TITLE` (quoted), so `limit = 9` splits only the first 9 fields and quoted content cannot interfere.
     */
    internal fun parseSdmx(body: String): List<Pair<String, Double>> {
        val usdPerEur = HashMap<String, Double>()
        val cnyPerEur = HashMap<String, Double>()
        body.lineSequence().forEach { line ->
            val cols = line.split(",", limit = 9)
            if (cols.size < 8) return@forEach
            val key = cols[0]
            if (!key.startsWith("EXR.")) return@forEach
            val period = cols[6].trim()
            if (period.length < 10) return@forEach
            val value = cols[7].trim().toDoubleOrNull() ?: return@forEach
            if (value <= 0) return@forEach
            when {
                key.startsWith("EXR.D.USD.") -> usdPerEur[period] = value
                key.startsWith("EXR.D.CNY.") -> cnyPerEur[period] = value
            }
        }
        return usdPerEur.keys.intersect(cnyPerEur.keys).sorted().mapNotNull { date ->
            val usd = usdPerEur.getValue(date)
            val cny = cnyPerEur.getValue(date)
            // Per-day division: USD/CNY = (CNY per EUR) ÷ (USD per EUR)
            if (usd > 0 && cny > 0) date to cny / usd else null
        }
    }

    /**
     * Backup: the official ECB XML.
     *
     * The capability boundary is fixed: the file holds a single `<Cube time='yyyy-mm-dd'>`, i.e. the 29 currencies of **the latest trading day**,
     * so it can supply neither a historical month nor "the end point of the current month". In the fallback chain it only fills in "the latest day".
     */
    private suspend fun fetchEcbXml(): List<Pair<String, Double>> =
        parseEcbXml(client.get(ECB_XML_URL).bodyAsText())

    internal fun parseEcbXml(body: String): List<Pair<String, Double>> {
        val time = Regex("""time='(\d{4}-\d{2}-\d{2})'""").find(body)?.groupValues?.get(1)
            ?: return emptyList()
        fun rate(code: String): Double? = Regex("""<Cube currency='$code' rate='([0-9.]+)'/>""")
            .find(body)?.groupValues?.get(1)?.toDoubleOrNull()
        val usd = rate("USD") ?: return emptyList()
        val cny = rate("CNY") ?: return emptyList()
        if (usd <= 0 || cny <= 0) return emptyList()
        return listOf(time to cny / usd)
    }

    /**
     * Third route: fawazahmed0/currency-api (Cloudflare Pages channel).
     *
     * It is an aggregator internally and its cross rates are inconsistent (measured: deriving EUR/CNY from its own `usd.eur` differs from ECB by 0.26%),
     * so only `usd.cny` is used on its own, and **only the `date` in the response body counts**; the jsDelivr channel's date trails a day,
     * hence the Pages domain is always used.
     */
    private suspend fun fetchCurrencyApi(): List<Pair<String, Double>> =
        parseCurrencyApi(client.get(CURRENCY_API_URL).bodyAsText())

    internal fun parseCurrencyApi(body: String): List<Pair<String, Double>> {
        val root = runCatching { json.decodeFromString<CurrencyApiResponse>(body) }.getOrNull()
            ?: return emptyList()
        if (root.date.length < 10) return emptyList()
        val cny = root.usd["cny"] ?: return emptyList()
        if (!cny.isFinite() || cny <= 0) return emptyList()
        return listOf(root.date to cny)
    }

    @Serializable
    private data class CurrencyApiResponse(
        val date: String = "",
        val usd: Map<String, Double> = emptyMap(),
    )
}
