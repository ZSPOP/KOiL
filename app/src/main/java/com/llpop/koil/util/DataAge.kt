package com.llpop.koil.util

import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/**
 * How far the price library's newest row is behind today.
 *
 * The settings card used to claim "database up to date" from the adjustment **window** calendar. That date comes from the schedule,
 * not from the library, so a sync that kept failing for weeks still produced a green "up to date" line. This value comes from
 * `SELECT MAX(effectiveDate)` instead, which is the only date the library can actually vouch for.
 *
 * @param latestEffectiveDate `yyyy-MM-dd` from the library; blank when the library has no row
 * @return days behind, 0 when the newest row is today or in the future (a clock that ran ahead must not produce a negative age),
 *         or null when the value is blank / unparsable, so the caller keeps its previous wording instead of inventing an age
 */
fun dataAgeDays(today: LocalDate, latestEffectiveDate: String): Int? {
    if (latestEffectiveDate.isBlank()) return null
    val latest = try {
        LocalDate.parse(latestEffectiveDate)
    } catch (_: DateTimeParseException) {
        return null
    }
    val days = ChronoUnit.DAYS.between(latest, today)
    return if (days < 0) 0 else days.toInt()
}

/**
 * Days behind at which "up to date" stops being true.
 *
 * One adjustment cycle is ten working days, about fourteen calendar days, and a stranded round still writes its effective day
 * into the library. A library whose newest row is two weeks old has therefore missed a full cycle, not merely paused.
 */
const val PRICE_DB_STALE_DAYS = 14
