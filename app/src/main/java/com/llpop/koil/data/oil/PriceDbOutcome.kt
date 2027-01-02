package com.llpop.koil.data.oil

/**
 * Structured form of the "last check verdict".
 *
 * The old implementation wrote a Chinese sentence (hard-coded in 25 places) into DataStore as `lastUpdateMessage`, and the settings page
 * referenced that field nowhere — users only saw "last checked 21:44", never whether that run succeeded, was stranded or failed (the failure reason
 * lived in logs only). Showing it requires three languages, so it became "machine code + parameters": all copy lives in `strings.xml`
 * and persistence stores only the result of [encode].
 *
 * Encoding: `code` and each parameter are joined by U+001F (unit separator), see [encode] / [decodePriceDbOutcome];
 * JSON is not used because there is one discriminant plus at most two short parameters, and a serialization framework would need polymorphic registration first.
 *
 * Persistence scope: `Busy` / `AutoUpdateOff` / `Throttled` only appear on early-exit paths in `OilPriceDbSyncer`
 * (returned before the cache is written), are never stored by [encode] and never shown on the settings page. Only `Busy` has a UI outlet
 * (a hint when a manual "update now" is blocked by the mutex); the other two have no consumer — `OilPriceSyncWorker` only reads
 * `result.success`. They exist so the type can describe every real path, not to be read.
 */
sealed interface PriceDbOutcome {

    // The three below are the "did nothing this run" early exits: the Syncer returns before writing the cache, so they are neither persisted
    // nor shown as the "last check verdict" (the UI translation returns null). No outcome consumer exists in the repo;
    // they are kept so the type can describe every real path, which is clearer than a bare boolean — do not go looking for a caller that is not there.

    /** The previous run has not finished (blocked by the concurrency mutex); "update now" uses it for a hint */
    data object Busy : PriceDbOutcome

    /** The auto-update switch is off, this run is skipped */
    data object AutoUpdateOff : PriceDbOutcome

    /** Less than [hours] hours since the last successful check */
    data class Throttled(val hours: Int) : PriceDbOutcome

    data object NoProvince : PriceDbOutcome

    /** Both live sources failed; [detail] is the raw upstream error, not localizable, shown verbatim */
    data class FetchFailed(val detail: String) : PriceDbOutcome

    /** The source's date lags to [date], so this check is skipped; [repaired] is how many records were corrected from the live source */
    data class SourceLagging(val date: String, val repaired: Int) : PriceDbOutcome

    /** [date] is an adjustment window day, the price only takes effect after 24:00 */
    data class WindowDay(val date: String) : PriceDbOutcome

    /** The price did not change but no live source backs it, so stranded cannot be concluded ([date] is the check date) */
    data class UnchangedUnconfirmed(val date: String) : PriceDbOutcome

    /** A live source confirms no change this round = genuinely stranded; [inserted] is how many kept-price rows were written for the day */
    data class Stranded(val date: String, val inserted: Int) : PriceDbOutcome

    /** Normal holding on a non-window day ([date] is the check date) */
    data class Unchanged(val date: String) : PriceDbOutcome

    /** Today already has an adjustment record, only the cross-day correction of [repaired] rows was done */
    data class RepairedOnly(val repaired: Int) : PriceDbOutcome

    data object AlreadyAdjusted : PriceDbOutcome

    /**
     * [added] rows newly inserted this run, [fixed] existing stranded rows rebuilt as real adjustments and [holding] new stranded holding rows.
     * [failedProvinces] > 0 means some provinces failed verification.
     * [legacy] marks an old two-number encoding where the split cannot be recovered; the UI keeps the old wording for it.
     */
    data class Updated(
        val added: Int,
        val fixed: Int,
        val holding: Int,
        val failedProvinces: Int,
        val legacy: Boolean = false,
    ) : PriceDbOutcome {
        val records: Int get() = added + fixed + holding
    }

    data object NoNewRecords : PriceDbOutcome

    /** The check threw; [detail] is the exception message, shown verbatim */
    data class Failed(val detail: String) : PriceDbOutcome

    /**
     * Failure code for the "update failed" notice.
     *
     * The notice localizes its argument, so it must be one of [PriceDbFailure]'s constants — passing the raw upstream text
     * would drop a server's own wording (possibly English) into the three-language UI. Outcomes that are not a failure
     * return null, and the caller decides what to show instead.
     */
    fun failureCode(): String? = when (this) {
        is FetchFailed -> PriceDbFailure.NETWORK
        is Failed -> PriceDbFailure.EXCEPTION
        else -> null
    }

