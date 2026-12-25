package com.llpop.koil.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.llpop.koil.ui.component.KOiLSegmentedTabRow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Layer two: the app's only segmented control (used by the overview range filter, the grade switch and the import-preview category tabs).
 *
 * It is tested because several places share it: one interface change (parameter order, callback semantics) breaks three at once,
 * and the break is often quiet — labels still there, taps doing nothing — taking three pages of manual testing to find.
 *
 * Material and animation are deliberately untouched: the glass track necessarily falls back to the veil path under Robolectric,
 * so asserting "it looks like glass" would only manufacture fake coverage. Only the parameter-to-behaviour mapping is pinned.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class, qualifiers = "w411dp-h891dp")
class KOiLSegmentedTabRowTest {

    @get:Rule
    val rule = createComposeRule()

    private val tabs = listOf("A", "B", "C")

    @Test
    fun everyTabLabelIsRendered() {
        rule.setContent {
            MiuixTheme {
                KOiLSegmentedTabRow(tabs = tabs, selectedIndex = 0, onSelect = {})
            }
        }
        rule.waitForIdle()

        tabs.forEach { label ->
            rule.onNodeWithText(label).assertIsDisplayed()
        }
    }

    /** Tapping an unselected item must report its original index in the list, not "how many switches happened" */
    @Test
    fun clickingUnselectedTabReportsItsOwnIndex() {
        val picked = mutableListOf<Int>()
        rule.setContent {
            MiuixTheme {
                KOiLSegmentedTabRow(tabs = tabs, selectedIndex = 0, onSelect = { picked += it })
            }
        }
        rule.waitForIdle()

        rule.onNodeWithText("C").performClick()

        rule.runOnIdle {
            assertEquals("tapping the third tab should report index 2", listOf(2), picked)
        }
    }

    /** Callback-driven state: writing selectedIndex back after a tap switches the selected item and does not crash */
    @Test
    fun selectionFollowsUiState() {
        var selected by mutableIntStateOf(0)
        rule.setContent {
            MiuixTheme {
                KOiLSegmentedTabRow(
                    tabs = tabs,
                    selectedIndex = selected,
                    onSelect = { selected = it },
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithText("B").performClick()
        rule.waitForIdle()

        rule.runOnIdle {
            assertEquals("after tapping B the controlled state should be 1", 1, selected)
        }

        // tapping A again: verifies the state follows both ways rather than only honouring the first tap
        rule.onNodeWithText("A").performClick()
        rule.waitForIdle()
        rule.runOnIdle {
            assertEquals("after tapping A again the controlled state should return to 0", 0, selected)
        }
    }

    /** An empty list is a real case (the range filter with no selectable values yet): the component returns early — no crash, no label nodes */
    @Test
    fun emptyTabsComposesWithoutCrash() {
        rule.setContent {
            MiuixTheme {
                KOiLSegmentedTabRow(tabs = emptyList(), selectedIndex = 0, onSelect = {})
            }
        }
        rule.waitForIdle()

        rule.onAllNodesWithText("A").assertCountEquals(0)
    }
}
