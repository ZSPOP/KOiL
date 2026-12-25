package com.llpop.koil.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import top.yukonga.miuix.kmp.basic.Text

/**
 * Proves the on-device Compose harness itself works: composition, the miuix theme mount, semantics, and real touch
 * dispatch. Every other test under `androidTest/ui` builds on this, so when a screen test fails this class first
 * answers "is the instrument broken, or the screen".
 *
 * Device or emulator only: `./gradlew :app:connectedDebugAndroidTest`.
 */
@RunWith(AndroidJUnit4::class)
class ComposeDeviceHarnessTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun textInsideTheThemeHostIsRendered() {
        rule.hostMiuix { Text("harness") }
        rule.waitForIdle()

        rule.onNodeWithText("harness").assertIsDisplayed()
    }

    /** A real touch event has to travel through the device's input pipeline into the composition. */
    @Test
    fun touchIsDispatchedToTheComposable() {
        var taps = 0
        rule.hostMiuix {
            Box(
                modifier = Modifier
                    .size(120.dp)
                    .clickable { taps++ },
            ) {
                Text("tap me")
            }
        }
        rule.waitForIdle()

        rule.onNodeWithText("tap me").performClick()

        rule.runOnIdle { assertEquals("one tap should reach the clickable", 1, taps) }
    }

    /** Semantics are what both the assertions and TalkBack read, so they must survive real composition. */
    @Test
    fun contentDescriptionIsExposedThroughSemantics() {
        rule.hostMiuix {
            Box(modifier = Modifier.fillMaxSize()) {
                Image(
                    painter = ColorPainter(Color.Gray),
                    contentDescription = "described",
                    modifier = Modifier.size(48.dp),
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithContentDescription("described").assertIsDisplayed()
    }
}
