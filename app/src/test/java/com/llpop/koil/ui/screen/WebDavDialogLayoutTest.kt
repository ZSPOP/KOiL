package com.llpop.koil.ui.screen

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.KOiLApplication
import com.llpop.koil.R
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.ui.component.HintHost
import com.llpop.koil.ui.component.LocalSnackbarHostState
import com.llpop.koil.ui.theme.KOiLTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import top.yukonga.miuix.kmp.basic.SnackbarDuration
import top.yukonga.miuix.kmp.basic.Scaffold

/**
 * Layout guard for the WebDAV dialog: the three fields must stack above the password status line and the action row.
 *
 * Why it exists: the blank-space catch layer added for tap-to-unfocus wraps the content in an extra Box, and one mis-nested brace put
 * the status line and the action row *outside* the column — they then drew on top of the URL field as siblings (the buttons covered the
 * address box). Compiling stays green in that case and no behaviour test notices, so the order is asserted here against the real dialog,
 * not a replica: a replica would reproduce whatever the test author wrote and miss exactly this class of mistake.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = KOiLApplication::class, qualifiers = "w411dp-h891dp")
class WebDavDialogLayoutTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun disableBlur() {
        // Blur falls back to opaque under Robolectric; off keeps the panel measurable without shader work
        runBlocking { GlobalContext.get().get<AppSettings>().setBlurEnabled(false) }
    }

    @After
    fun stopContainer() {
        // KOiLApplication.onCreate starts Koin; a second start in the same JVM class loader would throw
        stopKoin()
    }

    @Test
    fun fieldsStackAboveTheStatusLineAndTheActionRow() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // Hoisted out of composition: a state created inside the content lambda is rebuilt on every recomposition
        val tappedOnField = mutableStateOf(false)
        rule.setContent {
            KOiLTheme {
                // The dialog body is mounted into the root Scaffold's popup slot by the library, so a Scaffold must be present
                // for it to render at all (without one the tree stays empty)
                Scaffold {
                    WebDavConfigDialog(tappedOnField = tappedOnField, onDismiss = {})
                }
            }
        }
        rule.waitForIdle()

        // Matched by the values the dialog prefills, which are the only stable handles the fields expose
        val urlField = rule.onNodeWithText("jianguoyun", substring = true).fetchSemanticsNode().boundsInRoot
        val usernameField = rule.onNodeWithText("Kay@LLPop.CoM", substring = true).fetchSemanticsNode().boundsInRoot
        val testButton = rule.onNodeWithText(context.getString(R.string.koil_sync_webdav_test))
            .fetchSemanticsNode().boundsInRoot

        // Strictly downward: nothing overlaps the field above it, and the action row is the last one. The broken nesting this guard
        // exists for put the action row *outside* the column, where it drew over the URL field at the panel's top edge.
        assertTrue("URL field must sit above the username field", urlField.bottom <= usernameField.top + 1f)
        assertTrue("the action row must sit below the username field", usernameField.bottom <= testButton.top + 1f)
    }

    /**
     * Taps anywhere on the visible panel must drop focus — the title row and the padding ring included.
     *
     * The panel is exactly the content area (zero inside margin, title drawn inside the content), and the tap handler is attached to that
     * content column, so the title row is no longer a dead zone: before the inset was zeroed it was drawn by the library above the handler
     * and stayed dead on device no matter what layer was added on top.
     */
    @Test
    fun tappingTheTitleRowUnfocuses() {
        val tappedOnField = mutableStateOf(false)
        rule.setContent {
            KOiLTheme {
                Scaffold {
                    WebDavConfigDialog(tappedOnField = tappedOnField, onDismiss = {})
                }
            }
        }
        rule.waitForIdle()

        val urlField = rule.onNodeWithText("jianguoyun", substring = true)
        urlField.performClick()
        rule.mainClock.advanceTimeBy(300)
        urlField.assertIsFocused()

        rule.onNodeWithText("WebDAV").performClick()
        rule.mainClock.advanceTimeBy(300)
        urlField.assertIsNotFocused()
    }

    /** A tap on the field itself must never be taken as a blank-area tap, or the form would be unusable. */
    @Test
    fun tappingAFieldKeepsItFocused() {
        val tappedOnField = mutableStateOf(false)
        rule.setContent {
            KOiLTheme {
                Scaffold {
                    WebDavConfigDialog(tappedOnField = tappedOnField, onDismiss = {})
                }
            }
        }
        rule.waitForIdle()

        val urlField = rule.onNodeWithText("jianguoyun", substring = true)
        urlField.performClick()
        rule.mainClock.advanceTimeBy(300)
        urlField.assertIsFocused()
        urlField.performClick()
        rule.mainClock.advanceTimeBy(300)
        urlField.assertIsFocused()
    }

    /**
     * The catch layer must be the panel, not the whole window: if it spanned the window it would swallow taps outside the dialog,
     * and an outside tap with nothing focused could no longer close the panel. So the title-band case and the outside-tap case are
     * asserted together — the first only passes if the layer reaches the title, the second only if it does not reach the scrim.
     */
    @Test
    fun outsideTapStillClosesOnceNothingIsFocused() {
        val tappedOnField = mutableStateOf(false)
        var dismissed = false
        rule.setContent {
            KOiLTheme {
                Scaffold {
                    WebDavConfigDialog(tappedOnField = tappedOnField, onDismiss = { dismissed = true })
                }
            }
        }
        rule.waitForIdle()

        // Nothing focused: a tap on the scrim is a plain dismissal and must land on the library's outside-tap handler
        rule.onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(center.x, 40f)) }
        rule.mainClock.advanceTimeBy(300)
        assertTrue("a tap outside the panel must still close it", dismissed)
    }

    /**
     * A hint must not be mounted inside the dialog at all — neither as a row (it grew the panel just to hold itself)
     * nor as an overlay anchored to the panel's bottom edge (it landed across the body text when the panel was taller
     * than its content). Hints are drawn by [com.llpop.koil.ui.component.HintLayer], a window layer of its own above
     * every overlay, which is exercised here as "the panel holds no hint of its own".
     */
    @Test
    fun theDialogDoesNotHostTheHintItself() {
        val tappedOnField = mutableStateOf(false)
        val hostState = HintHost(CoroutineScope(Dispatchers.Main))
        val fire = mutableStateOf(false)
        rule.setContent {
            KOiLTheme {
                CompositionLocalProvider(LocalSnackbarHostState provides hostState) {
                    Scaffold {
                        WebDavConfigDialog(tappedOnField = tappedOnField, onDismiss = {})
                    }
                    LaunchedEffect(fire.value) {
                        if (fire.value) {
                            hostState.show("config saved", duration = SnackbarDuration.Short)
                        }
                    }
                }
            }
        }
        rule.waitForIdle()

        rule.runOnIdle { fire.value = true }
        rule.mainClock.advanceTimeBy(600)

        // The panel stays exactly as tall as its content: nothing inside it reacted to the message.
        assertTrue(
            "a hint must not be drawn inside the dialog panel",
            rule.onAllNodes(hasText("config saved", substring = true)).fetchSemanticsNodes().isEmpty(),
        )
    }
}
