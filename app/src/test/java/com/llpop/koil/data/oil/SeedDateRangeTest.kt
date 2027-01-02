package com.llpop.koil.data.oil

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Seeding date range: a fresh province (empty library) accepts prior-year points down to the alignment calendar's earliest
 * past window as the opening held-price basis, while an already-populated province keeps the current-year-only basis.
 * Future points are always rejected.
 */
class SeedDateRangeTest {

    private companion object {
        const val TODAY = "2027-01-01"
        const val YEAR_START = "2027-01-01"
        /** Earliest past window of the alignment calendar right after New Year: sits in the prior year. */
        const val RANGE_START = "2026-01-06"
        const val PRIOR_YEAR_POINT = "2026-12-25"
        const val CURRENT_YEAR_POINT = "2027-01-01"
        const val FUTURE_POINT = "2027-01-08"
    }

    @Test
    fun freshProvince_acceptsLastYearOpeningPoint() {
        assertTrue(inSeedDateRange(PRIOR_YEAR_POINT, TODAY, YEAR_START, RANGE_START, isFreshProvince = true))
    }

    @Test
    fun freshProvince_acceptsCurrentYearPoint() {
        assertTrue(inSeedDateRange(CURRENT_YEAR_POINT, TODAY, YEAR_START, RANGE_START, isFreshProvince = true))
    }

    @Test
    fun freshProvince_rejectsFuturePoint() {
        assertFalse(inSeedDateRange(FUTURE_POINT, TODAY, YEAR_START, RANGE_START, isFreshProvince = true))
    }

    @Test
    fun freshProvince_acceptsPointOnTheRangeStartWindow() {
        assertTrue(inSeedDateRange(RANGE_START, TODAY, YEAR_START, RANGE_START, isFreshProvince = true))
    }

    @Test
    fun freshProvince_rejectsPointBeforeTheRangeStartWindow() {
        // the calendar has no window at or before that date, so the point would not snap to any authoritative window
        assertFalse(inSeedDateRange("2025-12-31", TODAY, YEAR_START, RANGE_START, isFreshProvince = true))
    }

    @Test
    fun populatedProvince_dropsLastYearPoint() {
        assertFalse(inSeedDateRange(PRIOR_YEAR_POINT, TODAY, YEAR_START, RANGE_START, isFreshProvince = false))
    }

    @Test
    fun populatedProvince_keepsCurrentYearPoint() {
        assertTrue(inSeedDateRange(CURRENT_YEAR_POINT, TODAY, YEAR_START, RANGE_START, isFreshProvince = false))
    }

    @Test
    fun populatedProvince_rejectsFuturePoint() {
        assertFalse(inSeedDateRange(FUTURE_POINT, TODAY, YEAR_START, RANGE_START, isFreshProvince = false))
    }

    @Test
    fun populatedProvince_ignoresAPriorYearRangeStart() {
        // the alignment calendar's range start is a fresh-province bound only; an established province starts at the year
        assertFalse(inSeedDateRange("2026-06-15", TODAY, YEAR_START, RANGE_START, isFreshProvince = false))
    }

    @Test
    fun freshProvince_doesNotShrinkBelowYearStartWhenTheCalendarIsInTheCurrentYear() {
        // mid-year the earliest past window lies inside the current year; the fresh bound must not cut off points before it
        assertTrue(inSeedDateRange("2027-01-02", "2027-06-15", "2027-01-01", "2027-01-06", isFreshProvince = true))
    }

    @Test
    fun coverageWindows_keepOnlyTheCurrentPolicyYear() {
        val alignment = listOf("2026-12-25", "2027-01-08", "2027-01-22")
        assertEquals(listOf("2027-01-08", "2027-01-22"), seedingCoverageWindows(alignment, "2027-01-01"))
    }

    @Test
    fun openingProvince_emptyLibraryAcceptsLastYearOpening() {
        assertTrue(isOpeningProvince(emptyList()))
    }

    @Test
    fun openingProvince_onlyCurrentRoundOneEffectiveDateIsStillOpening() {
        // The live check wrote one round across four grades: one effective date, several rows — still an opening province.
        assertTrue(isOpeningProvince(listOf("2026-12-25", "2026-12-25", "2026-12-25", "2026-12-25")))
    }

    @Test
    fun openingProvince_severalRoundsIsPopulated() {
        assertFalse(isOpeningProvince(listOf("2026-11-13", "2026-12-25")))
    }

    @Test
    fun openingProvince_duplicateSameDateCountedAsOne() {
        assertTrue(isOpeningProvince(listOf("2026-12-25", "2026-12-25")))
    }
}
