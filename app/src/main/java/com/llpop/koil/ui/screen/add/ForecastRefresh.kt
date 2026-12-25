package com.llpop.koil.ui.screen.add

import com.llpop.koil.data.oil.CrudeOilEstimate
import com.llpop.koil.data.oil.CrudeOilEstimator
import com.llpop.koil.data.oil.SingleDayReason

/**
 * Which answer a refresh is worth printing, judged from what actually came back rather than from the data date alone.
 *
 * The card shows one of two quantities and they do not carry the same evidence. The EIA window estimate names the
 * trading day it ran through ([CrudeOilEstimate.dataDate]); the Tencent single-day reference is a live intraday delta
 * and has no date at all. Comparing dates therefore cannot describe the second one: null never equals anything, so every
 * degraded result fell through to "already up to date" — the card quietly swapped a window magnitude for a single-day
 * direction (usually printing a different number) and the notice insisted nothing had changed.
 *
 * The rules, in order:
 * - nothing came back → [ForecastRefreshOutcome.Failed];
 * - the single-day path answered: with EIA switched off it is the intended source, so the honest answer is
 *   [ForecastRefreshOutcome.LiveRefreshed] — a live value is never "nothing newer"; with EIA switched on the answer is a
 *   fallback, and the reason decides the wording: this round having no published trading day yet is
 *   [ForecastRefreshOutcome.WindowEmpty], anything else is [ForecastRefreshOutcome.Degraded];
 * - the EIA path answered: only the same source on the same data date is [ForecastRefreshOutcome.Unchanged], anything
 *   else moved forward and is [ForecastRefreshOutcome.Updated].
 *
 * Deliberately pure and free of Android types, so the whole table is unit-tested without a network, a database or a ViewModel.
 */
internal fun forecastRefreshOutcome(
    estimate: CrudeOilEstimate?,
    eiaEnabled: Boolean,
    previousSource: String?,
    previousDataDate: String?,
): ForecastRefreshOutcome = when {
    estimate == null -> ForecastRefreshOutcome.Failed
    // No data date at all means the single-day path answered: its value is live, so "the date did not move" says nothing
    estimate.dataDate == null -> when {
        !eiaEnabled -> ForecastRefreshOutcome.LiveRefreshed
        estimate.singleDayReason == SingleDayReason.WINDOW_EMPTY -> ForecastRefreshOutcome.WindowEmpty
        else -> ForecastRefreshOutcome.Degraded
    }
    // Same source, same trading day: the one case where "already up to date" is the truth
    estimate.dataDate == previousDataDate && estimate.sourceLabel == previousSource ->
        ForecastRefreshOutcome.Unchanged
    else -> ForecastRefreshOutcome.Updated
}

/**
 * Whether a refresh that produced no estimate should keep the magnitude already on screen.
 *
 * Blanking the card on a transient network hiccup destroys a number that was correct when it was taken, and the blank
 * state cannot be told apart from "this province has no data at all". Both the EIA and the Tencent path failing
 * ([CrudeOilEstimator.EstimateOutcome.Unavailable]) or the FX rate being unobtainable ([FxUnavailable]) are momentary,
 * so the value stays and the card says when it was taken.
 *
 * `Accumulating` deliberately does not keep it: that is not a failure but "nothing comparable exists yet", which
 * has its own state and its own wording, and an older round's magnitude must not be dressed up as this round's answer.
 * A [CrudeOilEstimator.EstimateOutcome.Success] needs no keeping — it replaces the value outright.
 */
internal fun keepsLastForecast(
    previousAmount: Double?,
    outcome: CrudeOilEstimator.EstimateOutcome,
): Boolean = previousAmount != null && (
    outcome is CrudeOilEstimator.EstimateOutcome.Unavailable ||
        outcome is CrudeOilEstimator.EstimateOutcome.FxUnavailable
    )
