package com.llpop.koil.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.llpop.koil.ui.component.KOiLSegmentedTabRow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The one shared segmented control (overview range filter, grade switch, import-preview tabs), exercised on a device.
 *
 * The same cases run under Robolectric in `src/test`, but there the glass track falls back to the plain veil path and
 * touch goes through its own dispatch. Here the real material, the real measure pass and real input run, which is what
 * catches "the indicator draws over the label so the tap lands on the wrong segment".
 */
@RunWith(AndroidJUnit4::class)
class SegmentedTabRowDeviceTest {

    @get:Rule
    val rule = createComposeRule()

    private val tabs = listOf("First", "Second", "Third")

    @Test
    fun everySegmentIsRendered() {
        rule.hostMiuix { KOiLSegmentedTabRow(tabs = tabs, selectedIndex = 0, onSelect = {}) }
        rule.waitForIdle()

        tabs.forEach { rule.onNodeWithText(it).assertIsDisplayed() }
    }

    /** Tapping an unselected segment must report its own index, not "one switch happened". */
    @Test
    fun tappingUnselectedSegmentReportsItsIndex() {
        val picked = mutableListOf<Int>()
        rule.hostMiuix { KOiLSegmentedTabRow(tabs = tabs, selectedIndex = 0, onSelect = { picked += it }) }
        rule.waitForIdle()

        rule.onNodeWithText("Third").performClick()

        rule.runOnIdle { assertEquals("the third segment should report index 2", listOf(2), picked) }
    }
}
