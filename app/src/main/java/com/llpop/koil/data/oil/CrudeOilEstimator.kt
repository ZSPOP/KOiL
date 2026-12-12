package com.llpop.koil.data.oil

import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.AppClock
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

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
)

/** Internal computation result: magnitude + data-through date + sample days in this window (internal only so unit tests can reach it; callers must not depend on it) */
internal data class CrudeOilCalcResult(
    val amountPerTon: Double,
    val dataDate: String,
    val sampleDays: Int,
)

/**
 * Local crude-oil price estimator — fallback for the predicted magnitude (apizero forecast is paid/unavailable and the app never depends on a paid API).
 *
 * [Mechanism] change rate = (average price of this pricing period − landed base price of the last adjustment) ÷ base price:
 * - base day = effective date of the latest [non-stranded adjustment] in the database (a stranded round does not reset the base; official rule);
 * - the base day snaps to the window grid first (effective date = window day + 1, and the anchor may be "effective date − 3 days", so subtracting 1 day is wrong);
 * - base average = average of trading days in the [previous window span] (previous window day, base window day] — not "take the previous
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
 * [Sources] primary EIA official (Brent spot RBRTE, free key built in as default); degrade to Tencent live (single-day direction, the UI marks it "single-day reference").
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
         * [This window] strictly only trading days in (previous window day, today], **never back-filling the previous window when short of 10 days**:
         * counting back 10 trading days of the whole series mixes the previous window's trend in and dilutes the magnitude toward zero (measured: one window
         * had only 2 days, mixing in 8 old days left a tenth of the magnitude, while the two in-window days alone gave −678.6 CNY/tonne).
         * As the window progresses the scope converges from N days to 10; the sample count is exposed via [CrudeOilEstimate.sampleDays]
         * and the UI labels "N trading days counted", never pretending it is a complete window.
         *
         * [Base] the base day snaps to the window grid first, then the average of the **previous window span** (previous window day, base window day];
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

            // Base day: the anchor prefers "effective date of the latest non-stranded adjustment" (falling back to the previous window), then snaps to the window grid
            val rawAnchor = baseDate ?: prevWindow
            val baseWindow = rawAnchor?.let { snapToWindow(it, adjustDates) }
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

                // No adjustment record in the database → hard "latest 10 vs previous 10" split (pure fallback, direction only)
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
                points.takeLast(WINDOW_DAYS).map { it.second }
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

        /** Other causes such as EIA/Tencent both unavailable, unrelated to FX */
        data object Unavailable : EstimateOutcome
    }

    suspend fun estimateDetailed(): EstimateOutcome {
        val today = AppClock.todayIn(CN_ZONE).toString()
        var fxFailed = false
        // Source switch — off = use Tencent directly (no EIA request); on = EIA primary → degrade to Tencent on failure
        val eiaOn = settings.eiaEnabled.first()
        if (eiaOn) {
            // Primary: EIA official Brent spot daily → base-anchored average comparison (full history, closest to the official definition)
            val key = settings.eiaApiKey.first()
            if (key.isNotBlank()) {
                val eia = runCatching { network.fetchEiaBrentDaily(key, length = 30) }.getOrNull()
                if (eia != null && eia.points.size >= MIN_EIA_POINTS) {
                    val adjustDates = settings.priceDbAdjustDates.first()
                        .split(",").map { it.trim() }.filter { it.isNotBlank() }
                    // Base day = effective date of the latest non-stranded adjustment in the database (10-15 stranded does not reset the base)
                    val baseDate = priceDao.getLatestNonStrandedEffectiveDate()
                    // The FX rate is taken for the month of "the last data day", not today: EIA data often stops in the previous month,
                    // and today's month would be a new month with no data yet, out of step with the in-window price
                    val latest = eia.points.lastOrNull { it.first <= today }?.first ?: today
                    val fx = fxRepository.rateForDetailed(latest)
                    if (fx != null) {
                        val calc = calcFromEiaSeries(eia.points, adjustDates, baseDate, today, fx.rate)
                        if (calc != null) {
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
                    } else {
                        fxFailed = true
                    }
                }
            }
        }
        // Degraded/direct: Tencent Brent futures live (single-day move, direction only — the UI labels it "single-day reference", never passing it off as a window magnitude)
        // The EIA path just went through a full-source fetch failure without caching anything (rateForDetailed returns null only when
        // there is no cache and fetchFirstAvailable failed entirely): retrying the same snapshot pool immediately would just wait another 15s
        // and almost certainly fail again — reuse that same failure, and it must happen **before** the Tencent request:
        // the 8s Tencent timeout would be discarded anyway, so requesting after fxFailed stretches the first-load budget from 15s to 23s+.
        if (fxFailed) return EstimateOutcome.FxUnavailable
        val tencent = runCatching { network.fetchTencentBrent() }.getOrNull()
        if (tencent != null) {
            // No FX, no fake value: multiplying by 0 would silently produce a magnitude of 0, worse than showing nothing
            val fx = fxRepository.rateForDetailed(today)
            if (fx == null) {
                fxFailed = true
            } else {
                val deltaP = tencent.first - tencent.second
                return EstimateOutcome.Success(
                    CrudeOilEstimate(deltaP * BARRELS_PER_TON * fx.rate, "腾讯"),
                    fxSnapshot = fx.snapshot,
                )
            }
        }
        // FX was really attempted and failed → report FxUnavailable (the auto-recoverable kind, with different empty-state copy);
        // anything else (Tencent also down / EIA series gap) → Unavailable. Neither yields a number, but the UI wording must differ.
        return if (fxFailed) EstimateOutcome.FxUnavailable else EstimateOutcome.Unavailable
    }
}
