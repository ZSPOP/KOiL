package com.llpop.koil

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.oil.FuelGrades
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The segmented tab row shows a shorthand (`92#`), never the full grade name.
 *
 * Four equal tabs on a 360dp screen hold about four glyphs; a full name (`92\u53F7\u6C7D\u6CB9`, `92\u7121\u925B\u6C7D\u6CB9`,
 * `92# gasoline`) was cut to "92..." in every locale. The shorthand keeps the tab legible and the grade unambiguous.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class GradeTabLabelTest {

    private fun tabLabel(code: String): String {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return context.getString(FuelGrades.tabLabelRes(code))
    }

    @Test
    fun `gasoline grades read as hash notation`() {
        assertEquals("92#", tabLabel(FuelGrades.GAS92))
        assertEquals("95#", tabLabel(FuelGrades.GAS95))
        assertEquals("98#", tabLabel(FuelGrades.GAS98))
        assertEquals("0#", tabLabel(FuelGrades.DIESEL0))
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun `simplified Chinese uses the same shorthand`() {
        assertEquals("92#", tabLabel(FuelGrades.GAS92))
        assertEquals("0#", tabLabel(FuelGrades.DIESEL0))
    }

    @Test
    @Config(qualifiers = "zh-rTW")
    fun `traditional Chinese uses the same shorthand`() {
        assertEquals("92#", tabLabel(FuelGrades.GAS92))
        assertEquals("0#", tabLabel(FuelGrades.DIESEL0))
    }

    @Test
    fun `no tab label is wide enough to be truncated`() {
        FuelGrades.ALL.forEach { code ->
            val text = tabLabel(code)
            assertTrue("tab label for $code is too wide: $text", text.length <= 3)
        }
    }

    @Test
    fun `tab resources stay distinct per grade`() {
        val ids = FuelGrades.ALL.map { FuelGrades.tabLabelRes(it) }
        assertEquals(ids.size, ids.distinct().size)
    }
}
