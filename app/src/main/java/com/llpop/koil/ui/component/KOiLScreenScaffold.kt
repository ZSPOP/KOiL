package com.llpop.koil.ui.component

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Dp
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import com.llpop.koil.ui.component.liquid.rememberCombinedBackdrop
import androidx.compose.foundation.background
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The page-level Scaffold, unifying the top-bar pattern of each Screen (HomeScreen / SettingsScreen): an in-page [Scaffold],
 * with a top bar made of [BlurredBar] + [AdaptiveTopAppBar] — the substrate handles texture blur, while the title's progressive blur and button material
 * are decided inside the components from the blur switch and scroll position. Each page's own backdrop hangs on the list modifier for the top bar to sample, and must hang on
 * the full-screen [Box] in the content slot (the same position as the LazyColumn): topBar is a sibling and not in the recorded subtree, otherwise it would
 * sample itself and recurse.
 *
 * The content callback provides: `topPadding` (the TopAppBar's current height, including the status bar and changing when collapsed; put an equal-height
 * Spacer at the top of the content to avoid it) and `scrollBehavior` (the content's scroll container needs
 * `.nestedScroll(scrollBehavior.nestedScrollConnection)` to drive the collapse).
 *
 * The overlay slot renders **outside** the backdrop recording tree (a sibling of the content container), so it can safely sample the backdrop
 * without self-sampling recursion — for elements that need the same glass as the top bar yet live inside the list (the backdrop subtree); omit it for no overlay.
 */
