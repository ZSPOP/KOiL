package com.llpop.koil.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.KOiLApplication
import com.llpop.koil.R
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.bestEffort
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer-three probe: does the whole MainScreen crash when switching between narrow and wide.
 *
 * This is a scenario that really flashed in the past (a crash on the wide-screen switch), which the first two layers cannot reach:
 * the wide-screen decision itself is right, but "the whole page tree rebuilding when the decision flips" is where it crashes.
 *
 * At the probe stage only one thing is asserted: switching back and forth throws nothing. A crash is red, no crash is green — the rail's visuals need no assertion,
 * because glass components produce no real frames under Robolectric anyway.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = KOiLApplication::class, qualifiers = "w411dp-h891dp")
class MainScreenWideSwitchTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    /**
     * Blur defaults to on, so it is turned off first: the blur path falls back to opaque throughout, so nothing is testable while it is on.
     * (The live wallpaper has been removed app-wide, so BgEffectBackground's shader frame loop no longer needs disabling for it.)
     */
    @Before
    fun disableHeavyVisuals() {
        val settings = GlobalContext.get().get<AppSettings>()
        runBlocking {
            settings.setBlurEnabled(false)
        }
    }

    @After
    fun tearDown() {
        bestEffort { stopKoin() }
    }

    /**
     * 411 → 1200 → 411: single column → two columns (rail created) → single column (rail destroyed).
     * The width is fed through an outer requiredWidth, because MainScreen is fillMaxSize internally and reads the parent constraints.
     */
    @Test
    fun switchingNarrowToWideAndBackDoesNotCrash() {
        var widthDp by mutableStateOf(411)

        rule.setContent {
            Box(Modifier.requiredWidth(widthDp.dp).fillMaxHeight()) {
                MainScreen(onOpenAboutHandled = {})
            }
        }

        rule.waitForIdle()

        // narrow: navigation sits in the floating bottom bar. It proves the "narrow state" really holds, rather than the width never being fed in
        val narrowCenterY = navItemCenterY()
        val rootHeight = rootHeight()
        assertTrue(
            "at 411dp the navigation item should sit in the lower half (the bottom floating bar), actual centerY=$narrowCenterY / rootH=$rootHeight",
            narrowCenterY > rootHeight * 0.6f,
        )

        rule.runOnIdle { widthDp = 1200 }
        rule.waitForIdle()

        // wide: the bottom bar is not composed (MainScreen draws it only `if (railState == null)`), navigation moves to the left rail,
        // so the same navigation item must move to the upper half. This assertion also proves "the width really changed the layout branch",
        // otherwise the whole case is just "wobbling once at 411dp" and tests nothing.
        val wideCenterY = navItemCenterY()
        assertTrue(
            "at 1200dp the navigation item should move up into the left rail, actual centerY=$wideCenterY / rootH=$rootHeight",
            wideCenterY in 0f..(rootHeight * 0.4f),
        )

        rule.runOnIdle { widthDp = 411 }
        rule.waitForIdle()

        // switching back must bring the bottom bar back and not crash
        val backCenterY = navItemCenterY()
        assertTrue(
            "after switching back to 411dp the navigation item should return to the lower half, actual centerY=$backCenterY / rootH=$rootHeight",
            backCenterY > rootHeight * 0.6f,
        )
    }

    /** Vertical coordinate of the "Entry" navigation item (unmerged semantics tree; rail and bottom-bar items are separate text nodes) */
    private fun navItemCenterY(): Float {
        val label = ApplicationProvider.getApplicationContext<android.content.Context>()
            .getString(R.string.koil_nav_input)
        // after four pages the "Entry" string may occur in more than one node (a navigation item and page copy share the name),
        // and unlaid nodes have all-zero bounds, which would turn the assertion into "navigation fell to the top of the screen".
        // Only nodes that were really laid out are accepted, then the topmost one (the rail's, on wide screens).
        return rule.onAllNodesWithText(label, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .filter { it.boundsInRoot.height > 0f }
            .minByOrNull { it.boundsInRoot.top }
            ?.boundsInRoot?.center?.y ?: -1f
    }

    private fun rootHeight(): Float =
        rule.onRoot(useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.height
}
