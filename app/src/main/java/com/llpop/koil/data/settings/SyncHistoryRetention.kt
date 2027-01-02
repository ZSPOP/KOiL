package com.llpop.koil.data.settings

import com.llpop.koil.util.AppClock
import java.time.Instant
import java.time.ZoneId

/** Number of natural days kept in the recent sync-history list, including today. */
const val SYNC_HISTORY_RETENTION_DAYS = 7

/**
 * Start timestamp of the retention window: local midnight of today minus six days.
 * The window is calendar-day based so "the last 7 days" includes today and the previous six days.
 */
fun syncHistoryCutoffMillis(
    nowMillis: Long = AppClock.millis(),
    zone: ZoneId = AppClock.zone(),
): Long {
    val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
    return today.minusDays((SYNC_HISTORY_RETENTION_DAYS - 1).toLong())
        .atStartOfDay(zone)
        .toInstant()
        .toEpochMilli()
}

fun isWithinSyncHistoryRetention(
    at: Long,
    nowMillis: Long = AppClock.millis(),
    zone: ZoneId = AppClock.zone(),
): Boolean = at >= syncHistoryCutoffMillis(nowMillis, zone)
