package com.llpop.koil.domain.logic

import com.llpop.koil.util.AppClock
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * The **single pre-insert validation policy** for fuel records.
 *
 * CSV import, manual backup restore and cloud-sync restore used to each implement their own: only sign checks, no NaN/Infinity checks,
 * dates passing only the `\d{4}-\d{2}-\d{2}` regex (so "2026-02-30" could be stored) and amounts with no upper bound.
 * The result was that one dirty record made LocalDate.parse throw during backup export, failing cloud sync and manual backup at the same time,
 * and NaN propagated through DerivedCalculator's sumOf/average poisoning the whole derivation chain.
 *
 * All three entry points call [isValidRecord]; [sanitizeText] handles text fields (preventing bare control characters in hand-built JSON).
 */
object RecordValidator {
    /** Sensible upper bounds: a real vehicle's mileage < 10 million km, a single refuel < 1000 L, a single amount < 100,000 CNY */
    const val MAX_MILEAGE = 10_000_000.0
    const val MAX_OIL_AMOUNT = 1_000.0
    const val MAX_MONEY = 100_000.0
    const val MIN_MILEAGE = 1.0
    const val MIN_OIL_AMOUNT = 0.01

    private val DATE_REGEX = Regex("""\d{4}-\d{2}-\d{2}""")

    /** A date that really exists in ISO: the regex blocks the format first, then strict parsing runs (ofPattern defaults to SMART and corrects 02-30 to 02-28) */
    fun isRealDate(date: String): Boolean =
        DATE_REGEX.matches(date) &&
            runCatching { LocalDate.parse(date, DateTimeFormatter.ISO_LOCAL_DATE) }.isSuccess

    /**
     * Whether the date is later than today.
     * The UI date picker has `maxDate=today`, but CSV import, manual backup and cloud-sync restore all bypass the UI,
     * and a future record becomes `getLatest()`'s "last mileage", which in turn blocks normal entry for the current day.
     */
    fun isFutureDate(date: String, today: LocalDate = AppClock.today()): Boolean =
        runCatching { LocalDate.parse(date, DateTimeFormatter.ISO_LOCAL_DATE) }
            .getOrNull()
            ?.isAfter(today) == true

    /** NaN / ±Infinity invalidate every comparison at once and must be excluded explicitly */
    fun finiteInRange(v: Double, min: Double, max: Double): Boolean =
        v.isFinite() && v >= min && v <= max

    /**
     * The five core fields of one record (when the amount due is missing the caller falls back to the amount paid before passing it in).
     *
     * [allowFuture] defaults to false: all three import entries (CSV / manual backup / cloud restore) run in strict mode;
     * the UI entry path is likewise constrained by the date picker, so staying strict does not break it. If a "scheduled refuel" style feature ever appears,
     * the caller passes true explicitly instead of loosening the global policy.
     */
    fun isValidRecord(
        date: String,
        mileage: Double,
        oilAmount: Double,
        payable: Double,
        actual: Double,
        allowFuture: Boolean = false,
        today: LocalDate = AppClock.today(),
    ): Boolean =
        isRealDate(date) &&
            (allowFuture || !isFutureDate(date, today)) &&
            finiteInRange(mileage, MIN_MILEAGE, MAX_MILEAGE) &&
            finiteInRange(oilAmount, MIN_OIL_AMOUNT, MAX_OIL_AMOUNT) &&
            finiteInRange(payable, 0.0, MAX_MONEY) &&
            finiteInRange(actual, 0.0, MAX_MONEY)

    /** Strips newlines, tabs and other control characters: these fields go into the hand-built backup JSON string */
    fun sanitizeText(raw: String): String = buildString(raw.length) {
        for (c in raw) {
            when {
                c == '\n' || c == '\r' || c == '\t' -> append(' ')
                c.code in 0..0x1F -> Unit
                else -> append(c)
            }
        }
    }.trim()
}
