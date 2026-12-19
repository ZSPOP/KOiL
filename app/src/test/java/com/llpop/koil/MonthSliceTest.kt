package com.llpop.koil

import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.domain.logic.RecordWithDerived
import com.llpop.koil.domain.logic.buildRecentAvgMap
import com.llpop.koil.domain.logic.monthSliceRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Boundaries of the monthly slice and the "average of the last few".
 *
 * The monthly page takes a contiguous run of `yyyy-MM` out of the whole-table Flow:
 * the wrong boundary drops that month's first entry from the month-over-month comparison / mileage interval, while taking too much folds this month's total into another month.
 */
class MonthSliceTest {

    private fun rec(id: Long, date: String, consumption: Double? = null) = RecordWithDerived(
        record = KOiLRecordEntity(
            id = id,
            reoilDate = date,
            mileage = 10_000.0 + id * 500,
            oilAmount = 30.0,
            payableAmount = 200.0,
            actualAmount = 190.0,
            oilPrice = 6.5,
            oilGrade = "92",
            province = "\u5E7F\u4E1C",
            source = null,
        ),
        oilConsumption = consumption,
    )

    // the whole table ascending: two entries in January, three in February, one in March
    private val asc = listOf(
        rec(1, "2026-01-05", 7.1),
        rec(2, "2026-01-28", 7.3),
        rec(3, "2026-02-02", 7.0),
        rec(4, "2026-02-15", 6.9),
        rec(5, "2026-02-27", null),
        rec(6, "2026-03-08", 7.6),
    )

    @Test
    fun `taking a middle month contains that month only`() {
        assertEquals(2..4, monthSliceRange(asc, "2026-02"))
    }

    @Test
    fun `the first month starts at zero`() {
        assertEquals(0..1, monthSliceRange(asc, "2026-01"))
    }

    @Test
    fun `the last month ends at the end`() {
        assertEquals(5..5, monthSliceRange(asc, "2026-03"))
    }

    @Test
    fun `an empty month returns null`() {
        assertNull(monthSliceRange(asc, "2025-12"))
        assertNull(monthSliceRange(asc, "2026-04"))
    }

    @Test
    fun `an empty table returns null`() {
        assertNull(monthSliceRange(emptyList(), "2026-01"))
    }

    @Test
    fun `adjacent months across the year do not bleed`() {
        val cross = listOf(rec(11, "2025-12-30", 7.2), rec(12, "2026-01-03", 7.4))
        assertEquals(0..0, monthSliceRange(cross, "2025-12"))
        assertEquals(1..1, monthSliceRange(cross, "2026-01"))
    }

    @Test
    fun `the average window includes itself, at most 5 entries`() {
        val map = buildRecentAvgMap(asc, 3..4)
        // id4 itself is 6.9, and going back it takes id3, id2, id1, 4 entries in all
        val (avg4, count4) = map.getValue(4)
        assertEquals(4, count4)
        assertEquals((6.9 + 7.0 + 7.3 + 7.1) / 4, avg4, 1e-9)
        // id5's own fuel economy is empty, and it likewise goes back to 4 valid values
        val (avg5, count5) = map.getValue(5)
        assertEquals(4, count5)
        assertEquals((6.9 + 7.0 + 7.3 + 7.1) / 4, avg5, 1e-9)
    }

    @Test
    fun `fewer than two entries produce no average`() {
        // the table's first entry: no history before it
        assertTrue(buildRecentAvgMap(asc, 0..0)[1L] == null)
        // the second entry: itself + the first = 2 entries, enough
        assertEquals(2, buildRecentAvgMap(asc, 1..1).getValue(2).second)
    }

    @Test
    fun `the window stops at five entries and does not extend further back`() {
        val seven = (1..7).map { rec(it.toLong(), "2026-04-%02d".format(it), 6.0 + it / 10.0) }
        val (avg, count) = buildRecentAvgMap(seven, 6..6).getValue(7)
        assertEquals(5, count)
        assertEquals((6.7 + 6.6 + 6.5 + 6.4 + 6.3) / 5, avg, 1e-9)
    }

    @Test
    fun `an out-of-range interval does not crash`() {
        assertTrue(buildRecentAvgMap(asc, 4..99).keys.containsAll(setOf(5L, 6L)))
        assertTrue(buildRecentAvgMap(emptyList(), 0..0).isEmpty())
    }
}
