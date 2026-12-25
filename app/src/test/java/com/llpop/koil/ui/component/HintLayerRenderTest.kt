package com.llpop.koil.ui.component

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import com.llpop.koil.KOiLApplication
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.ui.theme.KOiLTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A hint must be able to reach the screen at all.
 *
 * Why this exists: [HintLayer] once passed the `SnackbarData` object straight to `LazyColumn`'s `key`. `LazyColumn`
 * runs every key through `SaveableStateHolder`, which only accepts types the platform can store in a Bundle, so the
 * first hint of any kind threw `IllegalArgumentException: Type of the key ... is not supported` and took the app down —
 * on "locate", "re-check", "export log", everywhere a result is reported. Compiling stays green in that case, and no
 * other test renders this layer, so the crash shipped. Mounting the real layer with real hints is the guard.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = KOiLApplication::class, qualifiers = "w411dp-h891dp")
class HintLayerRenderTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun disableBlur() {
        // Blur falls back to opaque under Robolectric; off keeps the capsule measurable without shader work
        runBlocking { GlobalContext.get().get<AppSettings>().setBlurEnabled(false) }
    }

    @After
    fun stopContainer() {
        // KOiLApplication.onCreate starts Koin; a second start in the same JVM class loader would throw
        stopKoin()
    }

    @Test
    fun hintsAreDrawn() {
        // Hoisted: a host created inside the content lambda is rebuilt on every recomposition
        val host = HintHost(CoroutineScope(Dispatchers.Main))
        rule.setContent {
            KOiLTheme {
                androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
                    HintLayer(state = host, bottomInset = androidx.compose.ui.unit.Dp(0f))
                }
            }
        }
        // Two different sentences: the same text twice is folded into one capsule on purpose
        rule.runOnIdle {
            host.show("first hint")
            host.show("second hint")
        }
        rule.waitForIdle()
        rule.onNodeWithText("first hint").assertExists()
        rule.onNodeWithText("second hint").assertExists()

        // Horizontally centred, not hugging the left edge: the swipe row spans the screen, and once it lacked
        // `contentAlignment = Center` the capsule sat at its start. The row's own alignment cannot fix that, because the
        // row is as wide as the screen. 40dp of tolerance allows for the dismiss glyph and uneven text width.
        // Near the bottom, not the top: the official host sizes itself to the box it is given, and once that box was
        // content-sized its `fillMaxSize` collapsed and the capsules were drawn at the top of the screen instead.
        val rootHeight = rule.onRoot().fetchSemanticsNode().size.height
        val capsuleBottom = rule.onNodeWithText("first hint").fetchSemanticsNode().boundsInRoot.bottom
        assertTrue(
            "hint must sit at the bottom, its bottom edge was $capsuleBottom of $rootHeight",
            capsuleBottom > rootHeight * 0.8f,
        )

        val rootWidth = rule.onRoot().fetchSemanticsNode().size.width
        val centre = rule.onNodeWithText("first hint").fetchSemanticsNode().boundsInRoot.center.x
        assertTrue(
            "hint must sit in the horizontal middle, was at $centre of $rootWidth",
            kotlin.math.abs(centre - rootWidth / 2f) < 40f,
        )
    }
}
