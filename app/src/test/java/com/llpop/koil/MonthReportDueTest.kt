package com.llpop.koil

import com.llpop.koil.data.spend.isMonthReportDue
import com.llpop.koil.data.spend.monthKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Boundary regression for the monthly report trigger decision.
 *
 * Once logic that "runs only once a month" is judged wrong, it takes a whole month to be noticed:
 * judged early it pushes the month before last, judged late it stays silent for the month. So the clock is pinned and every boundary is run.
 */
class MonthReportDueTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0) =
        LocalDateTime.of(year, month, day, hour, minute).atZone(zone)

    @Test
    fun `not sent before 8am on the 1st`() {
        assertFalse(isMonthReportDue(at(2026, 1, 1, 7, 59), ""))
    }

    @Test
    fun `starts sending at exactly 8am on the 1st`() {
        assertTrue(isMonthReportDue(at(2026, 1, 1, 8, 0), ""))
    }

    @Test
    fun `already sent this month does not repeat`() {
        // the December report already went out on the 1st, triggering again on the 5th must not resend
        assertFalse(isMonthReportDue(at(2026, 1, 5, 9, 0), "2025-12"))
    }

    @Test
    fun `the year boundary counts as last December`() {
        // November was already sent, so what 1 January must send is 2025-12
        assertTrue(isMonthReportDue(at(2026, 1, 1, 8, 0), "2025-11"))
    }

    @Test
    fun `a first launch mid-month back-fills last month`() {
        // the app was installed on 5 December: last month is November, never sent → it should back-fill
        assertTrue(isMonthReportDue(at(2026, 12, 5, 21, 30), ""))
    }

    @Test
    fun `the month marker is monotonic across the year boundary`() {
        assertEquals("2025-12", monthKey(LocalDate.of(2025, 12, 31)))
        assertEquals("2026-01", monthKey(LocalDate.of(2026, 1, 1)))
    }
}
