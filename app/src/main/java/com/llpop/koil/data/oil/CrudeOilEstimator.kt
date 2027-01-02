package com.llpop.koil.data.oil

import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.AppClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import com.llpop.koil.data.oil.SourceCodes
import android.util.Log

/** Crude-oil estimate result: signed CNY/tonne (positive up, negative down) + source note + data-through date (EIA is T+1, so the window day itself lacks the last leg) */
data class CrudeOilEstimate(
    val amountPerTon: Double,
    val sourceLabel: String,
    val dataDate: String? = null,   // "yyyy-MM-dd"; EIA path = the last trading day used, Tencent path = null (live)
    val sampleDays: Int? = null,    // EIA path = trading days counted in this window (official definition: 10); Tencent path = null
    // "yyyy-MM-dd"; EIA path = the date the source published this batch (the WPSR incremental release_date),
    // null when the increment is unavailable. About 3 days later than dataDate; the UI uses it to explain "why the data is old" instead of letting users think it is stuck.
    // Named apart from dataDate deliberately: dataDate is "data through which day", sourceReleaseDate is "when the source published it".
    val sourceReleaseDate: String? = null,
    // Set only on the single-day path: why the window magnitude could not be produced. Distinguishes "EIA did not answer"
    // from "EIA answered but this round has no published trading day yet", which are different facts for the user and
    // therefore need different wording. Null when the single-day source is the one the user asked for.
    val singleDayReason: SingleDayReason? = null,
)

/**
 * Why the estimate came from the live single-day source instead of this window's average.
 *
 * Both cases produce the same quantity (a live intraday delta, not a window magnitude), so they share one code path and
 * one label; they differ only in what the card says about the EIA engine, and saying "no response" when EIA answered
 * perfectly well would be wrong.
 */
enum class SingleDayReason {
    /** EIA was asked and delivered nothing usable: key rejected, timeout, or an unusable series. */
    EIA_UNREACHABLE,

    /** EIA answered, but the round that just started has no published trading day yet (EIA publishes T+1). */
    WINDOW_EMPTY,
}

/** Internal computation result: magnitude + data-through date + sample days in this window (internal only so unit tests can reach it; callers must not depend on it) */
internal data class CrudeOilCalcResult(
    val amountPerTon: Double,
    val dataDate: String,
    val sampleDays: Int,
)

/**
 * Local crude-oil price estimator — fallback for the predicted magnitude (apizero forecast is paid/unavailable and the app never depends on a paid API).
 *
 * **Mechanism** change rate = (average price of this pricing period − landed base price of the last adjustment) ÷ base price:
 * - base day = effective date of the latest **non-stranded adjustment** in the database (a stranded round does not reset the base; official rule);
 * - the base day snaps to the window grid first (effective date = window day + 1, and the anchor may be "effective date − 3 days", so subtracting 1 day is wrong);
 * - base average = average of trading days in the **previous window span** (previous window day, base window day] — not "take the previous
 *   10 trading days": a period crossing National Day / Spring Festival has 11–15 trading days, and a fixed lookback drops the head of the period and shifts the base toward the tail;
 * - this window's average = average of trading days in (previous window day, today], **in-window only, no back-fill when fewer than 10 days**;
 * - magnitude = (this window's average − base average) × 7.33 (barrels/tonne) × FX rate (CNY/USD) × k.
 * The old implementation used "change rate × 56.5 CNY/tonne": 56.5 was a snapshot of the day (Brent 108 USD, FX 7.14)
 * (`56.5 = 0.01 × 7.33 × 7.14 × 108`), freezing FX and price together, so any drift distorted it — measured implicit coefficients ranged
 * 23.4–69.5, differing from the explicit unit conversion by 74.9 on average and up to 362.4 CNY/tonne. Now it is an explicit conversion.
 * The coefficient k, back-tested over 23 announcements (least squares), is 0.978 ≈ 1, so it stays 1 without a fitted parameter: any dynamic/rolling/segmented
 * fit makes MAE worse (194.2 → 153.0 came from k=1; multiplying by the median k=1.17 would go back to 176.2).
 * Missing base (no non-stranded adjustment in the database) → falls back to "this window vs previous window", direction only.
 *
 * **Sources** primary EIA official (Brent spot RBRTE, free key built in as default); degrade to Tencent live (single-day direction, the UI marks it "single-day reference").
 * A round that has started but holds no published EIA day yet (T+1) takes that same live source: an earlier round's magnitude
 * is never printed as this round's, because on screen nothing distinguishes the two.
 * Any source failure → null (the UI shows "pending check", never a fake value).
 */
