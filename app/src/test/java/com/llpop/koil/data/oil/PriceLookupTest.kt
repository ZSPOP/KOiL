package com.llpop.koil.data.oil

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The price-lookup basis: the UI card, the amount due and the deviation check share one oil-grade mapping.
 * An unknown grade must fall back to 92#, otherwise "the UI computes by 92# while the check looks up the raw string and finds nothing" diverges.
 */
class PriceLookupTest {

    @Test
    fun gradeCode_mapsKnownGrades() {
        assertEquals("92", PriceLookup.gradeCode("92"))
        assertEquals("95", PriceLookup.gradeCode("95"))
        assertEquals("98", PriceLookup.gradeCode("98"))
        assertEquals("0", PriceLookup.gradeCode("0"))
    }

    @Test
    fun gradeCodeOrNull_onlyAcceptsKnownGrades() {
        assertEquals("92", PriceLookup.gradeCodeOrNull("92"))
        assertEquals("0", PriceLookup.gradeCodeOrNull("0"))
        assertEquals(null, PriceLookup.gradeCodeOrNull(""))
        assertEquals(null, PriceLookup.gradeCodeOrNull("95#"))
        assertEquals(null, PriceLookup.gradeCodeOrNull("unknown"))
    }

    @Test
    fun gradeCode_fallsBackTo92_forUnknownGrade() {
        assertEquals(PriceLookup.DEFAULT_GRADE, PriceLookup.gradeCode(""))
        assertEquals(PriceLookup.DEFAULT_GRADE, PriceLookup.gradeCode("92#"))
        assertEquals(PriceLookup.DEFAULT_GRADE, PriceLookup.gradeCode("biodiesel"))
    }
}
