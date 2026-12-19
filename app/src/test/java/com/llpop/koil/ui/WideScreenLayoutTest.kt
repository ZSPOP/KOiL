package com.llpop.koil.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.llpop.koil.util.ContainerSizeProvider
import com.llpop.koil.util.rememberIsWideScreen
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The formal regression case for the wide-screen decision (replacing the former one-off probe).
 *
 * `rememberIsWideScreen()` is the app's only column switch: MainScreen uses it to decide whether to build a GlassNavigationRail,
 * AdaptiveTopAppBar uses it to decide whether to expand the large title. Once the 600dp threshold is changed, narrow screens gain a side rail and wide screens fall back to a single column,
 * and both only reproduce on specific devices, hard to catch by hand, so they are pinned here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class, qualifiers = "w411dp-h891dp")
class WideScreenLayoutTest {

    @get:Rule
    val rule = createComposeRule()

    /**
     * The threshold is "at or above means wide", so 600dp must be true and 599dp false.
     *
     * requiredWidth rather than width: @Config's w411dp pins the window's maximum constraint at 411dp,
     * so a plain width is clamped back to 411px by the parent and the measurement is always narrow.
     */
    @Test
    fun thresholdTakesEffectExactlyAt600dp() {
        var widthDp by mutableStateOf(599)
        var wide by mutableStateOf(false)

        rule.setContent {
            Box(Modifier.requiredWidth(widthDp.dp).height(800.dp)) {
                ContainerSizeProvider(Modifier.fillMaxSize()) {
                    wide = rememberIsWideScreen()
                }
            }
        }

        rule.waitForIdle()
        assertFalse("599dp, 1dp short, is not wide", wide)

        rule.runOnIdle { widthDp = 600 }
        rule.waitForIdle()
        assertTrue("600dp exactly reaches the threshold and should be wide", wide)

        rule.runOnIdle { widthDp = 601 }
        rule.waitForIdle()
        assertTrue("601dp should be wide", wide)

        rule.runOnIdle { widthDp = 1200 }
        rule.waitForIdle()
        assertTrue("1200dp should be wide", wide)

        rule.runOnIdle { widthDp = 411 }
        rule.waitForIdle()
        assertFalse("411dp is narrow", wide)
    }

    /**
     * Without a ContainerSizeProvider it falls back to the window size.
     *
     * This path really exists: dialogs, standalone windows and any composition not under a page root have no root injection,
     * so if the fallback breaks (reads 0 or the wrong source), overlays would forever render as narrow.
     */
    @Test
    @Config(qualifiers = "w1200dp-h891dp")
    fun fallsBackToWindowWidthWhenNoProviderIsPresent() {
        var wide by mutableStateOf(false)

        rule.setContent {
            wide = rememberIsWideScreen()
        }

        rule.waitForIdle()
        assertTrue("with a 1200dp window and no container injection it should fall back to wide", wide)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun fallsBackToNarrowWhenWindowIsNarrowAndNoProviderIsPresent() {
        var wide by mutableStateOf(true)

        rule.setContent {
            wide = rememberIsWideScreen()
        }

        rule.waitForIdle()
        assertFalse("with a 411dp window and no container injection it should fall back to narrow", wide)
    }
}
