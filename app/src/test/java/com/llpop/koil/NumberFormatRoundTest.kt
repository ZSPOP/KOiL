package com.llpop.koil

import com.llpop.koil.domain.logic.NumberFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Computation-layer two-decimal rounding ([NumberFormat.roundToHundredth]) shares its basis with the display.
 *
 * This group guards "no fork at the half-cent boundary": the old implementation used `Math.round(x*100)/100`,
 * which swallows a cent on decimal half-cents like 1.005 because the float rounds down, and goes the wrong way on negative half-cents.
 */
class NumberFormatRoundTest {

    @Test
    fun halfCentRoundsAwayFromZeroLikeDisplay() {
        // 1.005*100 is 100.4999… under IEEE754, so the float form swallows it to 1.00; decimal semantics should reach 1.01
        assertEquals(1.01, NumberFormat.roundToHundredth(1.005), 0.0)
        assertEquals(2.68, NumberFormat.roundToHundredth(2.675), 0.0)
        assertEquals(8.05, NumberFormat.roundToHundredth(8.045), 0.0)
    }

    @Test
    fun negativeHalfCentRoundsAwayFromZero() {
        // the old floor(x+0.5) rounds negatives towards zero: -0.005 → 0.00; the basis requires away from zero
        assertEquals(-0.01, NumberFormat.roundToHundredth(-0.005), 0.0)
        assertEquals(-1.01, NumberFormat.roundToHundredth(-1.005), 0.0)
        assertEquals(-2.68, NumberFormat.roundToHundredth(-2.675), 0.0)
    }

    @Test
    fun belowHalfCentDrops() {
        assertEquals(0.0, NumberFormat.roundToHundredth(0.004), 0.0)
        assertEquals(0.0, NumberFormat.roundToHundredth(-0.004), 0.0)
    }

    @Test
    fun ordinaryValuesTrimToTwoDecimals() {
        assertEquals(7.86, NumberFormat.roundToHundredth(7.856), 0.0)
        assertEquals(8.1, NumberFormat.roundToHundredth(8.10), 0.0)
        assertEquals(12.34, NumberFormat.roundToHundredth(12.3449), 0.0)
        assertEquals(3.0, NumberFormat.roundToHundredth(2.999), 0.0)
    }

    @Test
    fun zeroIsNormalizedToPositiveZero() {
        // keep -0.0 from flowing downstream where it would be concatenated as "-0.00"
        assertEquals(0.0, NumberFormat.roundToHundredth(-0.0), 0.0)
        assertEquals(0.0, NumberFormat.roundToHundredth(0.0), 0.0)
    }

    @Test
    fun tinyNegativeRoundsToPositiveZeroNotNegativeZero() {
        // rounding -0.0001 to -0.00 is a legal BigDecimal result, but as a Double it is -0.0;
        // it turns 1/x into -Infinity and concatenates "-0.00". It must be normalized to positive zero (all bits 0).
        // JUnit's assertEquals(0.0, x, 0.0) cannot tell ±0.0 apart, so the raw bits are compared here.
        listOf(-0.0001, -0.0049, -0.001, -0.0).forEach { v ->
            val r = NumberFormat.roundToHundredth(v)
            assertEquals("roundToHundredth($v) should be positive zero", 0L, java.lang.Double.doubleToRawLongBits(r))
        }
        // control: one order of magnitude up it is no longer zero, so the whole range is not flattened
        assertEquals(-0.01, NumberFormat.roundToHundredth(-0.005), 0.0)
    }

    @Test
    fun subCentPayableRemainderDoesNotFlagEqualDisplayedAmount() {
        val payable = 36.69 * 8.04

        assertEquals(294.99, NumberFormat.roundToHundredth(payable), 0.0)
        assertFalse(NumberFormat.isPaidOverPayableAtDisplay(294.99, payable))
        assertEquals(0.0, NumberFormat.discountAtDisplay(payable, 294.99), 0.0)
    }

    @Test
    fun oneCentExcessStillBlocksAtDisplayPrecision() {
        val payable = 36.69 * 8.04

        assertTrue(NumberFormat.isPaidOverPayableAtDisplay(295.00, payable))
        assertFalse(NumberFormat.isPaidOverPayableAtDisplay(294.99, payable))
    }

    @Test
    fun discountUsesDisplayedCents() {
        assertEquals(5.01, NumberFormat.discountAtDisplay(300.00, 294.99), 1e-9)
        assertEquals(0.0, NumberFormat.discountAtDisplay(294.9876, 294.99), 0.0)
    }

    @Test
    fun nonFinitePassesThrough() {
        // dirty upstream data (division by zero) must not silently become 0; NaN/∞ are kept for the downstream placeholder to handle
        val nan = NumberFormat.roundToHundredth(Double.NaN)
        assertTrue("NaN should pass through as-is", nan.isNaN())
        assertEquals(Double.POSITIVE_INFINITY, NumberFormat.roundToHundredth(Double.POSITIVE_INFINITY), 0.0)
        assertEquals(Double.NEGATIVE_INFINITY, NumberFormat.roundToHundredth(Double.NEGATIVE_INFINITY), 0.0)
    }
}
