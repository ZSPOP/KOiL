package com.llpop.koil.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Smoke test for miuix under Robolectric.
 *
 * Why it is kept: every UI test in the app rests on the premise that "miuix components compose and enter the semantics tree under Robolectric".
 * That premise holds only while the miuix AAR and Robolectric's graphics stubs stay compatible; an upgrade on either side can quietly break it —
 * and the first things to turn red are not these cases but every later UI test, at a high triage cost.
 * So two cheapest probes are kept: basic text, and the SwitchPreference the settings page uses heavily.
 *
 * blur / RuntimeShader are deliberately untouched: that path necessarily falls back to opaque under Robolectric,
 * and keeping it would only manufacture fake coverage that "passes without testing anything".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class, qualifiers = "w411dp-h891dp")
class MiuixRobolectricSmokeTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun miuixTextRenders() {
        rule.setContent {
            MiuixTheme {
                Text(text = "probe")
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("probe").assertIsDisplayed()
    }

    /** SwitchPreference is the most frequent row type on the settings page; failing to render it means the settings UI tests all collapse */
    @Test
    fun miuixSwitchPreferenceRenders() {
        rule.setContent {
            MiuixTheme {
                SwitchPreference(
                    checked = false,
                    onCheckedChange = {},
                    title = "probe-switch",
                    summary = "subtitle",
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("probe-switch").assertIsDisplayed()
    }
}
