package com.llpop.koil.ui.screen

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.llpop.koil.R
import com.llpop.koil.data.oil.PriceDbFailure
import com.llpop.koil.data.oil.PriceDbOutcome

internal fun List<Any>.intAt(index: Int): Int = (getOrNull(index) as? Int) ?: (getOrNull(index) as? Number)?.toInt() ?: 0

/**
 * Wording for a failed check.
 *
 * The stored reason is an ASCII code ([PriceDbFailure]); anything else (a legacy cached sentence from an older build,
 * an unmapped exception) collapses to the generic text, so no raw diagnostic string can reach the screen.
 */
@Composable
internal fun priceDbFailureReason(detail: String?): String = when (detail) {
    PriceDbFailure.NETWORK -> stringResource(R.string.koil_pdb_err_network)
    PriceDbFailure.PAYLOAD -> stringResource(R.string.koil_pdb_err_payload)
    PriceDbFailure.DATE -> stringResource(R.string.koil_pdb_err_date)
    PriceDbFailure.NO_ROW -> stringResource(R.string.koil_pdb_err_no_row)
    PriceDbFailure.EXCEPTION -> stringResource(R.string.koil_pdb_err_exception)
    else -> stringResource(R.string.koil_pdb_err_unknown)
}

/** Translates the ViewModel's result notification key into wording for the current language */
@Composable
internal fun formatNotice(key: String, args: List<Any>): String = when (key) {
    "pdb_update_failed" -> stringResource(R.string.koil_msg_pdb_update_failed, priceDbFailureReason(args.getOrElse(0) { "" } as? String))
    "pdb_busy" -> stringResource(R.string.koil_msg_pdb_busy)
    "pdb_update_ok" -> pluralStringResource(
        R.plurals.koil_msg_pdb_update_ok, args.intAt(0), args.getOrElse(0) { 0 },
    )
    "pdb_update_none" -> stringResource(R.string.koil_msg_pdb_update_none)
    // The home page's forecast refresh answers in the same grammar as the library's "check again" above
    "forecast_updated" -> stringResource(R.string.koil_msg_forecast_updated, args.getOrElse(0) { "" })
    "forecast_unchanged" -> stringResource(R.string.koil_msg_forecast_unchanged)
    "forecast_degraded" -> stringResource(R.string.koil_msg_forecast_degraded)
    "forecast_window_empty" -> stringResource(R.string.koil_msg_forecast_window_empty)
    "forecast_live_refreshed" -> stringResource(R.string.koil_msg_forecast_live_refreshed)
    "forecast_failed" -> stringResource(R.string.koil_msg_forecast_failed)
    "forecast_collecting" -> stringResource(R.string.koil_msg_forecast_collecting, args.getOrElse(0) { "" })
    "export_failed" -> stringResource(R.string.koil_msg_export_failed, args.getOrElse(0) { "" })
    "no_records" -> stringResource(R.string.koil_msg_no_records)
    "records_exported" -> pluralStringResource(
        R.plurals.koil_msg_records_exported, args.intAt(0), args.getOrElse(0) { 0 }, args.getOrElse(1) { "" },
    )
    "cannot_read" -> stringResource(R.string.koil_msg_cannot_read)
    "file_empty" -> stringResource(R.string.koil_msg_file_empty)
    "missing_columns" -> stringResource(R.string.koil_msg_missing_columns)
    // A garbled "missing column" is really an encoding problem, so do not send the user off to check column names
    "missing_columns_encoding" -> stringResource(R.string.koil_msg_missing_columns_encoding)
    "parse_failed" -> stringResource(R.string.koil_msg_parse_failed, args.getOrElse(0) { "" })
    "import_done" -> stringResource(R.string.koil_msg_import_done, args.getOrElse(0) { 0 }, args.getOrElse(1) { 0 })
    "import_failed" -> stringResource(R.string.koil_msg_import_failed, args.getOrElse(0) { "" })
    "backup_no_records" -> stringResource(R.string.koil_msg_backup_no_records)
    // Say all three numbers at once: records, skipped, oil price. Oil price 0 is still reported, otherwise "the file has no oil price"
    // looks exactly like "there is one but every row was rejected" in the UI, and a problem would go unnoticed.
    "restore_done" -> pluralStringResource(
        R.plurals.koil_msg_restore_done, args.intAt(0),
        args.getOrElse(0) { 0 }, args.getOrElse(1) { 0 }, args.getOrElse(2) { 0 },
    )
    "restore_failed" -> stringResource(R.string.koil_msg_restore_failed, args.getOrElse(0) { "" })
    "no_records_backup" -> stringResource(R.string.koil_msg_no_records_backup)
    "backup_done" -> pluralStringResource(
        R.plurals.koil_msg_backup_done, args.intAt(0),
        args.getOrElse(0) { 0 }, args.getOrElse(1) { 0 }, args.getOrElse(2) { "" },
    )
    "backup_failed" -> stringResource(R.string.koil_msg_backup_failed, args.getOrElse(0) { "" })
    else -> key
}



