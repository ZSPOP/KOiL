package com.llpop.koil.ui.screen.records

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class BackfillInitialDateTest {

    private val today = LocalDate.of(2026, 12, 27)

    @Test
    fun `missing month key opens on today`() {
        assertEquals(today, initialBackfillDate(null, today))
        assertEquals(today, initialBackfillDate("not-a-month", today))
    }

    @Test
    fun `current month opens on today`() {
        assertEquals(today, initialBackfillDate("2026-12", today))
    }

    @Test
    fun `past month opens on its last day`() {
        assertEquals(LocalDate.of(2026, 11, 30), initialBackfillDate("2026-11", today))
        assertEquals(LocalDate.of(2024, 2, 29), initialBackfillDate("2024-02", today))
    }

    @Test
    fun `future month key falls back to today because future dates are not enterable`() {
        assertEquals(today, initialBackfillDate("2027-01", today))
    }

    @Test
    fun `ocr receipt date overrides viewed month`() {
        assertEquals(
            LocalDate.of(2026, 11, 3),
            initialBackfillDate("2026-12", today, "2026-11-03"),
        )
    }

    @Test
    fun `invalid ocr date falls back to month rule`() {
        assertEquals(
            LocalDate.of(2026, 11, 30),
            initialBackfillDate("2026-11", today, "not-a-date"),
        )
    }

    @Test
    fun `future ocr date is retained for user correction and blocked by save validation`() {
        assertEquals(
            LocalDate.of(2026, 12, 29),
            initialBackfillDate(null, today, "2026-12-29"),
        )
    }
}
