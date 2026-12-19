package com.llpop.koil.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/**
 * The age drives a user-visible claim ("up to date" vs "N days behind"), so the edges matter more than the happy path:
 * a blank library must stay silent, a clock that ran ahead must not read as negative, and the threshold day itself is already stale.
 */
class DataAgeTest {

    private val today = LocalDate.of(2026, 12, 15)

    @Test
    fun sameDay_isZero() {
        assertEquals(0, dataAgeDays(today, "2026-12-15"))
    }

    @Test
    fun oneDayBehind_isOne() {
        assertEquals(1, dataAgeDays(today, "2026-12-14"))
    }

    @Test
    fun oneDayBeforeThreshold_staysFresh() {
        assertEquals(13, dataAgeDays(today, "2026-12-02"))
    }

    @Test
    fun thresholdDay_isStale() {
        val age = dataAgeDays(today, "2026-12-01")
        assertEquals(14, age)
        assertEquals(true, age != null && age >= PRICE_DB_STALE_DAYS)
    }

    @Test
    fun pastThreshold_isStale() {
        val age = dataAgeDays(today, "2026-11-25")
        assertEquals(20, age)
        assertEquals(true, age != null && age >= PRICE_DB_STALE_DAYS)
    }

    @Test
    fun futureDate_clampsToZero() {
        assertEquals(0, dataAgeDays(today, "2026-12-20"))
    }

    @Test
    fun blankOrUnparsable_isNull() {
        assertNull(dataAgeDays(today, ""))
        assertNull(dataAgeDays(today, "   "))
        assertNull(dataAgeDays(today, "2026-12-1"))
        assertNull(dataAgeDays(today, "12-14"))
        assertNull(dataAgeDays(today, "not a date"))
    }

    @Test
    fun acrossMonthAndYear_isCounted() {
        assertEquals(30, dataAgeDays(LocalDate.of(2027, 1, 1), "2026-12-02"))
        assertEquals(365, dataAgeDays(LocalDate.of(2027, 1, 1), "2026-01-01"))
    }
}
