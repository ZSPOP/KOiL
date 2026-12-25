package com.llpop.koil.data.oil

import com.llpop.koil.util.AppClock
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.util.Locale
import com.llpop.koil.data.net.KOiLHttpClient

/**
 * Fuel-price fetching (the apizero API is gone, single source): primary youjia.abapi.cn (GET chart-data.php,
 * full historical curve + today's price), 8s timeout, success=false on failure (the caller has a fallback chain).
 *
 * Source inventory / measured responses / dependencies live in API_SOURCES.md at the repo root — update it whenever the network layer or a source changes;
 * per user requirement the source is never shown on the settings page. Division of labour: the historical price curve and today's price go through abapi; window days go through
 * xxapi/ruseo anchors → abapi curve → local projection (see OilPriceDbSyncer); the predicted magnitude goes through the official EIA estimate
 * plus a Tencent live fallback (see CrudeOilEstimator); holidays come from the chinese-days CDN.
 */
/**
 * EIA Brent spot daily series + official release date.
 *
 * [points] is sorted ascending by date and merged by date with the increment winning; [releaseDate] is the increment chain's `release_date`
 * (`yyyy-MM-dd`), null when the increment is unavailable — only that field degrades, [points] still returns the v2 part.
 * The two fields are deliberately separate: `points.last()` is "data through which day", [releaseDate] is "when the source published it";
 * measured 3 days apart (11-06 data published in the 11-09 batch), and merging them leaves no way to explain the lag to users.
 */
data class KOiLEiaBrentSeries(
    val points: List<Pair<String, Double>>,
    val releaseDate: String? = null,
)

/**
 * Source administrative name → app province key ([Provinces.ALL]).
 *
 * xxapi returns full administrative names (province / municipality / autonomous-region suffixes) while the database key is the short name.
 * **A wrong mapping raises no error, it just makes that province's price permanently unfindable** (all four cells empty),
 * so suffixes are stripped uniformly and [Provinces.isValid] validates the result: anything outside the 31-province table (HK/Macao/Taiwan) returns null.
 */
internal fun normalizeRegionName(raw: String?): String? {
    val name = raw?.trim().orEmpty()
    if (name.isEmpty()) return null
    val stripped = name
        .removeSuffix("\u7279\u522B\u884C\u653F\u533A")
        .removeSuffix("\u7EF4\u543E\u5C14\u81EA\u6CBB\u533A")
        .removeSuffix("\u58EE\u65CF\u81EA\u6CBB\u533A")
        .removeSuffix("\u56DE\u65CF\u81EA\u6CBB\u533A")
        .removeSuffix("\u81EA\u6CBB\u533A")
        .removeSuffix("\u7701")
        .removeSuffix("\u5E02")
    return Provinces.fromApiName(stripped) ?: Provinces.normalize(stripped)
}

