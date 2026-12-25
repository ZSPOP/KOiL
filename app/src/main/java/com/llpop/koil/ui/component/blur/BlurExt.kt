package com.llpop.koil.ui.component.blur

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.utils.overScrollVertical as miuixOverScrollVertical
import top.yukonga.miuix.kmp.basic.ScrollBehavior

/**
 * Background blur extensions: the switch, backdrop recording, the top bar's blur form, and the default blur modifier BlurredBar needs.
 */

/**
 * The overall blur switch: once the user turns it off in settings every backdrop passes null,
 * and glass / blur components fall back to an opaque base by their own rules.
 */
val LocalBlurEnabled = compositionLocalOf { true }

/** Extra inset on the top bar's start side (written by the outer layer in wide / rail scenarios; 0 on phones, i.e. a no-op) */
val LocalTopBarStartInset = staticCompositionLocalOf<() -> Dp> { { 0.dp } }

/** Extra top inset for the top bar's whole content: the secondary column of the wide-screen two-column settings uses it to clear the collapsed rail capsule. */
val LocalTopBarExtraTopInset = staticCompositionLocalOf<() -> Dp> { { 0.dp } }

/**
 * An empty recording layer that exists only to satisfy the [Backdrop] parameter type: it samples nothing.
 * Together with `surfaceAlpha = 0f` it lets glass controls take the official resting solid-colour path
 * without swapping to another control (shape, height and padding stay identical).
 */
@Composable
fun rememberEmptyBackdrop(): Backdrop = rememberLayerBackdrop()

@Composable
fun rememberBlurEnabled(): State<Boolean> =
    rememberUpdatedState(isRuntimeShaderSupported() && LocalBlurEnabled.current)

/**
 * The page content recording layer.
 *
 * Here the recording layer **no longer gets a surface base**: the wallpaper layer has moved into MainScreen (the three top-level page containers are transparent),
 * and if the content layer laid a surface over it, the top bar sampling the merged "wallpaper + content" layer would see the wallpaper covered wholesale by the surface colour
 * (a solid black block in the dark theme). It matches the official GlassPage — its backdrop is simply a plain
 * `rememberLayerBackdrop()` recording the content itself, with the wallpaper showing through wherever it is transparent.
 */
@Composable
fun rememberBlurBackdrop(enabled: Boolean = LocalBlurEnabled.current): LayerBackdrop? {
    if (!enabled || !isRuntimeShaderSupported()) return null
    return rememberLayerBackdrop()
}

/**
 * Top-bar scroll wiring: writes the container's elastic overscroll offset back into [scrollBehavior],
 * so the top bar's collapse / fade band follows the finger (the same approach as the reference implementation, needing no change on a miuix upgrade).
 */
@Composable
fun Modifier.overScrollVertical(scrollBehavior: ScrollBehavior): Modifier {
    val state = scrollBehavior.state
    // The callback is reused across composition: otherwise every recomposition brings a new lambda and the modifier change rebuilds the scroll container's wiring
    val onOffsetChanged: (Float) -> Unit = remember(state) {
        { state.overscrollOffset = it }
    }
    return miuixOverScrollVertical(onOffsetChanged = onOffsetChanged)
}
