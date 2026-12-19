package com.llpop.koil.ui

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.R
import com.llpop.koil.ui.component.KOiLDateField
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Date field: shared by backfill / edit / home entry, switching between the "pickable" and "read-only" forms by whether `onDateSelected` is null.
 *
 * This branch is the most fragile part of the refactor — a field given a callback that will not open, or a read-only field that turns out tappable;
 * manual testing only reveals it page by page, so the relation "callback → tappability" and "tapping a date → the value returned" is pinned.
 *
 * Note: `clickable(enabled = false)` still attaches the OnClick action, the node is merely disabled,
 * so the assertion here must count "enabled, clickable nodes" rather than "is there an OnClick".
 *
 * Host note: the calendar panel goes through `GlassPopupOverlay` → `PopupLayout(renderInRootScaffold = true)`,
 * which needs a miuix root `Scaffold` as mount host. With only `MiuixTheme` the panel does not render at all (measured: not a single node
 * in the semantics tree), so cases involving the panel always wrap in `MiuixTheme { Scaffold { ... } }`.
 *
 * The "Today" shortcut button only moves the selection (`selected = today`); the value is returned by tapping a date cell,
 * so callback cases tap cells, not that button.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class, qualifiers = "w411dp-h891dp")
class KOiLDateFieldTest {

    @get:Rule
    val rule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val label = context.getString(R.string.koil_add_date)
    private val todayLabel = context.getString(R.string.koil_cal_today)
    private val date = "2026-11-27"

    private fun host(content: @Composable () -> Unit) {
        rule.setContent {
            MiuixTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { _ ->
                    content()
                }
            }
        }
    }

    /** Read-only form (home entry): the date renders as usual, but there are no "enabled, clickable nodes" */
    @Test
    fun readOnlyFieldCannotBeClicked() {
        rule.setContent {
            MiuixTheme {
                KOiLDateField(date = date, onDateSelected = null)
            }
        }
        rule.waitForIdle()

        rule.onNodeWithText(label).assertIsDisplayed()
        rule.onNodeWithText(date).assertIsDisplayed()
        rule.onAllNodes(hasClickAction() and isEnabled()).assertCountEquals(0)
    }

    /** Pickable form (backfill/edit): the field must expose exactly one clickable node, or the user cannot open the calendar */
    @Test
    fun editableFieldIsClickable() {
        rule.setContent {
            MiuixTheme {
                KOiLDateField(date = date, onDateSelected = {})
            }
        }
        rule.waitForIdle()

        rule.onNodeWithText(date).assertIsDisplayed()
        rule.onAllNodes(hasClickAction() and isEnabled()).assertCountEquals(1)
    }

    /** Tapping the field → the calendar panel really mounts (an anchored overlay, outside the field but in the same semantics tree) */
    @Test
    fun clickingFieldOpensCalendar() {
        var picked: String? = null
        host { KOiLDateField(date = date, onDateSelected = { picked = it }) }
        rule.waitForIdle()

        rule.onNodeWithText(date).performClick()
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()

        rule.onNodeWithText(todayLabel).assertIsDisplayed()
        rule.runOnIdle { assertEquals("merely opening the panel should not return a date", null, picked) }
    }

    /** Picking a day: the returned format must be yyyy-MM-dd, and the panel then collapses (it must not stay on screen swallowing taps) */
    @Test
    fun pickingDayReportsThatDateAndClosesCalendar() {
        val picked = mutableListOf<String>()
        host { KOiLDateField(date = date, onDateSelected = { picked += it }) }
        rule.waitForIdle()

        rule.onNodeWithText(date).performClick()
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()

        // in the November grid 10–25 belong to this month only, so they never collide with the greyed trailing/leading numbers
        rule.onNodeWithText("15").performClick()
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()

        rule.runOnIdle { assertEquals("tapping the 15th should return that date", listOf("2026-11-15"), picked) }
        rule.onAllNodes(hasClickAction() and isEnabled()).assertCountEquals(1)
    }
}