@Suppress("SENSELESS_COMPARISON") // the backdrop built by rememberLayerBackdrop is always non-null; the nullable signature is kept for content callers
@Composable
fun KOiLScreenScaffold(
    title: String,
    modifier: Modifier = Modifier,
    navigationIcon: (@Composable () -> Unit)? = null,
    /** The top bar's right action slot (mirroring the official TopAppBar actions slot): icon buttons laid out in a row, with spacing carried by each button. */
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
    backdrop: LayerBackdrop? = null,
    listState: LazyListState? = null,
    // Secondary pages (about / oil-price detail) leave the primary pages' Pager: the outer "wallpaper layer pinned to the screen"
    // belongs only to the three primary pages, and a secondary page left transparent shows a flat colour ("no base"). When true,
    // this page builds its own wallpaper layer and lays a surface background — as the official AboutPage does.
    ownWallpaper: Boolean = false,
    /**
     * For the secondary pane of the wide-screen settings split: this page does not start at the screen's leading edge, so it should only take the End cutout inset,
     * otherwise the leading notch inset would push this pane's content in further (the same meaning as the official LocalHorizontalCutoutSides = End).
     */
    startAlreadyReserved: Boolean = false,
    overlay: @Composable (backdrop: Backdrop?, innerPadding: PaddingValues, topPadding: Dp) -> Unit = { _, _, _ -> },
    /**
     * An overlay pressing on **the whole page** (top bar included). The `overlay` layer sits inside the Scaffold content, below the top bar,
     * so a modal state that must dim the whole screen (the data page's long-press edit / delete) can only go here: placed in the content area
     * the scrim cannot dim the top bar, and its bright blur band sits alone on a dark page as a square bright-grey seam.
     */
    aboveTopBarOverlay: @Composable () -> Unit = {},
    content: @Composable (
        innerPadding: PaddingValues,
        topPadding: Dp,
        scrollBehavior: ScrollBehavior,
        backdrop: LayerBackdrop?,
    ) -> Unit,
) {
    val scrollBehavior = MiuixScrollBehavior()

    // The backdrop is always built by the page and passed in (as in the reference implementation); no fallback recording happens here,
    // otherwise one page would end up with two recorded trees and the top bar and the list would sample different layers.
    val blurActive = backdrop != null

    // State consistency of the top bar's accumulated offset: when the list is physically back at the top (first index and offset both 0),
    // the top bar's contentOffset must return to zero. The scroll container only clears it while the top pull rebound still has downward room,
    // so dragging back to the top and releasing (with no downward fling) leaves it negative, showing as the title expanded while the blur band still presses on the first card.
    if (listState != null) {
        val scrolledList = listState
        LaunchedEffect(scrolledList, scrollBehavior) {
            snapshotFlow {
                scrolledList.firstVisibleItemIndex == 0 &&
                    scrolledList.firstVisibleItemScrollOffset == 0 &&
                    scrollBehavior.state.contentOffset < 0f
            }.collect { residualAtTop ->
                if (residualAtTop) scrollBehavior.state.contentOffset = 0f
            }
        }
    }

    // The official AboutPage's approach: content and top bar recorded into separate backdrops,
    // with the overlay sampling their combined layer, so it samples neither its own host nor the scrim.
    val barBackdrop = if (blurActive) rememberLayerBackdrop() else null
    // When the outer layer (MainScreen) already provides the pinned wallpaper: this page builds no wallpaper layer and lays no background,
    // the wallpaper stays pinned to the screen and paging moves only this page's content; the page container is transparent so the outer wallpaper shows through.
    val inheritedWallpaperBackdrop = if (ownWallpaper) null else LocalWallpaperBackdrop.current
    val wallpaperBackdrop = if (blurActive && inheritedWallpaperBackdrop == null) rememberLayerBackdrop() else null
    // The wallpaper layer actually available to this page: its own first, then the outer Pager's pinned one.
    val pageWallpaper = wallpaperBackdrop ?: inheritedWallpaperBackdrop
    val overlayBackdrop = if (backdrop != null && barBackdrop != null) {
        // The content layer no longer includes the wallpaper: glass on overlays (the long-press layer, etc.) must lay the wallpaper underneath,
        // otherwise it only samples surface grey.
        if (pageWallpaper != null) {
            rememberCombinedBackdrop(
                rememberCombinedBackdrop(pageWallpaper, backdrop),
                barBackdrop,
            )
        } else {
            rememberCombinedBackdrop(backdrop, barBackdrop)
        }
    } else {
        backdrop
    }
    // The top bar's sampling source — as in the official GlassPage, the whole "wallpaper layer + content layer",
    // not just the wallpaper: the official top bar's progressive blur gets its texture from content scrolling under it,
    // and given only the wallpaper it blurs a smooth gradient, which reads as "no blur once you scroll up".
    // The wallpaper layer lives in MainScreen (fixed in place) and the content layer is this page's recorded layer; each takes pixels at its current coordinates.
    val topBarBackdrop: Backdrop? = when {
        pageWallpaper != null && backdrop != null -> rememberCombinedBackdrop(pageWallpaper, backdrop)
        pageWallpaper != null -> pageWallpaper
        else -> backdrop
    }

    // Overlays (GlassDialog / GlassBottomSheet / dropdowns) render in the outer root host, outside this page's recorded layer,
    // so sampling "the outer whole-page layer" (top bar + bottom bar + content, without the overlay itself) is exactly
    // the semantics the official GlassDialog notes require. With no outer layer it falls back to this page's backdrop.
    val inheritedPageBackdrop = LocalPageBackdrop.current
    CompositionLocalProvider(
        LocalPageBackdrop provides (inheritedPageBackdrop ?: backdrop),
        // The wallpaper-layer backdrop: in-page glass components sample the "base colour + wallpaper" layer (the same usage as the official GlassPage's
        // tabBackdrop) and must not sample the recorded layer they live in.
        LocalWallpaperBackdrop provides (wallpaperBackdrop ?: inheritedWallpaperBackdrop),
        // When the page carries its own base, the overlay samples only this page's whole layer (surface background + cards, charts and other content),
        // i.e. the recorded layer that includes content and background but excludes the outer wallpaper — otherwise a dark page would pop a panel in the outer
        // wallpaper's colour; and given only the background layer, the panel would blur into flat grey without the curves behind it
        LocalOverlaySampleBackdrop provides (if (ownWallpaper) backdrop else null),
    ) {
    // One more Box outside: a draw slot for overlays that must press over the top bar. The whole layer measures at full screen size
    // (the Scaffold already takes full-screen constraints and wrapping does not change its geometry); with an empty lambda there is only the Scaffold child.
    Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        modifier = modifier,
        // ownWallpaper means "this page leaves the outer wallpaper and lays its own base": the base colour must not depend on
        // whether a wallpaper layer was built (with the glass effect off the backdrop is null and no wallpaper layer exists, so if this were still
        // transparent the layer below would show). These pages therefore always lay surface.
        containerColor = if (ownWallpaper) MiuixTheme.colorScheme.surface else Color.Transparent,
        contentWindowInsets = if (startAlreadyReserved) {
            WindowInsets.systemBars
                .union(WindowInsets.displayCutout)
                .only(WindowInsetsSides.End + WindowInsetsSides.Vertical)
        } else {
            WindowInsets.systemBars.union(WindowInsets.displayCutout)
        },
        topBar = {
            Box(modifier = if (barBackdrop != null) Modifier.layerBackdrop(barBackdrop) else Modifier) {
                BlurredBar(backdrop = topBarBackdrop, blurActive = blurActive) {
                    AdaptiveTopAppBar(
                        title = title,
                        scrollBehavior = scrollBehavior,
                        navigationIcon = navigationIcon ?: {},
                        actions = actions,
                    )
                }
            }
        },
    ) { innerPadding ->
        val focusManager = LocalFocusManager.current
        // When the outer layer already has pinned wallpaper (the three primary pages), nothing is drawn here: MainScreen's
        // wallpaper shows straight through. Only outside the Pager (no outer wallpaper) is the old structure kept — the official GlassPage's
        // "wallpaper layer + content layer" are both recorded in the page's own layer, with the wallpaper layer laying surface and drawing the flowing base.
        Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier),
        ) {
            if (wallpaperBackdrop != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .layerBackdrop(wallpaperBackdrop)
                        .background(MiuixTheme.colorScheme.surface),
                ) {
                    // Live wallpaper has been removed app-wide; only a solid surface is laid here, since the recorded layer cannot be empty.
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    // A tap anywhere outside an input clears selection / focus (child fields consume their own taps, no misfires; applies uniformly to the entry card / overview / settings)
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { focusManager.clearFocus() })
                    },
            ) {
                content(
                    innerPadding,
                    innerPadding.calculateTopPadding(),
                    scrollBehavior,
                    backdrop,
                )
            }
        }
        // Overlay: must be **outside** the backdrop recording layer. Written inside, glass in the overlay samples
        // overlayBackdrop (including this layer) → re-enters record during draw, showing up as a crash as soon as scrolling makes the back-to-top button
        // appear (Recording currently in progress).
        overlay(overlayBackdrop, innerPadding, innerPadding.calculateTopPadding())
        }
    }
    // The whole-page overlay (top bar included): empty by default, passed only for modal states that must dim the whole screen.
    aboveTopBarOverlay()
    }
    }
}
