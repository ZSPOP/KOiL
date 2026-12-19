package com.llpop.koil.ui.component

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import top.yukonga.miuix.kmp.blur.Backdrop

/**
 * The shared pieces of an overlay host (sheet / dialog), computed once and shared by three sites.
 *
 * [backdrop] is the composed sampling source and must be taken at the **call site** (the page tree) and re-issued — the overlay body runs in the root host,
 * where LocalPageBackdrop reads as null. [OverlayHostSurface] issues the sampling / glass related
 * CompositionLocals and attaches tap-body-blank-to-dismiss-the-keyboard.
 *
 * Overlays opened inside an overlay (dropdowns, calendars) take rememberOverlayBackdrop's "already inside an overlay" branch and reuse
 * [backdrop] (the whole-window composed layer). The panel itself no longer records its own layer: rc03 sampling is one whole image, and a panel extending past the sampled layer
 * is clipped out entirely; only a whole-window composed layer cannot leak.
 *
 * These decisions used to be copied into KOiLFormSheet / KOiLListSheet / KOiLGlassDialog, three copies that had to change together,
 * and missing one was a reproducible defect; gathered here there is only one.
 */
@Immutable
internal class OverlayHost(
    val backdrop: Backdrop?,
) {
    /** The overlay is a glass surface (blur on and a sampling source available), so inner hints / dividers pick their colour from this */
    val onGlass: Boolean get() = backdrop != null
}

/** Gets the overlay's sampling source; semantics in [OverlayHost]. */
@Composable
internal fun rememberOverlayHost(contentAlpha: Float): OverlayHost {
    // Must be taken at the call site: the body's lambda composes in the root host, where the page backdrop cannot be read
    val backdrop = rememberOverlayBackdrop(contentAlpha)
    return remember(backdrop) { OverlayHost(backdrop) }
}

/**
 * The shared container for an overlay body: issues the four sampling / glass locals and attaches tap-blank-to-dismiss-the-keyboard.
 *
 * [modifier] carries the caller's own layout (width, insets, cap, scroll); only the gesture layer is appended here,
 * guaranteeing that tap-to-dismiss always receives blank taps on the whole panel at the outermost layer.
 */
@Composable
internal fun OverlayHostSurface(
    host: OverlayHost,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val focusManager = LocalFocusManager.current
    CompositionLocalProvider(
        // Overlays opened inside the body (dropdowns, calendars) must get the same page sampling source
        LocalPageBackdrop provides host.backdrop,
        LocalOverlayBackdropApplied provides host.onGlass,
        LocalOnGlassSurface provides host.onGlass,
        // Overlays (dropdowns / calendars) sample the sheet's current "page + base" composed layer instead of the sheet's own recorded layer.
        // Sampling is one whole image: as soon as a part of the panel extends past the sampled layer the whole thing is empty (the panel fully transparent, only the edge left).
        // The composed layer covers the whole window, so however large the panel opens and wherever it pops it is never empty; positioning / height / animation are still all decided by the official component.
    ) {
        Column(
            modifier = modifier
                .pointerInput(Unit) { detectTapGestures(onTap = { focusManager.clearFocus() }) },
            content = content,
        )
    }
}
