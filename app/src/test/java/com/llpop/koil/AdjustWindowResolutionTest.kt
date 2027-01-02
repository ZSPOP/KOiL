package com.llpop.koil

import com.llpop.koil.data.oil.WindowArchiveUpdate
import com.llpop.koil.data.oil.mergeKnownWindowDates
import com.llpop.koil.data.oil.resolveNextWindowDate
import com.llpop.koil.data.oil.resolveWindowArchiveUpdate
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

    private val today: LocalDate = LocalDate.of(1998, 12, 31)

    @Test
    fun `stale api window with no calendar entry resolves to nothing instead of a derived date`() {
        assertNull(resolveNextWindowDate("1998-12-24", emptyList(), today))
    }

    @Test
    fun `calendar entries all in the past resolve to nothing`() {
        assertNull(resolveNextWindowDate(null, listOf("1998-12-10", "1998-12-24"), today))
    }

    @Test
    fun `a stale api window still yields the calendar's first future entry`() {
        assertEquals(
            LocalDate.of(1999, 1, 7),
            resolveNextWindowDate("1998-12-24", listOf("1998-12-24", "1999-01-07"), today),
        )
    }

    @Test
    fun `the earlier of api and calendar wins`() {
        assertEquals(
            LocalDate.of(1999, 1, 7),
            resolveNextWindowDate("1999-01-21", listOf("1999-01-07"), today),
        )
        assertEquals(
            LocalDate.of(1999, 1, 7),
            resolveNextWindowDate("1999-01-07", listOf("1999-01-21"), today),
        )
    }

    @Test
    fun `a future api window is used when the calendar is empty`() {
        assertEquals(
            LocalDate.of(1999, 1, 7),
            resolveNextWindowDate("1999-01-07", emptyList(), today),
        )
    }

    @Test
    fun `a window on today counts as next because it takes effect at midnight`() {
        assertEquals(today, resolveNextWindowDate("1998-12-31", emptyList(), today))
        assertEquals(today, resolveNextWindowDate(null, listOf("1998-12-31"), today))
    }

    @Test
    fun `an unparsable api window is ignored rather than throwing`() {
        assertEquals(
            LocalDate.of(1999, 1, 7),
            resolveNextWindowDate("December 24", listOf("1999-01-07"), today),
        )
        assertNull(resolveNextWindowDate("December 24", emptyList(), today))
    }

    @Test
    fun `a malformed calendar entry is skipped instead of poisoning the answer`() {
        assertEquals(
            LocalDate.of(1999, 1, 7),
            resolveNextWindowDate(null, listOf("1998-12-24", "", "1999-01-07", "1999-01-21"), today),
        )
        assertNull(resolveNextWindowDate(null, listOf("1998-12-24", "1998-13-45"), today))
    }

    @Test
    fun `an expired candidate newer than prev becomes prev without clearing next`() {
        val update = resolveWindowArchiveUpdate(
            candidateRaw = "1998-12-24",
            today = "1998-12-31",
            currentNextRaw = "1998-12-24",
            currentPrevRaw = "1998-12-10",
        )
        assertEquals(WindowArchiveUpdate(prevAdjustment = "1998-12-24"), update)
    }

    @Test
    fun `an expired candidate older than stored prev writes nothing`() {
        assertNull(
            resolveWindowArchiveUpdate(
                candidateRaw = "1998-12-10",
                today = "1998-12-31",
                currentNextRaw = "1998-12-24",
                currentPrevRaw = "1998-12-24",
            ),
        )
    }

    @Test
    fun `a future candidate promotes an older stored next to prev`() {
        val update = resolveWindowArchiveUpdate(
            candidateRaw = "1999-01-08",
            today = "1998-12-31",
            currentNextRaw = "1998-12-24",
            currentPrevRaw = "1998-12-10",
        )
        assertEquals(
            WindowArchiveUpdate(
                nextAdjustment = "1999-01-08",
                prevAdjustment = "1998-12-24",
            ),
            update,
        )
    }

    @Test
    fun `an unchanged future next is not promoted again`() {
        val update = resolveWindowArchiveUpdate(
            candidateRaw = "1999-01-08",
            today = "1998-12-31",
            currentNextRaw = "1999-01-08",
            currentPrevRaw = "1998-12-24",
        )
        assertEquals(WindowArchiveUpdate(nextAdjustment = "1999-01-08"), update)
    }

    @Test
    fun `an earlier candidate preserves the existing no-promotion archive semantics`() {
        val update = resolveWindowArchiveUpdate(
            candidateRaw = "1999-01-08",
            today = "1998-12-31",
            currentNextRaw = "1999-01-22",
            currentPrevRaw = "1998-12-24",
        )
        assertEquals(WindowArchiveUpdate(nextAdjustment = "1999-01-08"), update)
    }

    @Test
    fun `an invalid archive candidate produces no write`() {
        assertNull(
            resolveWindowArchiveUpdate(
                candidateRaw = "not-a-date",
                today = "1998-12-31",
                currentNextRaw = "1998-12-24",
                currentPrevRaw = null,
            ),
        )
    }

    @Test
    fun `an expired effective day outside the authoritative grid is not written to prev`() {
        // An older build may have archived an effective date (window + 1) instead of a window day. The grid guard rejects it;
        // without the guard the stale value pins W1 to a date the library never seeded.
        assertNull(
            resolveWindowArchiveUpdate(
                candidateRaw = "1998-12-25",
                today = "1998-12-31",
                currentNextRaw = "1998-12-24",
                currentPrevRaw = null,
                authoritativeWindows = setOf("1998-12-10", "1998-12-24"),
            ),
        )
    }

    @Test
    fun `a future candidate does not promote a non-grid previous next into prev`() {
        val update = resolveWindowArchiveUpdate(
            candidateRaw = "1999-01-08",
            today = "1998-12-31",
            currentNextRaw = "1998-12-25",
            currentPrevRaw = "1998-12-10",
            authoritativeWindows = setOf("1998-12-10", "1999-01-08"),
        )
        assertEquals(WindowArchiveUpdate(nextAdjustment = "1999-01-08"), update)
    }

    @Test
    fun `a candidate on the authoritative grid still updates prev`() {
        val update = resolveWindowArchiveUpdate(
            candidateRaw = "1998-12-24",
            today = "1998-12-31",
            currentNextRaw = "1998-12-24",
            currentPrevRaw = "1998-12-10",
            authoritativeWindows = setOf("1998-12-10", "1998-12-24"),
        )
        assertEquals(WindowArchiveUpdate(prevAdjustment = "1998-12-24"), update)
    }

    @Test
    fun `known window dates are normalized filtered deduplicated and sorted`() {
        val dates = mergeKnownWindowDates(
            annualDates = listOf("1999-01-08", "bad-date", "1998-12-24", "1998-12-24"),
            archivedNextRaw = "1999/01/08",
        )
        assertEquals(listOf("1998-12-24", "1999-01-08"), dates)
    }
}
