package com.llpop.koil.ui.component

import androidx.compose.runtime.staticCompositionLocalOf
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.LayerBackdrop

/**
 * Page backdrop: glass dialogs ([KOiLGlassDialog]) and overlays sample page content through it for real blur.
 * Dropdowns / menus no longer need it — the official popup component brings its own Popup host.
 */
val LocalPageBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/**
 * Wallpaper / background layer backdrop: records only the page base colour layer, not the list and controls themselves.
 * The glass label row inside a list in the official demo samples exactly this backdrop — sampling your own recorded layer crashes.
 */
val LocalWallpaperBackdrop = staticCompositionLocalOf<LayerBackdrop?> { null }

/**
 * Nav-bar tier backdrop: wallpaper + page content combined, the same layer the floating bottom capsule samples so content
 * refracts as it scrolls underneath. The hint bar takes it too, which is what lets a hint show real frost over a card.
 *
 * Safe only because the hint host sits outside the recorded tree: `contentBackdrop` wraps the Pager content box
 * (`MainScreen.kt`, the `Box(... layerBackdrop(contentBackdrop))`), while `Scaffold.snackbarHost` is a sibling slot, so the
 * hint never samples itself — exactly the position the bottom bar is in.
 */
val LocalSnackbarBackdrop = staticCompositionLocalOf<Backdrop?> { null }
