package com.llpop.koil

import com.llpop.koil.data.oil.calculateAdjustWindowDates
import com.llpop.koil.data.oil.calculateNextAdjustWindowDate
import com.llpop.koil.data.oil.withPriorYearTail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        val dates = calculateAdjustWindowDates("1998-01-05", 1998, emptySet(), emptySet())
            .map(LocalDate::parse)
        assertTrue("several windows should be derived, got ${dates.size}", dates.size >= 10)
        dates.zipWithNext().forEach { (a, b) ->
            assertEquals("$a → $b should be 10 workdays apart", 10, workdaysBetween(a, b))
        }
    }

    @Test
    fun `a window day never falls on a weekend`() {
        val dates = calculateAdjustWindowDates("1998-01-05", 1998, emptySet(), emptySet())
            .map(LocalDate::parse)
        dates.forEach {
            assertFalse("$it is a Saturday/Sunday and must not be a window day", it.dayOfWeek.value >= 6)
        }
    }

    @Test
    fun `a holiday pushes the window one workday later`() {
        // counting 10 workdays from 1998-01-05 (Monday) → 01-19; marking 01-12 as a holiday excludes that workday
        val withHoliday = calculateAdjustWindowDates(
            "1998-01-05", 1998, holidaySet = setOf("1998-01-12"), workdaySet = emptySet(),
        ).filter { it.startsWith("1998") }.map(LocalDate::parse)
        assertEquals(LocalDate.parse("1998-01-20"), withHoliday[1])
    }

    @Test
    fun `a make-up workday counts, so the window moves earlier`() {
        // 1998-01-10 is a Saturday and counts as a workday after the make-up shift → the first window moves from 01-19 to 01-16
        val withMakeup = calculateAdjustWindowDates(
            "1998-01-05", 1998, holidaySet = emptySet(), workdaySet = setOf("1998-01-10"),
        ).filter { it.startsWith("1998") }.map(LocalDate::parse)
        assertEquals(LocalDate.parse("1998-01-16"), withMakeup[1])
    }

    @Test
    fun `one rolling window can cross a synthetic year boundary`() {
        // The dates are arbitrary regression fixtures, not the current calendar year.
        // From the Thursday anchor, the holiday on the next year's Friday moves the tenth workday to the following Monday.
        val next = calculateNextAdjustWindowDate(
            anchor = "1998-12-24",
            holidaySet = setOf("1999-01-01"),
            workdaySet = emptySet(),
        )
        assertEquals("1999-01-08", next)
    }

    @Test
    fun `a cross-year make-up workday is counted by the rolling projection`() {
        // The Saturday after the synthetic New Year holiday is a make-up workday, pulling the window back to Friday.
        val next = calculateNextAdjustWindowDate(
            anchor = "1998-12-24",
            holidaySet = setOf("1999-01-01"),
            workdaySet = setOf("1999-01-02"),
        )
        assertEquals("1999-01-07", next)
    }

    @Test
    fun `the rolling projection rejects an implausibly long holiday span`() {
        val longBreak = (1..40)
            .map { LocalDate.of(1998, 12, 25).plusDays(it.toLong()).toString() }
            .toSet()
        assertNull(
            calculateNextAdjustWindowDate(
                anchor = "1998-12-24",
                holidaySet = longBreak,
                workdaySet = emptySet(),
            ),
        )
    }

    @Test
    fun `the year projection only emits windows of the target year`() {
        val dates = calculateAdjustWindowDates("1998-06-15", 1998, emptySet(), emptySet())
        assertTrue(dates.isNotEmpty())
        assertTrue("every projected date must belong to 1998, got ${dates.filter { it.take(4) != "1998" }}", dates.all { it.startsWith("1998") })
    }

    @Test
    fun `an anchor outside the target year still derives that year's calendar without leaking the anchor year`() {
        // the cross-year case: the anchor sits in the previous year, and the target year must still be derivable (the forward
        // chain crosses the boundary). The anchor itself is not a target-year window, so it must not enter the year list.
        val dates = calculateAdjustWindowDates("1997-12-25", 1998, emptySet(), emptySet())
        val currentYear = dates.filter { it.startsWith("1998") }
        assertTrue("the cross-year derivation should not be empty", currentYear.isNotEmpty())
        assertTrue("no 1997 date may leak into the 1998 projection, got ${dates.filter { it.take(4) != "1998" }}", dates.all { it.startsWith("1998") })
    }

    @Test
    fun `a next-year anchor does not leak into the previous year archive`() {
        // the New Year projection: the anchor is a January window and the archived year is the one before it
        val archive = calculateAdjustWindowDates("1998-01-09", 1997, emptySet(), emptySet())
        assertTrue("the archived year must still be projected", archive.isNotEmpty())
        assertTrue(
            "the 1997 archive must hold only 1997 windows, got ${archive.filter { it.take(4) != "1997" }}",
            archive.all { it.startsWith("1997") },
        )
        // the next-year anchor is a real round, but it belongs to the active calendar's forward chain, not the archive
        val active = calculateAdjustWindowDates("1998-01-09", 1998, emptySet(), emptySet())
        assertTrue("the anchor inside the target year stays in it", active.contains("1998-01-09"))
    }

    @Test
    fun `the active calendar adds at most two prior-year windows as its baseline tail`() {
        val yearDates = calculateAdjustWindowDates("1998-06-15", 1998, emptySet(), emptySet())
        val active = withPriorYearTail(yearDates, 1998, emptySet(), emptySet())
        val priorYear = active.filter { it.take(4) != "1998" }
        assertEquals("the prior-year tail is capped at 2", 2, priorYear.size)
        assertEquals("the year list itself stays untouched after the tail", yearDates, active.drop(priorYear.size))
        assertEquals("the tail must be ordered before the year list", active, active.sorted())
    }

    @Test
    fun `an invalid anchor returns empty rather than throwing`() {
        // "1998-02-30" is syntactically valid but the date does not exist; it must be stopped outside RecordValidator too
        assertEquals(emptyList<String>(), calculateAdjustWindowDates("1998-02-30", 1998, emptySet(), emptySet()))
        assertEquals(emptyList<String>(), calculateAdjustWindowDates("", 1998, emptySet(), emptySet()))
        assertEquals(emptyList<String>(), calculateAdjustWindowDates("not-a-date", 1998, emptySet(), emptySet()))
    }

    @Test
    fun `an untrustworthy holiday set invalidates the whole calendar rather than faking window days`() {
        // the upstream marks the whole year as holidays (or workdaySet is empty while holidaySet covers the year):
        // the advance bound is exhausted → it must return empty for the caller to degrade, never a fallback value like ±14 days.
        // It once returned from.plusDays(14) here, so the calendar degraded to "one window every 14 days" and was written to the cache.
        val wholeYear = (1..365)
            .map { LocalDate.of(1998, 1, 1).plusDays((it - 1).toLong()).toString() }
            .toSet()
        assertEquals(
            emptyList<String>(),
            calculateAdjustWindowDates("1998-06-15", 1998, wholeYear, emptySet()),
        )
    }

    @Test
    fun `within one year the result is ascending and duplicate-free`() {
        val dates = calculateAdjustWindowDates("1998-06-15", 1998, emptySet(), emptySet())
        assertEquals("window days must not repeat", dates.size, dates.distinct().size)
        assertEquals("window days must be ascending", dates, dates.sorted())
    }

    @Test
    fun `a holiday block longer than the span gate voids the calendar instead of emitting a fake window`() {
        // 40 consecutive days off right after the anchor: the 10th workday would be more than 30 days away, which no real
        // schedule produces. The span gate must reject it -- a "next window" 40 days out would leak into the adjustment
        // count and into the legal effective-date whitelist of purgeIllegalEffectiveDates
        val start = LocalDate.of(1998, 3, 1)
        val longBreak = (1..40).map { start.plusDays(it.toLong()).toString() }.toSet()
        assertEquals(
            emptyList<String>(),
            calculateAdjustWindowDates("1998-02-28", 1998, longBreak, emptySet()),
        )
    }

    @Test
    fun `the anchor itself is kept and the projection runs both ways from it`() {
        // The anchor comes from a data source and is by definition a real window day: dropping it would make that
        // month's adjustment disappear even though the source just said it happened
        val dates = calculateAdjustWindowDates("1998-06-15", 1998, emptySet(), emptySet())
        assertTrue("the anchor must be in the result", dates.contains("1998-06-15"))
        assertTrue("the projection must also run backwards", dates.any { it < "1998-06-15" })
        assertTrue("the projection must also run forwards", dates.any { it > "1998-06-15" })
    }

    @Test
    fun `prior-year tail keeps a real previous-window anchor right after New Year`() {
        // Today is the first round of 1999; the estimator / status engine resolve "last window < today" from this list.
        // Without the tail that anchor came back null at the year boundary and fell back to a guessed next − 14 days date.
        val yearDates = calculateAdjustWindowDates("1998-12-24", 1999, setOf("1999-01-01"), emptySet())
        assertTrue("the year projection must be non-empty", yearDates.isNotEmpty())
        assertTrue("the late-December anchor is not a 1999 window", yearDates.none { it.startsWith("1998") })
        val dates = withPriorYearTail(yearDates, 1999, setOf("1999-01-01"), emptySet())
        assertTrue("the late-December anchor itself must be kept", dates.contains("1998-12-24"))
        val prev = dates.lastOrNull { it < "1999-01-01" }
        assertTrue("a prior-year previous window must survive the year boundary", prev != null)
        assertTrue("the surviving tail belongs to 1998", prev!!.startsWith("1998"))
        val priorYear = dates.filter { it.take(4) != "1999" }
        assertEquals("the prior-year tail is capped at 2", 2, priorYear.size)
    }
}
