package com.llpop.koil

import com.llpop.koil.data.oil.resolveNextWindowDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/**
 * The "which window comes next" rule, shared by the price-library countdown and the home page forecast card.
 *
 * The case worth pinning hardest is "every known window is in the past": the countdown used to fall back to "the API's last window + 14 days" there and
 * announced a date no source had ever published, while the forecast card vanished on the same screen. The rule now answers null, and each surface says
 * what it does not know.
 */
class AdjustWindowResolutionTest {

    private val today: LocalDate = LocalDate.of(2026, 12, 31)

    @Test
    fun `stale api window with no calendar entry resolves to nothing instead of a derived date`() {
        assertNull(resolveNextWindowDate("2026-12-24", emptyList(), today))
    }

    @Test
    fun `calendar entries all in the past resolve to nothing`() {
        assertNull(resolveNextWindowDate(null, listOf("2026-12-10", "2026-12-24"), today))
    }

    @Test
    fun `a stale api window still yields the calendar's first future entry`() {
        assertEquals(
            LocalDate.of(2027, 1, 7),
            resolveNextWindowDate("2026-12-24", listOf("2026-12-24", "2027-01-07"), today),
        )
    }

    @Test
    fun `the earlier of api and calendar wins`() {
        assertEquals(
            LocalDate.of(2027, 1, 7),
            resolveNextWindowDate("2027-01-21", listOf("2027-01-07"), today),
        )
        assertEquals(
            LocalDate.of(2027, 1, 7),
            resolveNextWindowDate("2027-01-07", listOf("2027-01-21"), today),
        )
    }

    @Test
    fun `a future api window is used when the calendar is empty`() {
        assertEquals(
            LocalDate.of(2027, 1, 7),
            resolveNextWindowDate("2027-01-07", emptyList(), today),
        )
    }

    @Test
    fun `a window on today counts as next because it takes effect at midnight`() {
        assertEquals(today, resolveNextWindowDate("2026-12-31", emptyList(), today))
        assertEquals(today, resolveNextWindowDate(null, listOf("2026-12-31"), today))
    }

    @Test
    fun `an unparsable api window is ignored rather than throwing`() {
        assertEquals(
            LocalDate.of(2027, 1, 7),
            resolveNextWindowDate("December 24", listOf("2027-01-07"), today),
        )
        assertNull(resolveNextWindowDate("December 24", emptyList(), today))
    }

    @Test
    fun `a malformed calendar entry is skipped instead of poisoning the answer`() {
        assertEquals(
            LocalDate.of(2027, 1, 7),
            resolveNextWindowDate(null, listOf("2026-12-24", "", "2027-01-07", "2027-01-21"), today),
        )
        assertNull(resolveNextWindowDate(null, listOf("2026-12-24", "2026-13-45"), today))
    }
}