    fun encode(): String = when (this) {
        Busy -> CODE_BUSY
        AutoUpdateOff -> CODE_AUTO_OFF
        is Throttled -> listOf(CODE_THROTTLED, hours.toString()).joinToString(SEP)
        NoProvince -> CODE_NO_PROVINCE
        is FetchFailed -> listOf(CODE_FETCH_FAILED, detail.clean()).joinToString(SEP)
        is SourceLagging -> listOf(CODE_SOURCE_LAGGING, date.clean(), repaired.toString()).joinToString(SEP)
        is WindowDay -> listOf(CODE_WINDOW_DAY, date.clean()).joinToString(SEP)
        is UnchangedUnconfirmed -> listOf(CODE_UNCHANGED_UNCONFIRMED, date.clean()).joinToString(SEP)
        is Stranded -> listOf(CODE_STRANDED, date.clean(), inserted.toString()).joinToString(SEP)
        is Unchanged -> listOf(CODE_UNCHANGED, date.clean()).joinToString(SEP)
        is RepairedOnly -> listOf(CODE_REPAIRED_ONLY, repaired.toString()).joinToString(SEP)
        AlreadyAdjusted -> CODE_ALREADY_ADJUSTED
        is Updated -> if (legacy) {
            listOf(CODE_UPDATED, records.toString(), failedProvinces.toString()).joinToString(SEP)
        } else {
            listOf(
                CODE_UPDATED,
                added.toString(),
                fixed.toString(),
                holding.toString(),
                failedProvinces.toString(),
            ).joinToString(SEP)
        }
        NoNewRecords -> CODE_NO_NEW_RECORDS
        is Failed -> listOf(CODE_FAILED, detail.clean()).joinToString(SEP)
    }

    companion object {
        /** Parameter separator: U+001F never occurs in a date, a number or a network-error string */
        private const val SEP = "\u001F"

        private const val CODE_BUSY = "busy"
        private const val CODE_AUTO_OFF = "auto_off"
        private const val CODE_THROTTLED = "throttled"
        private const val CODE_NO_PROVINCE = "no_province"
        private const val CODE_FETCH_FAILED = "fetch_failed"
        private const val CODE_SOURCE_LAGGING = "source_lagging"
        private const val CODE_WINDOW_DAY = "window_day"
        private const val CODE_UNCHANGED_UNCONFIRMED = "unchanged_unconfirmed"
        private const val CODE_STRANDED = "stranded"
        private const val CODE_UNCHANGED = "unchanged"
        private const val CODE_REPAIRED_ONLY = "repaired_only"
        private const val CODE_ALREADY_ADJUSTED = "already_adjusted"
        private const val CODE_UPDATED = "updated"
        private const val CODE_NO_NEW_RECORDS = "no_new_records"
        private const val CODE_FAILED = "failed"

        /** A parameter must never contain the separator, otherwise decoding splits one verdict into two */
        private fun String.clean(): String = replace(SEP, " ").take(200)
    }
}

/**
 * Pairs with [PriceDbOutcome.encode]. Returns null when unreadable — it must be lenient:
 * DataStore may still hold a sentence written by an old build (e.g. "checked through 1998-11-16, no price change (stranded)")
 * or may have been cleared; a parse failure only means "no verdict shown" and must never throw.
 */
fun decodePriceDbOutcome(raw: String): PriceDbOutcome? {
    if (raw.isBlank()) return null
    val parts = raw.split('\u001F')
    val code = parts[0]
    fun str(i: Int): String = parts.getOrNull(i).orEmpty()
    fun int(i: Int): Int = parts.getOrNull(i)?.toIntOrNull() ?: 0
    return when (code) {
        "busy" -> PriceDbOutcome.Busy
        "auto_off" -> PriceDbOutcome.AutoUpdateOff
        "throttled" -> PriceDbOutcome.Throttled(int(1))
        "no_province" -> PriceDbOutcome.NoProvince
        "fetch_failed" -> PriceDbOutcome.FetchFailed(str(1))
        "source_lagging" -> PriceDbOutcome.SourceLagging(str(1), int(2))
        "window_day" -> PriceDbOutcome.WindowDay(str(1))
        "unchanged_unconfirmed" -> PriceDbOutcome.UnchangedUnconfirmed(str(1))
        "stranded" -> PriceDbOutcome.Stranded(str(1), int(2))
        "unchanged" -> PriceDbOutcome.Unchanged(str(1))
        "repaired_only" -> PriceDbOutcome.RepairedOnly(int(1))
        "already_adjusted" -> PriceDbOutcome.AlreadyAdjusted
        "updated" -> when {
            parts.size >= 5 -> PriceDbOutcome.Updated(
                added = int(1),
                fixed = int(2),
                holding = int(3),
                failedProvinces = int(4),
            )
            parts.size == 4 -> PriceDbOutcome.Updated(
                added = int(1),
                fixed = int(2),
                holding = 0,
                failedProvinces = int(3),
            )
            else -> PriceDbOutcome.Updated(
                added = int(1),
                fixed = 0,
                holding = 0,
                failedProvinces = int(2),
                legacy = true,
            )
        }
        "no_new_records" -> PriceDbOutcome.NoNewRecords
        "failed" -> PriceDbOutcome.Failed(str(1))
        // Old-build Chinese sentences / unknown encodings: show nothing, throw nothing
        else -> null
    }
}
