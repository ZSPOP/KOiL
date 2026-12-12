package com.llpop.koil

import com.llpop.koil.domain.logic.NumberFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 计算层 2 位舍入（[NumberFormat.round2]）与显示口径同源。
 *
 * 这一组用例守的是「半分边界不许分叉」：旧实现用 `Math.round(x*100)/100`，
 * 在 1.005 这类十进制半分上会被浮点下偏吞掉一分，在负半分上方向还反着来。
 */
class NumberFormatRoundTest {

    @Test
    fun halfCentRoundsAwayFromZeroLikeDisplay() {
        // 1.005*100 在 IEEE754 下是 100.4999…，浮点式会吞成 1.00；十进制语义应进到 1.01
        assertEquals(1.01, NumberFormat.round2(1.005), 0.0)
        assertEquals(2.68, NumberFormat.round2(2.675), 0.0)
        assertEquals(8.05, NumberFormat.round2(8.045), 0.0)
    }

    @Test
    fun negativeHalfCentRoundsAwayFromZero() {
        // 旧实现 floor(x+0.5) 对负数是朝零舍：-0.005 → 0.00；口径要求远离零
        assertEquals(-0.01, NumberFormat.round2(-0.005), 0.0)
        assertEquals(-1.01, NumberFormat.round2(-1.005), 0.0)
        assertEquals(-2.68, NumberFormat.round2(-2.675), 0.0)
    }

    @Test
    fun belowHalfCentDrops() {
        assertEquals(0.0, NumberFormat.round2(0.004), 0.0)
        assertEquals(0.0, NumberFormat.round2(-0.004), 0.0)
    }

    @Test
    fun ordinaryValuesTrimToTwoDecimals() {
        assertEquals(7.86, NumberFormat.round2(7.856), 0.0)
        assertEquals(8.1, NumberFormat.round2(8.10), 0.0)
        assertEquals(12.34, NumberFormat.round2(12.3449), 0.0)
        assertEquals(3.0, NumberFormat.round2(2.999), 0.0)
    }

    @Test
    fun zeroIsNormalizedToPositiveZero() {
        // 避免 -0.0 流到下游，被拼接成 "-0.00"
        assertEquals(0.0, NumberFormat.round2(-0.0), 0.0)
        assertEquals(0.0, NumberFormat.round2(0.0), 0.0)
    }

    @Test
    fun tinyNegativeRoundsToPositiveZeroNotNegativeZero() {
        // -0.0001 舍成 -0.00 是 BigDecimal 的合法结果，但落成 Double 就是 -0.0；
        // 它会让 1/x 变 -Infinity、拼接出 "-0.00"。必须归一到正零（bits 全 0）。
        // JUnit 的 assertEquals(0.0, x, 0.0) 分不出 ±0.0，所以这里按原始位判。
        listOf(-0.0001, -0.0049, -0.001, -0.0).forEach { v ->
            val r = NumberFormat.round2(v)
            assertEquals("round2($v) 应是正零", 0L, java.lang.Double.doubleToRawLongBits(r))
        }
        // 对照：上一个数量级就不是零了，别把整段都压平
        assertEquals(-0.01, NumberFormat.round2(-0.005), 0.0)
    }

    @Test
    fun nonFinitePassesThrough() {
        // 上游脏数据（除零）不该被静默变成 0，保持 NaN/∞ 让下游占位符接管
        val nan = NumberFormat.round2(Double.NaN)
        assertTrue("NaN 应原样透传", nan.isNaN())
        assertEquals(Double.POSITIVE_INFINITY, NumberFormat.round2(Double.POSITIVE_INFINITY), 0.0)
        assertEquals(Double.NEGATIVE_INFINITY, NumberFormat.round2(Double.NEGATIVE_INFINITY), 0.0)
    }
}