/**
 * Display level and wording of the "last check result" row.
 *
 * The value of this row is states the user should notice, such as "the price may not be the latest"; a normally ingested result is already expressed
 * by row 1 (the latest price change's effective date / price) and row 2 (countdown / check time), and saying it again is just noise.
 * Tiers: failures use the warning colour + ⚠, skips / doubts neutral grey + ⓘ, and normal results hide the row entirely.
 */
internal enum class OutcomeTier { HIDDEN, NOTICE, WARNING }

/** One when decides both what wording to show and at what level, so two 15-branch whens need not be kept separately. */
internal data class OutcomePresentation(val text: String?, val tier: OutcomeTier)

/**
 * Last check result → wording + display level, both produced by one when.
 *

 * `Busy` / `AutoUpdateOff` / `Throttled` are the early-return paths in the Syncer ("returns before writing the cache")
 * that never reach the "last check result", so null text + HIDDEN is given and no unreachable string is allocated.
 * Every other result produces wording even when the tier is HIDDEN: those strings are referenced only in this function,
 * so returning null in the HIDDEN branch would trip lint's UnusedResources and break the zero-warning baseline.
 * Branch semantics (especially the difference between "stranded" and "maintained on a non-window day") are decided by the Syncer; the UI only handles wording and visibility.
 */
@Composable
internal fun presentOutcome(outcome: PriceDbOutcome): OutcomePresentation = when (outcome) {
    // Early-return path: not persisted, not shown, referencing no wording resource
    PriceDbOutcome.Busy, PriceDbOutcome.AutoUpdateOff, is PriceDbOutcome.Throttled ->
        OutcomePresentation(null, OutcomeTier.HIDDEN)
    // Failure class: the source is down / the province is empty / the check threw — the price may be stale, so it must stand out
    PriceDbOutcome.NoProvince ->
        OutcomePresentation(stringResource(R.string.koil_pdb_outcome_no_province), OutcomeTier.WARNING)
    is PriceDbOutcome.FetchFailed ->
        OutcomePresentation(stringResource(R.string.koil_pdb_outcome_fetch_failed, priceDbFailureReason(outcome.detail)), OutcomeTier.WARNING)
    is PriceDbOutcome.Failed ->
        OutcomePresentation(stringResource(R.string.koil_pdb_outcome_failed, priceDbFailureReason(outcome.detail)), OutcomeTier.WARNING)
    // Skip / doubt class: the source lags, the stranding cannot be confirmed, the window day takes effect after 24h — a neutral hint
    is PriceDbOutcome.SourceLagging -> OutcomePresentation(
        if (outcome.repaired > 0) {
            pluralStringResource(R.plurals.koil_pdb_outcome_source_lagging_fixed, outcome.repaired, outcome.repaired)
        } else {
            stringResource(R.string.koil_pdb_outcome_source_lagging)
        },
        OutcomeTier.NOTICE,
    )
    is PriceDbOutcome.UnchangedUnconfirmed ->
        OutcomePresentation(stringResource(R.string.koil_pdb_outcome_unchanged_unconfirmed), OutcomeTier.NOTICE)
    is PriceDbOutcome.WindowDay ->
        OutcomePresentation(stringResource(R.string.koil_pdb_outcome_window_day, outcome.date), OutcomeTier.NOTICE)
    // Normal class: ingested / unchanged / stranded / maintained etc., covered by rows 1 and 2 and taking no row; wording is still produced to keep the resource referenced
    is PriceDbOutcome.Stranded ->
        OutcomePresentation(stringResource(R.string.koil_pdb_outcome_stranded, outcome.date), OutcomeTier.HIDDEN)
    is PriceDbOutcome.Unchanged ->
        OutcomePresentation(stringResource(R.string.koil_pdb_outcome_unchanged, outcome.date), OutcomeTier.HIDDEN)
    is PriceDbOutcome.RepairedOnly ->
        OutcomePresentation(stringResource(R.string.koil_pdb_outcome_repaired_only, outcome.repaired), OutcomeTier.HIDDEN)
    PriceDbOutcome.AlreadyAdjusted ->
        OutcomePresentation(stringResource(R.string.koil_pdb_outcome_already_adjusted), OutcomeTier.HIDDEN)
    is PriceDbOutcome.Updated -> OutcomePresentation(
        if (outcome.failedProvinces > 0) {
            stringResource(R.string.koil_pdb_outcome_updated_partial, outcome.records, outcome.failedProvinces)
        } else {
            stringResource(R.string.koil_pdb_outcome_updated, outcome.records)
        },
        OutcomeTier.HIDDEN,
    )
    PriceDbOutcome.NoNewRecords ->
        OutcomePresentation(stringResource(R.string.koil_pdb_outcome_no_new_records), OutcomeTier.HIDDEN)
}