class CrudeOilEstimator(
    private val network: OilPriceNetwork,
    private val settings: AppSettings,
    private val priceDao: KOiLPriceDao,
    private val fxRepository: KOiLUsdCnyRateRepository,
) {

    companion object {
        /**
         * Crude volume-to-weight conversion: 1 tonne ≈ 7.33 barrels.
         *
         * It used to live on `UsdCnyMonthly`; after FX became a runtime fetch and the static monthly table was deleted it moved here —
         * it has nothing to do with FX and never belonged to a "USD/CNY monthly table" object.
         */
        const val BARRELS_PER_TON = 7.33

        /** EIA needs at least 20 daily points to compare two 10-day averages */
        private const val MIN_EIA_POINTS = 20
        /** Official definition: one pricing period = 10 workdays (the UI labels "N trading days counted" from it, so it is public) */
        const val WINDOW_DAYS = 10
        /** Snap tolerance for the base anchor (days): effective date = window day + 1 and the abapi anchor is "effective date − 3 days", so 3 days of margin */
        private const val WINDOW_SNAP_DAYS = 3L
        /** Minimum trading days in the base period: a full period runs about 9–15 trading days; fewer than 5 means a gap in the series, better to show nothing */
        private const val MIN_BASE_DAYS = 5

        /**
         * Minimum trading days inside this window for the window itself to be judged.
         *
         * Only an empty window is treated as "not this window": the product owner rejected the earlier 5-day floor, because a
         * window that has begun is already a real average of the days inside it, and pushing a whole pricing period into
         * "accumulating" hid the card for most of every cycle. An empty window carries no magnitude of its own — and an
         * earlier round's number is never substituted for it, because that reads as this round's answer to anyone looking
         * at the card. The caller falls through to the live single-day source instead, which at least belongs to today.
         */
        private const val MIN_WINDOW_DAYS = 1

        /**
         * How long a fetched EIA series serves further recomputes without another request.
         *
         * EIA publishes once a day (T+1), while the app recomputes on several low-frequency triggers — an FX snapshot landing,
         * the 8-hour cycle, a price-DB update. Without a cache every one of those re-requested a series that cannot have changed,
         * and each request is a fresh chance for the free key to fail, which is exactly how a mechanism value drops to the
         * single-day source and comes back a few hours later.
         */
        private const val EIA_SERIES_TTL_MS = 60L * 60 * 1000

        /**
         * Upper bound for reusing the last good series when a re-fetch fails.
         *
         * The TTL answers "the series cannot have changed"; this answers "the request failed again". When it did, keeping the
         * mechanism value is more honest than swapping the whole card to a daily tick and swapping back later: the card already
         * prints when the data ends, so the delay is stated rather than hidden. Past this bound the series is too old to stand behind.
         */
        private const val EIA_SERIES_REUSE_ON_FAILURE_MS = 24L * 60 * 60 * 1000

        /**
         * Snaps the effective date to the nearest window day on the grid.
         *
         * The effective date is window day + 1, so using it directly as the base anchor shifts the whole base period one day earlier (measured: 24 of 30 windows
         * had their effective date itself as an EIA trading day). Subtracting 1 day is no better: the abapi anchor is "effective date − 3 days",
         * and those records remain off. So "the nearest window day within ±3 days" is used; when the grid does not cover that date the original value goes to the caller's fallback.
         */
        private fun snapToWindow(raw: String, adjustDates: List<String>): String? {
            val rawDate = runCatching { LocalDate.parse(raw) }.getOrNull() ?: return null
            val within = adjustDates
                .mapNotNull { d -> runCatching { LocalDate.parse(d) }.getOrNull()?.let { d to it } }
                .filter { (_, d) -> abs(ChronoUnit.DAYS.between(d, rawDate)) <= WINDOW_SNAP_DAYS }
            return within.minByOrNull { (_, d) -> abs(ChronoUnit.DAYS.between(d, rawDate)) }?.first ?: raw
        }

        /**
         * EIA Brent spot daily series (ascending) → estimated magnitude (CNY/tonne).
         *
         * **This window** strictly only trading days in (previous window day, today], **never back-filling the previous window when short of 10 days**:
         * counting back 10 trading days of the whole series mixes the previous window's trend in and dilutes the magnitude toward zero (measured: one window
         * had only 2 days, mixing in 8 old days left a tenth of the magnitude, while the two in-window days alone gave −678.6 CNY/tonne).
         * As the window progresses the scope converges from N days to 10; the sample count is exposed via [CrudeOilEstimate.sampleDays]
         * and the UI labels "N trading days counted", never pretending it is a complete window.
         *
         * [today] is the cut-off being judged, and it is always the calendar date: a window with no published day is never
         * judged on an older round's span. The base anchor is clamped to the same cut-off — see `rawAnchor` below.
         *
         * **Base** the base day snaps to the window grid first, then the average of the **previous window span** (previous window day, base window day];
         * not "count back 10 trading days": a period across holidays has 11–15 trading days, and a fixed lookback drops the head of the period and
         * shifts the base toward the tail (measured worst base deviation 90.3 CNY/tonne across holiday windows). When the grid has no earlier window it falls back
         * to "count back 10 trading days"; when the window calendar is not ready it falls back to a hard "latest 10 vs previous 10" split.
         *
         * @param today The date to use (system date by default) so unit tests can pin the time axis
         * @param fxRate FX rate (CNY/USD), **required, no default**: the rate became a runtime ECB fetch (see
         *   [KOiLUsdCnyRateRepository]) and production code no longer embeds a monthly table. A default would leave
         *   "the table is deleted but an implicit reference remains", so acceptance would no longer be a purely explicit rate. Tests pass a fixed value explicitly.
         */
        internal fun calcFromEiaSeries(
            points: List<Pair<String, Double>>,
            adjustDates: List<String>,
            baseDate: String?,
            today: String = AppClock.todayIn(CN_ZONE).toString(),
            fxRate: Double,
        ): CrudeOilCalcResult? {
            if (points.size < MIN_EIA_POINTS) return null
            val prevWindow = adjustDates.filter { it < today }.lastOrNull()
            // A ready calendar without any past window on the grid cannot bound the in-window span (a year rollover whose
            // previous-year tail is unavailable). There is no real previous round to compare against; returning null lets the
            // caller fall through to the live single-day reference instead of silently printing an overlapping 10-vs-10 difference.
            if (prevWindow == null && adjustDates.isNotEmpty()) return null

            // Base day: the anchor prefers "effective date of the latest non-stranded adjustment" (falling back to the previous window), then snaps to the window grid.
            // An anchor later than [today] belongs to a round that has not happened yet at this cut-off; keeping it would make
            // baseWindow the *current* round and push basePrev one whole round back, so the base span would be misaligned with the window being judged.
            val rawAnchor = baseDate?.takeIf { it <= today } ?: prevWindow
            val baseWindow = rawAnchor?.let { snapToWindow(it, adjustDates) }
            // An anchor that cannot be snapped onto the grid (a stale anchor from a previous year's calendar) has no reliable
            // base span; return null instead of aligning the base span off the grid.
            if (adjustDates.isNotEmpty() && rawAnchor != null && (baseWindow == null || baseWindow !in adjustDates)) return null
            val basePrev = baseWindow?.let { w -> adjustDates.getOrNull(adjustDates.indexOf(w) - 1) }

            val base: List<Double> = when {
                // Main path: base period = previous window span, taking trading days by span (trading days inside Chinese holidays still count)
                baseWindow != null && basePrev != null ->
                    points.filter { it.first > basePrev && it.first <= baseWindow }.map { it.second }

                // The base period is the earliest on the grid with no "previous window day" → fall back to counting back 10 trading days
                baseWindow != null -> {
                    val baseIndex = points.indexOfLast { it.first <= baseWindow }
                    if (baseIndex < 0) return null
                    points.subList(maxOf(0, baseIndex - (WINDOW_DAYS - 1)), baseIndex + 1).map { it.second }
                }

                // No adjustment record in the database.
                // A ready calendar always resolves a base window here (the no-past-window and off-grid cases returned null above),
                // so this branch is reached only when there is no calendar at all: the last-resort pure fallback
                // (latest 10 vs previous 10, direction only).
                else -> points.drop((points.size - WINDOW_DAYS * 2).coerceAtLeast(0))
                    .take(WINDOW_DAYS).map { it.second }
            }
            // Too few base samples means the EIA series has a gap in the base period and is not comparable to a full window; better to show nothing
            if (base.size < MIN_BASE_DAYS) return null

            // This window: from the previous window day (effective at 24:00 that day) through today, in-window trading days only
            val recent: List<Double> = if (prevWindow != null) {
                points.filter { it.first > prevWindow && it.first <= today }.map { it.second }
            } else {
                // No window calendar → use the latest 10 trading days (no "in-window" notion then, only a whole-segment comparison)
                points.filter { it.first <= today }.takeLast(WINDOW_DAYS).map { it.second }
            }
            if (recent.isEmpty()) return null
            if (prevWindow == null && recent.size < WINDOW_DAYS) return null

            val baseAvg = base.average()
            if (baseAvg <= 0) return null
            val latest = points.lastOrNull { it.first <= today }?.first ?: return null
            // CNY/tonne = crude spread (USD/bbl) × barrels-per-tonne × FX rate (CNY/USD), k=1
            // No more "change rate × 56.5": that coefficient froze price and FX in one snapshot, so any shift in the price centre distorted it systematically
            val deltaP = recent.average() - baseAvg
            return CrudeOilCalcResult(deltaP * BARRELS_PER_TON * fxRate, latest, recent.size)
        }

        /**
         * Trading days already published inside this window (previous window day, today]; null when the calendar has no earlier window day.
         *
         * Exposed apart from [calcFromEiaSeries] because the estimator has to answer "does this window hold any data yet" **before**
         * it spends a request on the FX rate: an empty window has no magnitude, and resolving that before the FX call keeps a
         * round with nothing to compare from being converted and printed as if it had an answer.
         */
        internal fun windowTradingDays(
            points: List<Pair<String, Double>>,
            adjustDates: List<String>,
            today: String,
        ): Int? {
            val prevWindow = adjustDates.filter { it < today }.lastOrNull() ?: return null
            return points.count { it.first > prevWindow && it.first <= today }
        }
    }

    /** Last successful EIA series: one estimator per process and the payload is a few dozen pairs, so memory is the right place */
    private data class CachedSeries(
        val points: List<Pair<String, Double>>,
        val releaseDate: String?,
        val fetchedAt: Long,
    )

    @Volatile
    private var cachedSeries: CachedSeries? = null

    /**
     * Drops the cached series so the next estimate really goes to the network.
     *
     * The one-hour TTL exists to stop repeated *automatic* recomputes (an FX snapshot landing, the 8-hour cycle) from
     * re-requesting a series that cannot have changed. A manual pull to refresh is the opposite case: the user asked
     * for fresh data now, so the cache must not answer it.
     */
    fun invalidateEiaCache() {
        cachedSeries = null
    }

    /**
     * Persists what the last EIA call did, for the settings row only.
     *
     * Deliberately passive: it rides on the normal forecast refresh instead of probing on its own, because an extra
     * periodic request is exactly what tripped the edge protection in the first place. Storage failures are swallowed —
     * a status readout must never be the reason a forecast fails.
     */
    private suspend fun recordEiaProbe(status: EiaProbeStatus, dataDate: String?, sampleDays: Int?) {
        try {
            val probe = EiaProbe(
                status, AppClock.millis(), dataDate, sampleDays,
                incHttp = network.lastEiaIncHttp,
                incPoints = network.lastEiaIncPoints,
                incReleaseRaw = network.lastEiaIncReleaseRaw,
                incReleaseValidated = network.lastEiaIncReleaseValidated,
            )
            settings.setEiaProbe(probe.encode())
            if (status == EiaProbeStatus.OK) settings.setEiaLastSuccess(probe.encode())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The record is a readout, not part of the estimate, so the estimate still stands -- but swallowing the write
            // failure silently made "the probe never updates" impossible to diagnose (audit B1)
            Log.w("KOiL", "EIA probe record not persisted: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /**
     * Series to compute from: the cache while it is fresh, otherwise one request, and on a failed request the last good series within a bound.
     * Null only when there is neither a fresh request nor a usable cached series — the caller then degrades exactly as before.
     */
    private suspend fun eiaSeries(apiKey: String): KOiLEiaBrentSeries? {
        val now = AppClock.millis()
        val cached = cachedSeries
        if (cached != null && now - cached.fetchedAt < EIA_SERIES_TTL_MS) {
            return KOiLEiaBrentSeries(cached.points, cached.releaseDate)
        }
        // Cancellation must keep propagating: runCatching would swallow the source-switch job's own cancellation and the
        // "cancelled" refresh would continue into FX/state writes, racing the newer switch for the same card.
        val fetched = try {
            network.fetchEiaBrentDaily(apiKey, length = 30)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
        }
        if (fetched != null && fetched.points.size >= MIN_EIA_POINTS) {
            cachedSeries = CachedSeries(fetched.points, fetched.releaseDate, now)
            return fetched
        }
        return if (cached != null && now - cached.fetchedAt < EIA_SERIES_REUSE_ON_FAILURE_MS) {
            KOiLEiaBrentSeries(cached.points, cached.releaseDate)
        } else {
            null
        }
    }

    /**
     * A failure to obtain it must be reported by cause: without a reason the UI can only say "pending check",
     * and "FX not obtained (a snapshot will produce the number automatically)" and "EIA/Tencent both unavailable" collapse into one,
     * leaving users unable to tell a stall from genuinely missing data.
     */
    sealed interface EstimateOutcome {
        data class Success(
            val estimate: CrudeOilEstimate,
            /** The FX snapshot this estimate actually used: the UI judges staleness from it and never re-reads later (a re-read would race the background refresh) */
            val fxSnapshot: KOiLUsdCnyRateSnapshot,
        ) : EstimateOutcome

        /** FX unavailable: no cache and every FX source failed. Once a snapshot arrives, [KOiLUsdCnyRateRepository.snapshot] triggers a recompute */
        data object FxUnavailable : EstimateOutcome

        /**
         * Nothing at all can be compared: the series holds no published trading day at or before today, so there is not even
         * a base to average against.
         *
         * An empty *current* window is a different case and does not land here: it is answered by the live single-day source
         * (see [SingleDayReason.WINDOW_EMPTY]), because an earlier round's magnitude would read as this round's estimate.
         * This stays as the honest answer for a library with no usable history, and never silently degrades to a daily tick,
         * which is a different quantity.
         */
        data class Accumulating(val tradingDays: Int) : EstimateOutcome

        /** Other causes such as EIA/Tencent both unavailable, unrelated to FX */
        data object Unavailable : EstimateOutcome
    }

    suspend fun estimateDetailed(): EstimateOutcome {
        val today = AppClock.todayIn(CN_ZONE).toString()
        var fxFailed = false
        // Source switch — off = use Tencent directly (no EIA request); on = EIA primary → degrade to Tencent on failure
        val eiaOn = settings.eiaEnabled.first()
        // Why the single-day source would be answering, when it is not the source the user asked for. Null when EIA is off:
        // then the live delta is exactly what was requested and needs no explanation.
        var singleDayReason: SingleDayReason? = if (eiaOn) SingleDayReason.EIA_UNREACHABLE else null
        if (eiaOn) {
            // Primary: EIA official Brent spot daily → base-anchored average comparison (full history, closest to the official definition)
            val key = settings.eiaApiKey.first()
            if (key.isNotBlank()) {
                // Cache first: a recompute triggered by an FX snapshot or the 8-hour cycle re-multiplies the same series instead of re-requesting it
                val eia = eiaSeries(key)
                if (eia != null && eia.points.size >= MIN_EIA_POINTS) {
                    val adjustDates = settings.priceDbAdjustDates.first()
                        .split(",").map { it.trim() }.filter { it.isNotBlank() }
                    // Base day = effective date of the latest non-stranded adjustment in the database (10-15 stranded does not reset the base)
                    val baseDate = priceDao.getLatestNonStrandedEffectiveDate()
                    // A started window is a real average of the days inside it (the product owner dropped the 5-day floor), and the
                    // count is printed next to the value. An *empty* window has no average of its own, and an earlier round's
                    // magnitude must not be printed in its place: on screen that reads as this round's estimate no matter what
                    // the caption says. It falls through to the live single-day source instead, and says why.
                    val windowDays = windowTradingDays(eia.points, adjustDates, today)
                    if (windowDays != null && windowDays < MIN_WINDOW_DAYS) {
                        // EIA answered and the series is usable — only this round is younger than one published day (T+1).
                        // The probe says so: the engine is healthy, it simply has nothing for the window yet.
                        recordEiaProbe(EiaProbeStatus.OK, eia.points.lastOrNull { it.first <= today }?.first, null)
                        singleDayReason = SingleDayReason.WINDOW_EMPTY
                    } else {
                        // The FX month follows the data actually used, which is this window's last published day
                        val latest = eia.points.lastOrNull { it.first <= today }?.first ?: today
                        val fx = fxRepository.rateForDetailed(latest)
                        if (fx != null) {
                            val calc = calcFromEiaSeries(eia.points, adjustDates, baseDate, today, fx.rate)
                            if (calc != null) {
                                recordEiaProbe(EiaProbeStatus.OK, calc.dataDate, calc.sampleDays)
                                return EstimateOutcome.Success(
                                    CrudeOilEstimate(
                                        amountPerTon = calc.amountPerTon,
                                        sourceLabel = "EIA",
                                        dataDate = calc.dataDate,
                                        sampleDays = calc.sampleDays,
                                        sourceReleaseDate = eia.releaseDate,
                                    ),
                                    fxSnapshot = fx.snapshot,
                                )
                            }
                            // The series arrived and parsed but the window could not be computed: EIA itself is reachable,
                            // so the connectivity record must not blame it for a downstream failure.
                            recordEiaProbe(EiaProbeStatus.OK, latest, null)
                        } else {
                            fxFailed = true
                            // Same reasoning: the fetch succeeded, it is the exchange rate that is missing.
                            recordEiaProbe(EiaProbeStatus.OK, latest, null)
                        }
                    }
                } else {
                    // Nothing usable came back — the probe records whether that was a refusal or a dead network,
                    // which is the difference between "the key / signature is rejected" and "try again later".
                    recordEiaProbe(
                        if (network.lastEiaStatus == EiaProbeStatus.OK) EiaProbeStatus.REJECTED else network.lastEiaStatus,
                        null,
                        null,
                    )
                }
            }
        }
        // Degraded/direct: Tencent Brent futures live (single-day move, direction only — the UI labels it "single-day reference", never passing it off as a window magnitude)
        // The EIA path just went through a full-source fetch failure without caching anything (rateForDetailed returns null only when
        // there is no cache and fetchFirstAvailable failed entirely): retrying the same snapshot pool immediately would just wait another 15s
        // and almost certainly fail again — reuse that same failure, and it must happen **before** the Tencent request:
        // the 8s Tencent timeout would be discarded anyway, so requesting after fxFailed stretches the first-load budget from 15s to 23s+.
        if (fxFailed) return EstimateOutcome.FxUnavailable
        val tencent = try {
            network.fetchTencentBrent()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
        }
        if (tencent != null) {
            // No FX, no fake value: multiplying by 0 would silently produce a magnitude of 0, worse than showing nothing
            val fx = fxRepository.rateForDetailed(today)
            if (fx == null) {
                fxFailed = true
            } else {
                val deltaP = tencent.first - tencent.second
                return EstimateOutcome.Success(
                    CrudeOilEstimate(
                        amountPerTon = deltaP * BARRELS_PER_TON * fx.rate,
                        sourceLabel = SourceCodes.TENCENT,
                        singleDayReason = singleDayReason,
                    ),
                    fxSnapshot = fx.snapshot,
                )
            }
        }
        // FX was really attempted and failed → report FxUnavailable (the auto-recoverable kind, with different empty-state copy);
        // anything else (Tencent also down / EIA series gap) → Unavailable. Neither yields a number, but the UI wording must differ.
        return if (fxFailed) EstimateOutcome.FxUnavailable else EstimateOutcome.Unavailable
    }
}
