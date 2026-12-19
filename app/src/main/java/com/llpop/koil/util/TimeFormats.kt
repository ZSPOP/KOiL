package com.llpop.koil.util

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Unified time formatting for the repository.
 *
 * `data/sync` used `SimpleDateFormat` while `ui/` used `java.time`, two APIs coexisting:
 * the two-clock-source defect on the same row had just been fixed once, and keeping both would bring it back; `SimpleDateFormat` is also not thread-safe,
 * so reusing it from a companion object occasionally interleaves formats. Only `DateTimeFormatter` remains here (immutable, thread-safe).
 *
 * The locale is pinned to [Locale.US]: these formats are pure digits and must not follow the UI language into Arabic-Indic digits or another separator,
 * or one language switch makes "last sync" and "last check" look like two different things on the page.
 * File names use UTC (stable ordering across devices) and display uses the local zone (the user can match the time they just acted).
 */
object TimeFormats {

    private val MINUTE = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.US)
    private val SECOND = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.US)
    private val FILE = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss", Locale.US)
    private val FILE_MILLIS = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss-SSS", Locale.US)

    /** `MM-dd HH:mm` (local zone) */
    fun minute(instant: Instant = AppClock.now()): String =
        MINUTE.withZone(AppClock.zone()).format(instant)

    /** `yyyy-MM-dd HH:mm:ss` (local zone; timestamps in exports and crash logs) */
    fun second(instant: Instant = AppClock.now()): String =
        SECOND.withZone(AppClock.zone()).format(instant)

    /** `yyyyMMdd-HHmmss` (local zone; user-visible export file name) */
    fun fileStamp(instant: Instant = AppClock.now()): String =
        FILE.withZone(AppClock.zone()).format(instant)

    /** `yyyyMMdd-HHmmss-SSS` (UTC; sync copy file name, so two writes in the same second do not collide) */
    fun fileStampUtc(instant: Instant = AppClock.now()): String =
        FILE_MILLIS.withZone(ZoneOffset.UTC).format(instant)

    /** Parse a UTC string produced by [fileStampUtc]; returns null when unreadable (callers show it verbatim rather than swallowing information) */
    fun parseFileStampUtc(stamp: String): Instant? =
        runCatching { FILE_MILLIS.withZone(ZoneOffset.UTC).parse(stamp, Instant::from) }.getOrNull()
}
