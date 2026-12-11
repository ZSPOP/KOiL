package com.llpop.koil

import com.llpop.koil.domain.logic.NumberFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 显示口径判零/判符号：与「四舍五入到分」同源，替代各处 abs(x) >= 0.005。 */
class NumberFormatSignumTest {

    @Test
    fun halfCentRoundsUpToOneCent() {
        // 半分在显示口径里是 ¥0.01，所以符号必须是 ±1，不能被当成 0 吞掉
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
        // 8.93 - 8.92 在 IEEE754 下是 0.009999999999999787，显示是 ¥0.01
        val down = 8.93 - 8.92
        assertEquals(1, NumberFormat.signumAtDisplay(down))
        // 8.92 - 8.91 = 0.010000000000000675
        assertEquals(1, NumberFormat.signumAtDisplay(8.92 - 8.91))
        // 同一值相减精确为 0，不残留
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