// open: unit tests need to override fetchYoujiaHistory to inject a fake curve (regression for back-filling an empty province)
open class OilPriceNetwork internal constructor(
    private val holidayCache: ChinaHolidayCache? = null,
    httpEngine: HttpClientEngine? = null,
) {

    /**
     * What the last [fetchEiaBrentDaily] saw. The estimator folds it into [EiaProbe] so the settings row can say
     * "refused" instead of leaving the user staring at a silent downgrade. Volatile because a refresh runs off the
     * main thread while the settings screen may read it.
     */
    @Volatile
    var lastEiaStatus: EiaProbeStatus = EiaProbeStatus.FAILED
        private set

    companion object {
        const val TIMEOUT_MS = 8000L
        /** Live price source (xxapi primary) — one response covers all 31 provinces, including this round's change */
        private const val XXAPI_URL = "https://v2.xxapi.cn/api/oilPrice"
        /** Live source backup (ruseo, a same-source mirror of xxapi with different field names) */
        private const val RUSEO_URL = "https://api.ruseo.cn/api/oilprice"
        /**
         * Measured: without this UA some nodes return an empty array, and a wrong province code silently returns empty too
         */
        private const val LIVE_SOURCE_UA = "KOiL"
        /**
         * EIA sits behind Akamai, which answers **403 + an HTML "Access Denied" page** to client signatures it does not
         * recognise. Measured against the live v2 endpoint on 1998-12-19: `Ktor client`, `Dart/3.5`, a bare `Mozilla/5.0`
         * and our own `KOiL/1.0` all got that 403 (a 422-byte HTML body), while `okhttp`, `okhttp/4.12.0`, `curl/…`,
         * `python-requests/…` and `Apache-HttpClient/…` returned the JSON. Ktor's engine is OkHttp underneath, so naming
         * it states the truth; without it the whole EIA branch silently collapses to the Tencent single-day reference.
         */
        private const val EIA_USER_AGENT = "KOiL/1.0 okhttp/4.12.0"
        /** Per-call limit for the holiday CDN: a single 8s call makes the first screen visibly wait on a weak network, so it is 4s */
        private const val CDN_TIMEOUT_MS = 4_000L
        /** Per-page limit for NDRC announcements: pagination fetches at most 11 pages, and 8s per page is unacceptable on a weak network */
        private const val NDRC_PAGE_TIMEOUT_MS = 6_000L
        /** Code -> upstream label, kept for callers that still print a source-side label. Delegates to [FuelGrades]. */
        val GRADE_LABELS: Map<String, String> = FuelGrades.ALL.associateWith { FuelGrades.apiLabel(it) }
        private val YOUJIA_GRADE_MAP = mapOf(
            "p92" to "92", "p95" to "95", "p98" to "98", "p0" to "0",
        )
    }

    private val json = Json { ignoreUnknownKeys = true }

    private val client: HttpClient by lazy {
        KOiLHttpClient.create(TIMEOUT_MS, engine = httpEngine, json = json)
    }

    // ===== Primary source: youjia.abapi.cn =====

    @Serializable
    private data class YoujiaChartResponse(
        val dates: List<String> = emptyList(),
        val p92: List<Double> = emptyList(),
        val p95: List<Double> = emptyList(),
        val p98: List<Double> = emptyList(),
        val p0: List<Double> = emptyList(),
        val history: List<YoujiaHistoryEntry> = emptyList(),
    )

    @Serializable
    private data class YoujiaHistoryEntry(
        val date: String? = null,
        val c92: Double? = null,
        val c95: Double? = null,
        val c98: Double? = null,
        val c0: Double? = null,
    )

    suspend fun fetchFromYoujia(province: String): OilPriceResponse {
        // [province] is a storage code; the upstream API only answers to the Chinese short name, so the translation happens here
        val apiProvince = Provinces.apiName(province)
        val url = "https://youjia.abapi.cn/api/chart-data.php?province=${java.net.URLEncoder.encode(apiProvince, "UTF-8")}"
        return try {
            val body = client.get(url).bodyAsText()
            val resp = json.decodeFromString<YoujiaChartResponse>(body)
            if (resp.dates.isEmpty() || resp.p92.isEmpty()) {
                OilPriceResponse(success = false, error = PriceDbFailure.PAYLOAD)
            } else {
                val lastIdx = resp.dates.size - 1
                // The primary curve's last date (may be a stale historical date): normalized before returning, and the syncer checks whether it is today
                val updateDate = OilPriceDateUtil.normalize(resp.dates[lastIdx])
                val data = YOUJIA_GRADE_MAP.mapNotNull { (key, grade) ->
                    val prices = when (key) {
                        "p92" -> resp.p92
                        "p95" -> resp.p95
                        "p98" -> resp.p98
                        else -> resp.p0
                    }
                    // dates and the per-grade arrays are not guaranteed to be the same length (98 and 0 are usually shorter). Out of bounds skips only that grade;
                    // a short array must not turn the whole request into success=false — that would lose 92/95 as well.
                    val px = prices.getOrNull(lastIdx) ?: return@mapNotNull null
                    OilPriceInfo(
                        grade = grade,
                        gradeCode = grade,
                        price = px,
                        updateDate = updateDate ?: "",
                        source = "youjia.abapi.cn",
                    )
                }
                OilPriceResponse(
                    success = data.isNotEmpty() && updateDate != null,
                    province = province,
                    updateDate = updateDate,
                    data = data,
                    error = if (data.isEmpty()) PriceDbFailure.PAYLOAD else if (updateDate == null) PriceDbFailure.DATE else null,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            OilPriceResponse(success = false, error = PriceDbFailure.NETWORK)
        }
    }

    /** A whole year of history points from the primary source (range=year measured 1998-10-24: about 220–222 points covering nearly a year, including adjustment-window jumps) */
    data class YoujiaHistoryPoint(
        val date: String,
        val p92: Double?,
        val p95: Double?,
        val p98: Double?,
        val p0: Double?,
        val change92: Double? = null,
        val change95: Double? = null,
        val change98: Double? = null,
        val change0: Double? = null,
    )

    /**
     * Fetches a whole year of the primary curve: chart-data.php?province=X&range=year.
     * Returns the curve points (date + 4 grades); emptyList on failure/empty (the caller decides whether to retry or skip).
     */
    open suspend fun fetchYoujiaHistory(province: String): List<YoujiaHistoryPoint> {
        // [province] is a storage code; the upstream API only answers to the Chinese short name
        val apiProvince = Provinces.apiName(province)
        val url = "https://youjia.abapi.cn/api/chart-data.php?province=${java.net.URLEncoder.encode(apiProvince, "UTF-8")}&range=year"
        return try {
            val body = client.get(url).bodyAsText()
            val resp = json.decodeFromString<YoujiaChartResponse>(body)
            if (resp.dates.isEmpty()) return emptyList()
            val changesByDate = resp.history.mapNotNull { entry ->
                val date = entry.date?.let(OilPriceDateUtil::normalize) ?: return@mapNotNull null
                date to entry
            }.toMap()
            resp.dates.mapIndexedNotNull { i, date ->
                val norm = OilPriceDateUtil.normalize(date) ?: return@mapIndexedNotNull null
                val change = changesByDate[norm]
                YoujiaHistoryPoint(
                    date = norm,
                    p92 = resp.p92.getOrNull(i),
                    p95 = resp.p95.getOrNull(i),
                    p98 = resp.p98.getOrNull(i),
                    p0 = resp.p0.getOrNull(i),
                    change92 = change?.c92,
                    change95 = change?.c95,
                    change98 = change?.c98,
                    change0 = change?.c0,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }

    // ===== Authoritative adjustment window days: NDRC website xwfb list (1 January this year to today, adjustments and stranded) =====
    // Measured (1998-10-24): the https://www.ndrc.gov.cn/xwdt/xwfb/ list page plus index_N.html pagination reaches any past year;
    // announcement titles read "<date> domestic refined-oil prices not adjusted" / "<date> the state continues regulation, refined-oil prices adjusted appropriately";
    // year + month/day is the authoritative adjustment window day. A failed fetch returns emptyList (the caller degrades to abapi's original date).
    private val ndrcDateRegex = Regex("""title="(\d{4})\u5E74(\d{1,2})\u6708(\d{1,2})\u65E5[^"]*\u6210\u54C1\u6CB9[^"]*""")

    /**
     * Fetches all of this year's (1 January to today) adjustment window days from NDRC (yyyy-MM-dd, ascending, de-duplicated, including stranded windows).
     * Paginates from the first page through index_N until a page has no current-year announcement (previous year reached); a page parse failure is skipped and all failing returns emptyList.
     */
    suspend fun fetchNdrcAdjustDates(): List<String> {
        val today = AppClock.todayIn(CN_ZONE)
        val year = today.year
        val dates = sortedSetOf<String>()
        var page = 0
        while (page <= 10) {
            val url = if (page == 0) "https://www.ndrc.gov.cn/xwdt/xwfb/"
            else "https://www.ndrc.gov.cn/xwdt/xwfb/index_$page.html"
            val html = try {
                // 6s per page: the whole chain once reached 11 pages × 8s in the worst case, leaving the first screen blank for a long time on a weak network
                withTimeoutOrNull(NDRC_PAGE_TIMEOUT_MS) { client.get(url).bodyAsText() } ?: break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                break
            }
            if (html.isBlank()) break
            var anyCurrentYear = false
            ndrcDateRegex.findAll(html).forEach { m ->
                val y = m.groupValues[1].toInt()
                val mon = m.groupValues[2].toInt()
                val d = m.groupValues[3].toInt()
                if (y == year && (mon in 1..12) && (d in 1..31)) {
                    anyCurrentYear = true
                    val date = "%04d-%02d-%02d".format(Locale.ROOT, y, mon, d)
                    if (date <= today.format(java.time.format.DateTimeFormatter.ISO_LOCAL_DATE)) {
                        dates.add(date)
                    }
                } else if (y > year) {
                    // Rare: an announcement for a future year, ignored
                }
            }
            // No current-year announcement left on this page → the previous year was reached, stop
            if (!anyCurrentYear) break
            page++
            delay(150)
        }
        return dates.toList()
    }

    // ===== Holiday source: chinese-days (jsDelivr CDN + npm, including make-up workdays) =====
    // Measured (1998-10-24): https://cdn.jsdelivr.net/npm/chinese-days/dist/years/{year}.json
    // Returns {"holidays":{date:info}, "workdays":{date:info}, "inLieuDays":{...}};
    // holidays = days off, workdays = make-up workdays (weekend shifts). This supports projecting the yearly adjustment windows per the
    // Measures for Petroleum Price Management (one window every 10 workdays, postponed at holidays, make-up workdays counted as workdays).
    // jsDelivr CDN + npm distribution, a GitHub Action scraping State Council notices → stable, long maintained, key-free.
    @Serializable
    private data class ChineseDaysPayload(
        val holidays: Map<String, String> = emptyMap(),
        val workdays: Map<String, String> = emptyMap(),
    )

    /** This year's holiday data: days off + make-up workdays (date sets, yyyy-MM-dd). Empty on failure (the caller degrades). */
    data class ChinaHolidays(val holidayDates: Set<String>, val workdayDates: Set<String>) {
        companion object { val EMPTY = ChinaHolidays(emptySet(), emptySet()) }
    }

    /** Fetches holidays + make-up days for the given year; empty when every source fails. */
    suspend fun fetchChinaHolidays(year: Int): ChinaHolidays =
        fetchChinaHolidaysOrNull(year) ?: ChinaHolidays.EMPTY

    /**
     * Fetches one year's holiday data and returns null when no source produced a usable payload.
     * The nullable result lets cross-year projection distinguish "ordinary weekend" from "holiday calendar unavailable".
     */
    suspend fun fetchChinaHolidaysOrNull(year: Int): ChinaHolidays? {
        fetchRemoteChinaHolidays(year)?.let { remote ->
            withContext(Dispatchers.IO) { holidayCache?.writeRaw(year, remote.raw) }
            return remote.holidays
        }

        val cachedRaw = withContext(Dispatchers.IO) { holidayCache?.readRaw(year) } ?: return null
        return parseChinaHolidays(cachedRaw)
    }

    private suspend fun fetchRemoteChinaHolidays(year: Int): RemoteHolidayPayload? {
        // Multi-CDN fallback: jsDelivr (measured 502 on some networks) → the domestic npmmirror → unpkg as last resort.
        // 4s per CDN: with one shared 8s global timeout, 3 years × 3 sources serially could take 72s in the worst case on a weak network.
        val urls = listOf(
            "https://cdn.jsdelivr.net/npm/chinese-days/dist/years/$year.json",
            "https://registry.npmmirror.com/chinese-days/latest/files/dist/years/$year.json",
            "https://unpkg.com/chinese-days/dist/years/$year.json",
        )
        for (url in urls) {
            try {
                val body = withTimeoutOrNull(CDN_TIMEOUT_MS) { client.get(url).bodyAsText() } ?: continue
                val holidays = parseChinaHolidays(body) ?: continue
                return RemoteHolidayPayload(body, holidays)
            } catch (e: CancellationException) {
                // An outer cancellation (page left / process reclaimed) must propagate; a timeout returns null from withTimeoutOrNull and does not come here
                throw e
            } catch (e: Exception) {
                continue
            }
        }
        return null
    }

    internal fun parseChinaHolidays(body: String): ChinaHolidays? {
        return try {
            val payload = json.decodeFromString<ChineseDaysPayload>(body)
            if (payload.holidays.isEmpty() && payload.workdays.isEmpty()) {
                null
            } else {
                ChinaHolidays(payload.holidays.keys, payload.workdays.keys)
            }
        } catch (_: Exception) {
            null
        }
    }

    private data class RemoteHolidayPayload(
        val raw: String,
        val holidays: ChinaHolidays,
    )

    /**
     * Today's price fetch: live source first, historical curve source as fallback. The two roles differ (see API_SOURCES.md):
     * - today's price: xxapi (primary) → ruseo (same-source mirror) → youjia (fallback, lags 1–2 days)
     * - historical curve / seeding: youjia `range=year` (the only source with a full-year curve; its lag is absorbed by window normalization)
     *
     * Today's price must come from a live source: when youjia lags it pushes the date to today but keeps the old price, and the check becomes
     * "database = sample → no change → day after the window → stranded" (1998-11-13 case: the official price dropped 645 CNY/tonne at 24:00 the day before,
     * youjia still showed 8.91 while xxapi already had 8.39 / change −0.52).
     *
     * Returns (primary, secondary): primary is the source that can represent today's price; when every live source fails it degrades to youjia,
     * where [OilPriceInfo.change] is null so the check never concludes "stranded" from it (see OilPriceDbSyncer).
     */
    suspend fun fetchBothSources(province: String): Pair<OilPriceResponse, OilPriceResponse> =
        coroutineScope {
            val liveDeferred = async {
                fetchFromXxapi(province).takeIf { it.success } ?: fetchFromRuseo(province)
            }
            val historyDeferred = async { fetchFromYoujia(province) }
            val live = liveDeferred.await()
            val history = historyDeferred.await()
            if (live.success) live to history else history to live
        }

    /** Live source xxapi: one response covers 31 provinces × 89/92/95/98/0 with this round's change */
    open suspend fun fetchFromXxapi(province: String): OilPriceResponse = try {
        val body = client.get(XXAPI_URL) {
            header("User-Agent", LIVE_SOURCE_UA)
        }.bodyAsText()
        val items = json.decodeFromString<XxapiResponse>(body).data
        liveNationwide(
            province = province,
            source = "xxapi",
            rawCount = items.size,
            parsed = items.mapNotNull { item ->
                val name = normalizeRegionName(item.regionName) ?: return@mapNotNull null
                name to LiveRow(
                    date = item.date,
                    rows = listOfNotNull(
                        item.n92?.let { "92" to (it to item.n92Change) },
                        item.n95?.let { "95" to (it to item.n95Change) },
                        item.n98?.let { "98" to (it to item.n98Change) },
                        item.n0?.let { "0" to (it to item.n0Change) },
                    ),
                )
            },
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        OilPriceResponse(success = false, province = province, error = PriceDbFailure.NETWORK)
    }

    /** Live source ruseo (same-source mirror of xxapi, different field names): the backup when xxapi fails */
    open suspend fun fetchFromRuseo(province: String): OilPriceResponse = try {
        val body = client.get(RUSEO_URL) {
            header("User-Agent", LIVE_SOURCE_UA)
        }.bodyAsText()
        val items = json.decodeFromString<RuseoResponse>(body).data?.list.orEmpty()
        liveNationwide(
            province = province,
            source = "ruseo",
            rawCount = items.size,
            parsed = items.mapNotNull { item ->
                val name = normalizeRegionName(item.region) ?: return@mapNotNull null
                name to LiveRow(
                    date = item.date,
                    rows = listOfNotNull(
                        item.g92?.let { "92" to (it to item.g92Chg) },
                        item.g95?.let { "95" to (it to item.g95Chg) },
                        item.g98?.let { "98" to (it to item.g98Chg) },
                        item.d0?.let { "0" to (it to item.d0Chg) },
                    ),
                )
            },
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        OilPriceResponse(success = false, province = province, error = PriceDbFailure.NETWORK)
    }

    /** Raw row of one province from a live source (intermediate form before assembly) */
    private data class LiveRow(
        val date: String?,
        val rows: List<Pair<String, Pair<Double, Double?>>>,
    )

    /**
     * Assembles one nationwide response into "this province's [OilPriceResponse] + all provinces' data ([OilPriceResponse.siblings])".
     *
     * [OilPriceResponse.siblings] feeds `OilPriceDbSyncer.reconcileLatestWindow` for the nationwide correction:
     * a past stranded back-fill wrote all 31 provinces wrong for the day and fixing only the default province was not enough; one response already
     * carries the whole country, so expanding to all of it costs no extra network requests.
     */
    private fun liveNationwide(
        province: String,
        source: String,
        rawCount: Int,
        parsed: List<Pair<String, LiveRow>>,
    ): OilPriceResponse {
        val all = parsed.associate { (name, row) -> name to buildLiveRow(row.date, source, row.rows) }
        val mine = all[province]
        if (mine == null) {
            return OilPriceResponse(
                success = false,
                province = province,
                error = PriceDbFailure.NO_ROW,
                siblings = all,
            )
        }
        val date = mine.firstOrNull()?.updateDate?.ifBlank { null }
        return OilPriceResponse(
            success = mine.isNotEmpty() && date != null,
            province = province,
            updateDate = date,
            data = mine,
            siblings = all,
            error = when {
                mine.isEmpty() -> PriceDbFailure.NO_ROW
                date == null -> PriceDbFailure.DATE
                else -> null
            },
        )
    }

    /** Assembles [OilPriceInfo] for one province's 4 grades (shared by xxapi / ruseo) */
    private fun buildLiveRow(
        date: String?,
        source: String,
        rows: List<Pair<String, Pair<Double, Double?>>>,
    ): List<OilPriceInfo> {
        val normDate = date?.let { OilPriceDateUtil.normalize(it) }.orEmpty()
        return rows.map { (grade, pair) ->
            val (price, change) = pair
            OilPriceInfo(
                grade = grade,
                gradeCode = grade,
                price = price,
                updateDate = normDate,
                source = source,
                change = change,
            )
        }
    }

    // ===== Anchor backup sources: ruseo / xxapi =====
    // Measured (1998-10-26): both are mirrors of the same source (identical prices) and both dates are the latest window's effective date
    // (e.g. 10-16 = the 10-15 window effective at 24:00); so date − 1 = the real window day (including stranded windows).
    // Both are used only for the anchor window day; the historical curve comes from abapi (fetchYoujiaHistory).

    @Serializable
    private data class RuseoPriceItem(
        val region: String? = null,
        val date: String? = null,
        @SerialName("gasoline_92") val g92: Double? = null,
        @SerialName("gasoline_95") val g95: Double? = null,
        @SerialName("gasoline_98") val g98: Double? = null,
        @SerialName("diesel_0") val d0: Double? = null,
        @SerialName("gasoline_92_chg") val g92Chg: Double? = null,
        @SerialName("gasoline_95_chg") val g95Chg: Double? = null,
        @SerialName("gasoline_98_chg") val g98Chg: Double? = null,
        @SerialName("diesel_0_chg") val d0Chg: Double? = null,
    )

    @Serializable
    private data class RuseoData(
        val success: Boolean = false,
        val count: Int = 0,
        val list: List<RuseoPriceItem> = emptyList(),
    )

    @Serializable
    private data class RuseoResponse(
        val code: Int = -1,
        val msg: String? = null,
        val data: RuseoData? = null,
    )

    @Serializable
    private data class XxapiPriceItem(
        @SerialName("regionName") val regionName: String? = null,
        val date: String? = null,
        val n92: Double? = null,
        val n95: Double? = null,
        val n98: Double? = null,
        val n0: Double? = null,
        @SerialName("n92Change") val n92Change: Double? = null,
        @SerialName("n95Change") val n95Change: Double? = null,
        @SerialName("n98Change") val n98Change: Double? = null,
        @SerialName("n0Change") val n0Change: Double? = null,
    )

    @Serializable
    private data class XxapiResponse(
        val code: Int = -1,
        val msg: String? = null,
        val data: List<XxapiPriceItem> = emptyList(),
    )

    /** Anchor window day: xxapi → ruseo (xxapi first, same-source backup),
     *  taking the latest window effective date (date) − 1 day; null when both fail.
     *  The result carries a source tag (xxapi/ruseo) for the settings page's "multi-source consistency" display. */
    suspend fun fetchAnchorWindowDate(): AnchorWindow? {
        val xxapiDate = runCatching {
            val body = client.get(XXAPI_URL) {
                header("User-Agent", LIVE_SOURCE_UA)
            }.bodyAsText()
            json.decodeFromString<XxapiResponse>(body).data
                .firstOrNull { !it.date.isNullOrBlank() }?.date
        }.getOrNull()
        // toAnchorWindow returns null when the date format cannot be parsed. It must not return directly here,
        // otherwise "got a date but cannot read the format" would be mistaken for "already have a result" and ruseo skipped, degrading a level for nothing.
        if (xxapiDate != null) {
            xxapiDate.toAnchorWindow("xxapi")?.let { return it }
        }
        val ruseoDate = runCatching {
            val body = client.get(RUSEO_URL) {
                header("User-Agent", LIVE_SOURCE_UA)
            }.bodyAsText()
            json.decodeFromString<RuseoResponse>(body).data?.list
                ?.firstOrNull { !it.date.isNullOrBlank() }?.date
        }.getOrNull()
        if (ruseoDate != null) {
            return ruseoDate.toAnchorWindow("ruseo")
        }
        return null
    }

    /** Anchor window day + hit source (used by feature 3's multi-source consistency display) */
    data class AnchorWindow(val date: String, val source: String)

    private fun String.toAnchorWindow(source: String): AnchorWindow? =
        runCatching { AnchorWindow(LocalDate.parse(this).minusDays(1).toString(), source) }.getOrNull()

    // ================= Crude-estimate data sources (fallback for the predicted magnitude; apizero forecast is paid/unavailable) =================

    @Serializable
    private data class EiaSeriesResponse(
        val response: EiaResponseBody? = null,
        val error: EiaError? = null,
    )

    @Serializable
    private data class EiaResponseBody(val total: Long = 0, val data: List<EiaPoint> = emptyList())

    @Serializable
    private data class EiaPoint(
        val period: String? = null,
        /**
         * Kept as a raw JSON element on purpose: the v2 endpoint returns this field **quoted** (`"value":"83.33"`), while older
         * payloads and the WPSR table carry a plain number. Declaring it `Double?` made kotlinx throw on the quoted form
         * (`Expected numeric literal`), the catch below swallowed it into an empty list, and the whole EIA branch degraded to the
         * Tencent single-day reference — with nothing on screen saying why. Reading it as a primitive accepts both shapes and
         * leaves this client's strict mode alone.
         */
        val value: JsonElement? = null,
        val series: String? = null,
        val unit: String? = null,
    )

    /** The API quotes its numbers in some payloads and not in others: accept both, reject anything non-numeric. */
    private fun JsonElement?.asEiaPrice(): Double? =
        (this as? JsonPrimitive)?.content?.toDoubleOrNull()

    /**
     * v2 payload → ascending (period, price) pairs, dropping short periods and non-positive / non-numeric values.
     *
     * Split out of [fetchEiaBrentDaily] so the decode is testable on its own: when the endpoint switched `value` from a bare
     * number to a quoted string, the whole series silently became empty and the card fell back to "single-day reference"
     * without a single failing test, because the only way in was a live HTTP call.
     */
    internal fun parseEiaSeriesBody(body: String): List<Pair<String, Double>> {
        val resp = json.decodeFromString<EiaSeriesResponse>(body)
        if (resp.error != null || resp.response == null) return emptyList()
        return resp.response.data
            .mapNotNull { p ->
                val period = p.period?.takeIf { it.length >= 10 } ?: return@mapNotNull null
                val value = p.value.asEiaPrice()?.takeIf { it.isFinite() && it > 0 }
                    ?: return@mapNotNull null
                period to value
            }
            .sortedBy { it.first }
    }

    @Serializable
    private data class EiaError(val code: String? = null, val message: String? = null)

    /**
     * EIA official Brent spot daily price (RBRTE, USD/bbl, trading-day data, full history).
     * Returns [KOiLEiaBrentSeries]: ascending by date (v2's `length` points + at most 6 WPSR incremental points merged by date,
     * overlaps resolved by the increment, so the count may exceed `length`), plus the source's release date.
     * No `takeLast(length)` truncation: that would cut exactly the oldest days, and the base window sits at the oldest end,
     * so cutting once leaves too few base samples and the whole estimate disappears. An invalid key / failed call returns an empty point set.
     *
     * Two same-source channels are unioned: the v2 API provides history (about 3 days behind the WPSR price table) and the WPSR table JSON adds the latest
     * 6 trading days (see [KOiLEiaSpotTableParser]). A failed increment degrades silently to pure v2 — nothing breaks,
     * only the data is a few days old and there is no release date to show.
     */
    // open: unit tests inject a fake EIA curve (verifying "after an EIA FX failure the Tencent path does not fetch FX again")
    open suspend fun fetchEiaBrentDaily(apiKey: String, length: Int = 30): KOiLEiaBrentSeries {
        if (apiKey.isBlank()) return KOiLEiaBrentSeries(emptyList())
        val url = "https://api.eia.gov/v2/petroleum/pri/spt/data/" +
            "?frequency=daily" +
            "&data%5B0%5D=value" +
            "&facets%5Bseries%5D%5B%5D=RBRTE" +
            "&sort%5B0%5D%5Bcolumn%5D=period&sort%5B0%5D%5Bdirection%5D=desc" +
            "&length=$length&api_key=$apiKey"
        val base = try {
            val response = client.get(url) { header("User-Agent", EIA_USER_AGENT) }
            val code = response.status.value
            val body = response.bodyAsText()
            if (code !in 200..299) {
                // The edge answers a disallowed client signature with 403 + HTML, never JSON.
                lastEiaStatus = EiaProbeStatus.REJECTED
                emptyList()
            } else {
                parseEiaSeriesBody(body).also { parsed ->
                    lastEiaStatus = if (parsed.isEmpty()) EiaProbeStatus.REJECTED else EiaProbeStatus.OK
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            lastEiaStatus = EiaProbeStatus.FAILED
            emptyList()
        }
        // If v2 returned no point at all the increment is not added: 6 points alone would not pass MIN_EIA_POINTS
        // and would disguise "the primary source failed" as "data obtained"
        if (base.isEmpty()) return KOiLEiaBrentSeries(emptyList())
        val table = try {
            KOiLEiaSpotTableParser.parseWithMeta(client.get(KOiLEiaSpotTableParser.URL).bodyAsText())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            KOiLEiaSpotTableParser.EiaSpotTable(emptyList())
        }
        // The release date is validated again against the **merged** final point set: the increment's self-check only guarantees "release ≥ increment's last day",
        // and if v2 is newer (increment to 11-06, v2 to 11-10, release_date 11-09) the merge would show
        // "through 11-10 · source published 11-09" — a release earlier than the data, exactly what this PR's third invariant blocks.
        // Only releaseDate is dropped, points keep the v2 data.
        val merged = KOiLEiaSpotTableParser.merge(base, table.points)
        return KOiLEiaBrentSeries(
            points = merged,
            releaseDate = KOiLEiaSpotTableParser.resolveReleaseDate(table.releaseDate, merged),
        )
    }

    /**
     * Tencent Finance Brent crude futures live quote (qt.gtimg.cn, public, key-free):
     * returns (last price, previous close) in USD/bbl; null on failure.
     * Measured response example: v_hf_OIL="110.45,-1.12,110.39,110.40,110.98,109.22,15:46:57,111.70,110.85,0,3,4,1998-10-26,<product name>"
     * Fields: index0 = last price, index7 = previous close (check: 110.45 / change −1.12% → previous close = 110.45/(1−0.0112) = 111.70 ✓)
     */
    open suspend fun fetchTencentBrent(): Pair<Double, Double>? {
        return try {
            val body = client.get("https://qt.gtimg.cn/q=hf_OIL") {
                header("Referer", "https://gu.qq.com/")
                header("User-Agent", "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36")
            }.bodyAsText()
            val m = Regex("""v_hf_OIL="([^"]*)"""").find(body) ?: return null
            val fields = m.groupValues[1].split(",")
            if (fields.size < 8) return null
            val current = fields[0].toDoubleOrNull() ?: return null
            val prevClose = fields[7].toDoubleOrNull() ?: return null
            if (current <= 0 || prevClose <= 0) null else current to prevClose
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

}
