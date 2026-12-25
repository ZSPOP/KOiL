package com.llpop.koil.domain.logic

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs

/**
 * Number display normalization (one global policy):
 * - amounts (amount due / amount paid / discount / cost per km / totals): formatMoney — always 2 decimals (cents made explicit)
 * - measures (fuel price / consumption / fuel volume / unit price): formatMeasure — at most 2 decimals, trailing zeros trimmed, integers without a decimal point
 * - percentages (anomaly deviation etc.): formatPct — at most 1 decimal, trailing zeros trimmed, integers without a decimal point
 *
 * Implementation notes:
 * ① `BigDecimal(double)` takes the exact binary value, so 2.675 → 2.67499999… → rounds to 2.67 (the user-visible "one cent short"),
 *    so `BigDecimal.valueOf` (i.e. Double.toString's decimal semantics) is used everywhere, matching what the user computes by hand;
 * ② `-0.0001` rounds to -0.00, showing a "negative zero" in the UI, so zero values are normalized to positive zero;
 * ③ NaN / ±Infinity (division by zero, dirty upstream data) make the `BigDecimal` constructor throw NumberFormatException,
 *    and every call site sits on a UI drawing or CSV export path (= crash), so the placeholder `--` is returned instead.
 */
object NumberFormat {

    /** Placeholder for non-finite values (matches the "--" empty state on every page, keeping NaN/∞ from being shown as a number) */
    const val PLACEHOLDER = "--"

    /** Amount: always 2 decimals */
    fun money(v: Double): String = fixed(v, 2)

    /**
     * Amount with thousands separators and always 2 decimals: used for large totals (1240 → 1,240.00).
     * The only difference from [money] is the thousands separator in the integer part — amounts of four digits or more are easy to misread digit by digit in a two-column layout,
     * while the decimal rules are identical (cents explicit, rounded half-up to the cent).
     */
    fun moneyGrouped(v: Double): String {
        if (!v.isFinite()) return PLACEHOLDER
        val bd = BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP)
        val negative = bd.signum() < 0
        val abs = bd.abs()
        val intPart = abs.toBigInteger().toString()
        val frac = abs.subtract(BigDecimal(abs.toBigInteger()))
            .movePointRight(2).toBigInteger().toString().padStart(2, '0')
        val sb = StringBuilder(intPart.length + intPart.length / 3 + 4)
        intPart.forEachIndexed { i, ch ->
            if (i > 0 && (intPart.length - i) % 3 == 0) sb.append(',')
            sb.append(ch)
        }
        if (negative) sb.insert(0, '-')
        return "$sb.$frac"
    }

    /** Measure: at most 2 decimals, trailing zeros trimmed, integers without a decimal point (7.00 → 7, 7.50 → 7.5, 7.856 → 7.86) */
    fun measure(v: Double): String = trimmed(v, 2)

    /**
     * Sign after normalization by the **display policy** (rounded half-up to the cent): >0 up, <0 down, 0 treated as unchanged.
     *
     * Judgements such as "should a change be shown" must go through here, not through scattered `abs(x) >= 0.005`:
     * the former uses the same rounding the user's eyes see (half a cent → 0.01 rather than vanishing),
     * the latter is duplicated in several places and the policies will drift apart. Non-finite values count as 0, from the same source as [PLACEHOLDER].
     */
    fun signumAtDisplay(v: Double): Int = scaled(v, 2)?.signum() ?: 0

    /** Whether it is zero under the display policy (= no up/down or saved/overspent indicator should be shown). */
    fun isZeroAtDisplay(v: Double): Boolean = signumAtDisplay(v) == 0

    /** Fixed at the hundredth (2 decimals, trailing zeros kept): for measures inside cards that need digit alignment (consumption 5.80, fuel price 8.10) */
    fun fixedAtHundredth(v: Double): String = fixed(v, 2)

    /**
     * Decimal rounding to the hundredth (2 decimals), **as a return value**: used before derived values (consumption, cost per km, unit price) are persisted or put into structures.
     *
     * It shares one rounding policy with [fixedAtHundredth] / [money] (`BigDecimal.valueOf`'s decimal semantics + HALF_UP),
     * instead of rounding once with floating point `floor(x+0.5)` and then a second time in the display layer with HALF_UP — the two policies
     * diverge at half-cent boundaries: `1.005` floating-point style gives 1.00 (`1.005*100 = 100.4999…`, the half cent is swallowed),
     * `-0.005` floating-point style gives 0.00 (rounds toward zero), while the user's mental arithmetic and the change judgement both follow 1.01 / -0.01.
     * If the calculation layer rounds wrongly first, the display layer cannot repair it afterwards.
     *
     * Non-finite values pass through unchanged (an upstream NaN must not silently become 0); zero is normalized to positive zero so -0.00 never reaches downstream.
     */
    fun roundToHundredth(v: Double): Double = scaled(v, 2)?.toDouble() ?: v

    /**
     * Strict paid-over-payable judgement using the same cent precision shown in the UI.
     *
     * Unit price × volume can produce a sub-cent remainder (for example 36.69 L × 8.04 = 294.9876) while both fields
     * display 294.99. Comparing raw doubles would block two amounts the user sees as equal. A real one-cent excess
     * still remains after cent rounding.
     */
    fun isPaidOverPayableAtDisplay(paid: Double, payable: Double): Boolean =
        roundToHundredth(paid) > roundToHundredth(payable)

    /** Discount derived from displayed cent amounts; never returns a negative discount for a sub-cent remainder. */
    fun discountAtDisplay(payable: Double, paid: Double): Double {
        val discount = roundToHundredth(payable) - roundToHundredth(paid)
        return if (discount > 0.0) discount else 0.0
    }

    /** Percentage: at most 1 decimal, trailing zeros trimmed, integers without a decimal point (20.0 → 20, 20.55 → 20.6) */
    fun pct(v: Double): String = trimmed(v, 1)

    /**
     * Large values (total mileage / total fuel / integer amounts): rounded to an integer with thousands separators (10992 → 10,992)
     * Used by the 21sp numbers in the summary area, keeping five-digit values from filling the cell and resisting quick reading
     */
    fun grouped(v: Double): String {
        if (!v.isFinite()) return PLACEHOLDER
        val digits = BigDecimal.valueOf(abs(v)).setScale(0, RoundingMode.HALF_UP).toBigInteger().toString()
        val sb = StringBuilder(digits.length + digits.length / 3)
        digits.forEachIndexed { i, ch ->
            if (i > 0 && (digits.length - i) % 3 == 0) sb.append(',')
            sb.append(ch)
        }
        return if (v < 0) "-$sb" else sb.toString()
    }

    private fun fixed(v: Double, scale: Int): String =
        scaled(v, scale)?.toPlainString() ?: PLACEHOLDER

    private fun trimmed(v: Double, scale: Int): String {
        val bd = scaled(v, scale) ?: return PLACEHOLDER
        val s = bd.stripTrailingZeros()
        return if (s.scale() <= 0) s.toBigInteger().toString() else s.toPlainString()
    }

    /** Decimal rounding to `scale` places; non-finite values return null; zero is normalized to positive zero (no "-0.00") */
    private fun scaled(v: Double, scale: Int): BigDecimal? {
        if (!v.isFinite()) return null
        val bd = BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP)
        return if (bd.signum() == 0) bd.abs() else bd
    }
}
