package com.llpop.koil

import com.llpop.koil.data.oil.calculateAdjustWindowDates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Regression test of the adjustment window calendar algorithm.
 *
 * This is the project's only pure logic where "a wrong result silently poisons data":
 * the window days both drive the settings page's "adjustments this year" and "days to the next adjustment" and serve as the legal effective-day
 * whitelist of `purgeIllegalEffectiveDates` — computing too many deletes real records, computing too few treats real effective days as fake dates.
 * It had zero coverage before.
 *
 * Everything uses an explicit year and an explicit holiday set, never the system clock, so the result is the same on any day.
 */
class OilPriceAdjustWindowTest {

    /** Same basis as the algorithm: the number of workdays in the (from, to] interval */
    private fun workdaysBetween(
        from: LocalDate,
        to: LocalDate,
        holidaySet: Set<String> = emptySet(),
        workdaySet: Set<String> = emptySet(),
    ): Int {
        var n = 0
        var d = from.plusDays(1)
        while (!d.isAfter(to)) {
            val s = d.toString()
            val work = when {
                s in workdaySet -> true
                d.dayOfWeek.value >= 6 -> false
                else -> s !in holidaySet
            }
            if (work) n++
            d = d.plusDays(1)
        }
        return n
    }

    @Test
    fun `with no holidays adjacent windows are exactly ten workdays apart`() {
        val dates = calculateAdjustWindowDates("2026-01-05", 2026, emptySet(), emptySet())
            .map(LocalDate::parse)
        assertTrue("several windows should be derived, got ${dates.size}", dates.size >= 10)
        dates.zipWithNext().forEach { (a, b) ->
            assertEquals("$a → $b should be 10 workdays apart", 10, workdaysBetween(a, b))
        }
    }

    @Test
    fun `a window day never falls on a weekend`() {
        val dates = calculateAdjustWindowDates("2026-01-05", 2026, emptySet(), emptySet())
            .map(LocalDate::parse)
        dates.forEach {
            assertFalse("$it is a Saturday/Sunday and must not be a window day", it.dayOfWeek.value >= 6)
        }
    }

    @Test
    fun `a holiday pushes the window one workday later`() {
        // counting 10 workdays from 2026-01-05 (Monday) → 01-19; marking 01-12 as a holiday excludes that workday
        val withHoliday = calculateAdjustWindowDates(
            "2026-01-05", 2026, holidaySet = setOf("2026-01-12"), workdaySet = emptySet(),
        ).map(LocalDate::parse)
        assertEquals(LocalDate.parse("2026-01-20"), withHoliday[1])
    }

    @Test
    fun `a make-up workday counts, so the window moves earlier`() {
        // 2026-01-10 is a Saturday and counts as a workday after the make-up shift → the first window moves from 01-19 to 01-16
        val withMakeup = calculateAdjustWindowDates(
            "2026-01-05", 2026, holidaySet = emptySet(), workdaySet = setOf("2026-01-10"),
        ).map(LocalDate::parse)
        assertEquals(LocalDate.parse("2026-01-16"), withMakeup[1])
    }

    @Test
    fun `derived results are confined to the target year`() {
        val dates = calculateAdjustWindowDates("2026-06-15", 2026, emptySet(), emptySet())
            .map(LocalDate::parse)
        assertTrue(dates.isNotEmpty())
        dates.forEach {
            assertEquals("$it falls outside 2026", 2026, it.year)
        }
    }

    @Test
    fun `an anchor outside the target year still derives that year's calendar`() {
        // the cross-year case: the cache holds last year's anchor, and this year must still be derivable (the backward chain must cross last year's boundary)
        val dates = calculateAdjustWindowDates("2025-12-25", 2026, emptySet(), emptySet())
            .map(LocalDate::parse)
        assertTrue("the cross-year derivation should not be empty", dates.isNotEmpty())
        dates.forEach { assertEquals(2026, it.year) }
    }

    @Test
    fun `an invalid anchor returns empty rather than throwing`() {
        // "2026-02-30" is syntactically valid but the date does not exist; it must be stopped outside RecordValidator too
        assertEquals(emptyList<String>(), calculateAdjustWindowDates("2026-02-30", 2026, emptySet(), emptySet()))
        assertEquals(emptyList<String>(), calculateAdjustWindowDates("", 2026, emptySet(), emptySet()))
        assertEquals(emptyList<String>(), calculateAdjustWindowDates("not-a-date", 2026, emptySet(), emptySet()))
    }

    @Test
    fun `an untrustworthy holiday set invalidates the whole calendar rather than faking window days`() {
        // the upstream marks the whole year as holidays (or workdaySet is empty while holidaySet covers the year):
        // the advance bound is exhausted → it must return empty for the caller to degrade, never a fallback value like ±14 days.
        // It once returned from.plusDays(14) here, so the calendar degraded to "one window every 14 days" and was written to the cache.
        val wholeYear = (1..365)
            .map { LocalDate.of(2026, 1, 1).plusDays((it - 1).toLong()).toString() }
            .toSet()
        assertEquals(
            emptyList<String>(),
            calculateAdjustWindowDates("2026-06-15", 2026, wholeYear, emptySet()),
        )
    }

    @Test
    fun `within one year the result is ascending and duplicate-free`() {
        val dates = calculateAdjustWindowDates("2026-06-15", 2026, emptySet(), emptySet())
        assertEquals("window days must not repeat", dates.size, dates.distinct().size)
        assertEquals("window days must be ascending", dates, dates.sorted())
    }
}
