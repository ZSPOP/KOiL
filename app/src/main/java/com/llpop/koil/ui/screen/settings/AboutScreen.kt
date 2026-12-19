package com.llpop.koil.ui.screen.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.llpop.koil.R
import com.llpop.koil.ui.component.blur.rememberBlurBackdrop
import com.llpop.koil.ui.component.AdaptiveTopAppBar
import com.llpop.koil.ui.component.BackNavigationIcon
import com.llpop.koil.ui.component.BlurredBar
import com.llpop.koil.ui.component.liquid.rememberCombinedBackdrop
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme

/**
 * About page: structure / sizes / font sizes / spacing / motion.
 * The blur and background-effect components live in:
 *  - com.llpop.koil.ui.component.blur.{BlurExt, ColorBlendToken}
 *  - com.llpop.koil.ui.component.effect.{BgEffectBackground ...}
 * Equivalents: LocalAppDarkMode → LocalKOiLDarkTheme;
 * horizontalCutoutPadding → Scaffold contentWindowInsets.
 */
@Composable
fun AboutScreen(
    onBack: () -> Unit = {},
    /**
     * Right-column usage of the two-column wide-screen setting: this page sits in someone else's container and must not lay its own surface base,
     * otherwise the right column shows an opaque panel that does not line up with the left column or the outer wallpaper.
     */
    embedded: Boolean = false,
) {
    // A second-level page: swipe / system back returns to the settings page instead of finishing the Activity outright
    val scrollBehavior = MiuixScrollBehavior()
    val lazyListState = rememberLazyListState()

    // Scroll progress is a frame-rate State: read points are limited to topBar and each graphicsLayer,
    // reading the value during composition would recompose the whole AboutContent every frame
    val scrollProgressState = remember {
        computedStateOf {
            when {
                lazyListState.firstVisibleItemIndex > 0 -> 1f

                else -> {
                    val spacer = lazyListState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "logoSpacer" }
                    if (spacer != null && spacer.size > 0) {
                        (lazyListState.firstVisibleItemScrollOffset.toFloat() / spacer.size).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                }
            }
        }
    }
    // Boolean / clamped then derived, equality dedup lets the top bar recompose only inside the threshold range
    val heroCollapsed by remember { computedStateOf { scrollProgressState.value == 1f } }
    val titleAlpha by remember {
        computedStateOf { ((scrollProgressState.value - 0.35f) / 0.65f).coerceIn(0f, 1f) }
    }

    val backdrop = rememberBlurBackdrop()
    // The texture-blur switch still follows the hero collapsing; the title's progressive blur is decided inside AdaptiveTopAppBar by the blur switch
    val blurActive = backdrop != null && heroCollapsed
    // Record the top bar and the body in separate layers; the sheet samples both merged, avoiding sampling its own host or getting masked out
    val barBackdrop = if (backdrop != null) rememberLayerBackdrop() else null
    val overlayBackdrop = if (backdrop != null && barBackdrop != null) {
        rememberCombinedBackdrop(backdrop, barBackdrop)
    } else {
        null
    }

    Scaffold(
        containerColor = if (embedded) Color.Transparent else MiuixTheme.colorScheme.surface,
        topBar = {
            Box(modifier = if (barBackdrop != null) Modifier.layerBackdrop(barBackdrop) else Modifier) {
                // The top-bar underlay only carries the "apply texture after collapsing" half; the title's progressive blur is always driven by the blur switch
                BlurredBar(backdrop = backdrop, blurActive = blurActive) {
                    AdaptiveTopAppBar(
                        title = stringResource(R.string.koil_set_about),
                        // A second-level page does not collapse the big title, only transitions with "a small title fading in + a glass button"
                        expandable = false,
                        titleColor = colorScheme.onSurface,
                        // In the right column (embedded) the title always shows: this column does not take part in the whole-page scroll fade-out
                        titleAlpha = { if (embedded) 1f else titleAlpha },
                        defaultWindowInsetsPadding = false,
                        scrollBehavior = scrollBehavior,
                        navigationIcon = { BackNavigationIcon(onClick = onBack) },
                    )
                }
            }
        },
        contentWindowInsets = WindowInsets.systemBars
            .add(WindowInsets.displayCutout)
            // In the two-column right column the start is not at the screen edge: only the End side is taken horizontally, otherwise the left notch safe area
            // would push this column's content further inward (the official equivalent is LocalHorizontalCutoutSides = End).
            // The vertical safe area must stay, or the top bar pushes into the status bar and the content presses on the navigation bar.
            .only(
                if (embedded) WindowInsetsSides.End + WindowInsetsSides.Vertical
                else WindowInsetsSides.Horizontal
            ),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            AboutContent(
                innerPadding = innerPadding,
                scrollBehavior = scrollBehavior,
                lazyListState = lazyListState,
                scrollProgress = { scrollProgressState.value },
                overlayBackdrop = overlayBackdrop,
            )
        }
    }
}

