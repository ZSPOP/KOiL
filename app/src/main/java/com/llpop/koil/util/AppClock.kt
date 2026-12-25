package com.llpop.koil.util

import androidx.annotation.VisibleForTesting
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The only "now" entry point in the repository.
 *
 * Why it exists: production code used to call `LocalDate.now()` / `System.currentTimeMillis()` directly in 40 places,
 * so boundaries such as "across midnight", "across new year" and "on the window day" could only be reasoned about by hand and never unit-tested -- a test process
 * always runs on the real today and cannot change the "now" of the function under test. This collects the clock into one replaceable point:
 * production uses the system clock, tests pin a day with [setTestClock].
 *
 * Semantics are identical to the former direct calls (system default zone); this is not a new basis:
 * `AppClock.today()` == `LocalDate.now()`, `AppClock.millis()` == `System.currentTimeMillis()`.
 */
object AppClock {

    @Volatile
    private var testClock: Clock? = null

    /** Current clock; the system default-zone clock unless a test clock is injected */
    val clock: Clock get() = testClock ?: Clock.systemDefaultZone()

    fun zone(): ZoneId = clock.zone

    fun now(): Instant = clock.instant()

    /** Wall-clock milliseconds (synonymous with `System.currentTimeMillis()`) */
    fun millis(): Long = clock.millis()

    fun today(): LocalDate = LocalDate.now(clock)

    /**
     * "Today" in the given time zone.
     *
     * Price-adjustment windows open at 24:00 Beijing time regardless of the device zone: on a device outside UTC+8,
     * `today()` and the window calendar can differ by a day. This still goes through the same injectable clock, so tests can pin it anyway.
     */
    fun todayIn(zone: ZoneId): LocalDate = LocalDate.now(clock.withZone(zone))

    fun nowLocal(): LocalDateTime = LocalDateTime.now(clock)

    fun nowZoned(): ZonedDateTime = ZonedDateTime.now(clock)

    /** Tests only: pass null to restore the system clock */
    @VisibleForTesting
    fun setTestClock(clock: Clock?) {
        testClock = clock
    }
}
