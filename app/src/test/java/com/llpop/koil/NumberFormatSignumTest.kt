package com.llpop.koil

import com.llpop.koil.domain.logic.NumberFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Display-basis zero test / sign test: the same basis as "round to the cent", replacing the abs(x) >= 0.005 scattered around. */
class NumberFormatSignumTest {

    @Test
    fun halfCentRoundsUpToOneCent() {
        // a half-cent is ¥0.01 on the display basis, so the sign must be ±1 and must not be swallowed as 0
        assertEquals(1, NumberFormat.signumAtDisplay(0.005))
        assertEquals(-1, NumberFormat.signumAtDisplay(-0.005))
        assertFalse(NumberFormat.isZeroAtDisplay(0.005))
        assertFalse(NumberFormat.isZeroAtDisplay(-0.005))
    }

    @Test
    fun belowHalfCentIsZero() {
        assertEquals(0, NumberFormat.signumAtDisplay(0.004))
        assertEquals(0, NumberFormat.signumAtDisplay(-0.0049))
        assertEquals(0, NumberFormat.signumAtDisplay(0.0))
        assertTrue(NumberFormat.isZeroAtDisplay(0.004))
    }

    @Test
    fun doubleSubtractionResidueStillReadsOneCent() {
        // 8.93 - 8.92 is 0.009999999999999787 under IEEE754, displayed as ¥0.01
        val down = 8.93 - 8.92
        assertEquals(1, NumberFormat.signumAtDisplay(down))
        // 8.92 - 8.91 = 0.010000000000000675
        assertEquals(1, NumberFormat.signumAtDisplay(8.92 - 8.91))
        // subtracting the same value is exactly 0, with no residue
        assertEquals(0, NumberFormat.signumAtDisplay(8.91 - 8.91))
    }

    @Test
    fun nonFiniteCountsAsZero() {
        assertEquals(0, NumberFormat.signumAtDisplay(Double.NaN))
        assertEquals(0, NumberFormat.signumAtDisplay(Double.POSITIVE_INFINITY))
        assertTrue(NumberFormat.isZeroAtDisplay(Double.NaN))
    }

    @Test
    fun signMatchesMagnitudeBranch() {
        assertEquals(1, NumberFormat.signumAtDisplay(0.35))
        assertEquals(-1, NumberFormat.signumAtDisplay(-0.35))
        assertEquals(1, NumberFormat.signumAtDisplay(0.01))
        assertEquals(-1, NumberFormat.signumAtDisplay(-0.01))
    }
}
