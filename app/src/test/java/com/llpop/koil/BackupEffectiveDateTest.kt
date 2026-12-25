package com.llpop.koil

import com.llpop.koil.ui.screen.settings.isValidEffectiveDate
import com.llpop.koil.ui.screen.settings.isValidPriceGrade
import com.llpop.koil.ui.screen.settings.isValidPriceValue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Validation of the price library's effective date in a backup: only a parseable ISO date passes. */
class BackupEffectiveDateTest {

    @Test
    fun acceptsIsoDate() {
        assertTrue(isValidEffectiveDate("1998-12-10"))
        assertTrue(isValidEffectiveDate("1996-02-29"))
    }

    @Test
    fun rejectsInvalidMonthOrDay() {
        assertFalse(isValidEffectiveDate("1998-13-10"))
        assertFalse(isValidEffectiveDate("1998-02-30"))
        assertFalse(isValidEffectiveDate("1997-02-29"))
    }

    @Test
    fun rejectsMalformed() {
        assertFalse(isValidEffectiveDate("1998-1-5"))
        assertFalse(isValidEffectiveDate("19981210"))
        assertFalse(isValidEffectiveDate(""))
        assertFalse(isValidEffectiveDate("unknown"))
    }
}

/** Validation of the price library's grade in a backup: the library stores Chinese labels, not keys like "92". */
class BackupPriceGradeTest {

    @Test
    fun acceptsStoredCodes() {
        // the library stores codes; legacy labels are normalised before this check
        listOf("92", "95", "98", "0").forEach {
            assertTrue(it, isValidPriceGrade(it))
        }
    }

    @Test
    fun rejectsUnknownGrades() {
        // a label or a made-up value in a price row means the file was hand-edited wrong
        listOf("92\u53F7\u6C7D\u6CB9", "gasoline", "", "92#").forEach {
            assertFalse(it, isValidPriceGrade(it))
        }
    }

    @Test
    fun rejectsJunk() {
        assertFalse(isValidPriceGrade(""))
        assertFalse(isValidPriceGrade("\u6C7D\u6CB9"))
        assertFalse(isValidPriceGrade("null"))
    }
}

/** Price range of the price library in a backup: 0 is a legal in-library form (the source has no price), negative and outlier values are still rejected. */
class BackupPriceValueTest {

    @Test
    fun acceptsZeroAndNormal() {
        assertTrue(isValidPriceValue(0.0))
        assertTrue(isValidPriceValue(6.31))
        assertTrue(isValidPriceValue(99.0))
    }

    @Test
    fun rejectsNegativeAndOutOfRange() {
        assertFalse(isValidPriceValue(-0.01))
        assertFalse(isValidPriceValue(-6.3))
        assertFalse(isValidPriceValue(99.5))
        assertFalse(isValidPriceValue(Double.NaN))
        assertFalse(isValidPriceValue(Double.POSITIVE_INFINITY))
    }
}
