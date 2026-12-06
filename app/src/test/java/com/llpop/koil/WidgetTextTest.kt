package com.llpop.koil

import com.llpop.koil.widget.widgetPriceText
import com.llpop.koil.widget.widgetTotalText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 小组件两处数字的兜底：没有数一律 null，界面再显示「还没记」占位。
 * 若漏成「¥0.00」，用户在桌面看到的和自己记得的对不上，会以为数据丢了。
 */
class WidgetTextTest {

    @Test
    fun `本月合计正常格式化`() {
        assertEquals("¥1,234.50", widgetTotalText(1234.5))
        assertEquals("¥380.00", widgetTotalText(380.0))
    }

    @Test
    fun `本月合计为 0 或负不当成有数`() {
        assertNull(widgetTotalText(0.0))
        assertNull(widgetTotalText(-12.0))
    }

    @Test
    fun `本月合计缺失为 null`() {
        assertNull(widgetTotalText(null))
    }

    @Test
    fun `价格两位小数`() {
        assertEquals("92# ¥7.86", widgetPriceText(7.856))
        assertEquals("92# ¥6.50", widgetPriceText(6.5))
    }

    @Test
    fun `价格缺失或非法为 null`() {
        assertNull(widgetPriceText(null))
        assertNull(widgetPriceText(0.0))
        assertNull(widgetPriceText(Double.NaN))
    }
}
