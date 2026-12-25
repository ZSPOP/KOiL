package com.llpop.koil

import com.llpop.koil.widget.widgetPriceText
import com.llpop.koil.widget.widgetTotalText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The fallback for the widget's two numbers: with no number the value is null, and the UI shows the "not recorded yet" placeholder.
 * If it slipped to "¥0.00", what the user sees on the home screen would not match what they recorded, and they would think data was lost.
 */
class WidgetTextTest {

    @Test
    fun `this month's total formats normally`() {
        assertEquals("¥1,234.50", widgetTotalText(1234.5))
        assertEquals("¥380.00", widgetTotalText(380.0))
    }

    @Test
    fun `a zero or negative monthly total does not count as a value`() {
        assertNull(widgetTotalText(0.0))
        assertNull(widgetTotalText(-12.0))
    }

    @Test
    fun `a missing monthly total is null`() {
        assertNull(widgetTotalText(null))
    }

    @Test
    fun `the price keeps two decimals`() {
        assertEquals("92# ¥7.86", widgetPriceText(7.856))
        assertEquals("92# ¥6.50", widgetPriceText(6.5))
    }

    @Test
    fun `a missing or invalid price is null`() {
        assertNull(widgetPriceText(null))
        assertNull(widgetPriceText(0.0))
        assertNull(widgetPriceText(Double.NaN))
    }
}
