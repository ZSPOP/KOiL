package com.llpop.koil.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.R
import com.llpop.koil.ui.component.FullTankCheckbox
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The "this tank is full (nozzle clicked)" marker inside the amount field: shared by the entry page, the edit sheet and
 * the back-entry sheet.
 *
 * It drives fuel-consumption settlement — a wrong checked value makes a full-to-full span count one stretch too many or
 * too few, while the control looks right either way: a classic silent bug. So three things are pinned here: the marker
 * is reachable by its description, the click reports the inverted value (not a constant), and the semantics state
 * follows checked. A fourth pin covers the spoken label: unchecked uses the library's indeterminate form, so the hint
 * must still say "not a full tank" rather than leaving the reader with a colour.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class, qualifiers = "w411dp-h891dp")
class FullTankCheckboxTest {

    @get:Rule
    val rule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val description = context.getString(R.string.koil_add_full_tank)
    private val onLabel = context.getString(R.string.koil_add_full_tank_on)
    private val offLabel = context.getString(R.string.koil_add_full_tank_off)

    @Test
    fun rendersWithDescription() {
        rule.setContent {
            MiuixTheme {
                FullTankCheckbox(checked = true, onCheckedChange = {})
            }
        }
        rule.waitForIdle()

        rule.onNodeWithContentDescription(description).assertIsDisplayed()
    }

    /** Tapping while unchecked must report true; tapping while checked must report false. A constant fails exactly this case. */
    @Test
    fun clickReportsInvertedValue() {
        var checked by mutableStateOf(false)
        val seen = mutableListOf<Boolean>()
        rule.setContent {
            MiuixTheme {
                FullTankCheckbox(checked = checked, onCheckedChange = { seen += it; checked = it })
            }
        }
        rule.waitForIdle()

        rule.onNodeWithContentDescription(description).performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals("tapping while not full should report true", listOf(true), seen) }

        rule.onNodeWithContentDescription(description).performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals("tapping again while full should report false", listOf(true, false), seen) }
    }

    /** The state TalkBack reads must follow checked: On when full, Indeterminate (the dash form) when not. */
    @Test
    fun toggleableStateReflectsChecked() {
        var checked by mutableStateOf(false)
        rule.setContent {
            MiuixTheme {
                FullTankCheckbox(checked = checked, onCheckedChange = { checked = it })
            }
        }
        rule.waitForIdle()

        rule.onNodeWithContentDescription(description)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Indeterminate))

        rule.onNodeWithContentDescription(description).performClick()
        rule.waitForIdle()

        rule.onNodeWithContentDescription(description)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
    }

    /** The hint the call site announces must follow the new state, and only fire when the call site asked for one. */
    @Test
    fun hintReportsNewState() {
        var checked by mutableStateOf(false)
        val said = mutableListOf<String>()
        rule.setContent {
            MiuixTheme {
                FullTankCheckbox(
                    checked = checked,
                    onCheckedChange = { checked = it },
                    onHint = { said += it },
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithContentDescription(description).performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals("turning full on should announce the full label", listOf(onLabel), said) }

        rule.onNodeWithContentDescription(description).performClick()
        rule.waitForIdle()
        rule.runOnIdle {
            assertEquals(
                "turning full off should announce the not-full label",
                listOf(onLabel, offLabel),
                said,
            )
        }
    }
}
