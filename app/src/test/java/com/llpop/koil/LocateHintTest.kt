package com.llpop.koil

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.oil.Provinces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The location success hint must show a province display name, never the storage code.
 *
 * The view model hands `locateMessage` the code (`GD`); the UI resolves it through [Provinces.labelRes] and formats
 * `koil_home_locate_switched`. Formatting the raw code produced "Switched to GD" in every language, which reads like a
 * debug value rather than a province.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class LocateHintTest {

    private fun hint(code: String): String {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return context.getString(R.string.koil_home_locate_switched, context.getString(Provinces.labelRes(code)))
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun `simplified Chinese hint spells out the province name`() {
        assertEquals("\u5DF2\u5207\u6362\u5230\u5E7F\u4E1C", hint("GD"))
    }

    @Test
    @Config(qualifiers = "zh-rTW")
    fun `traditional Chinese hint spells out the province name`() {
        assertEquals("\u5DF2\u5207\u63DB\u5230\u5EE3\u6771", hint("GD"))
    }

    @Test
    @Config(qualifiers = "en")
    fun `English hint spells out the province name`() {
        assertEquals("Switched to Guangdong", hint("GD"))
    }

    @Test
    @Config(qualifiers = "en")
    fun `no hint leaks the storage code`() {
        Provinces.ALL.forEach { code ->
            val text = hint(code)
            assertFalse("hint for $code leaks the raw code: $text", text.contains(code))
        }
    }
}
