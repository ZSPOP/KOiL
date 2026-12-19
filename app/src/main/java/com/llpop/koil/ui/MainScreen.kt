package com.llpop.koil.ui

import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import com.llpop.koil.ui.navigation.Route
import com.llpop.koil.ui.navigation.isSettingsPaneRoute
import com.llpop.koil.ui.navigation.routeFromPersistenceKey
import com.llpop.koil.ui.navigation.toPersistenceKey
import top.yukonga.miuix.kmp.nav.core.NavController
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.llpop.koil.ui.screen.formatNotice
import com.llpop.koil.ui.screen.formatSyncNotice
import com.llpop.koil.ui.screen.noticeNeedsLongRead
import com.llpop.koil.ui.screen.settings.SyncViewModel
import com.llpop.koil.ui.screen.settings.SettingsViewModel
import top.yukonga.miuix.kmp.basic.SnackbarDuration
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.calculateEndPadding
import kotlinx.coroutines.flow.drop
import com.llpop.koil.R
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.ui.component.blur.rememberBlurBackdrop
import com.llpop.koil.ui.component.rememberAppPageInsets
import com.llpop.koil.ui.component.LocalAppLocale
import com.llpop.koil.ui.component.LocalAppPageInsets
import com.llpop.koil.ui.component.LocalPageBackdrop
import com.llpop.koil.ui.component.HintLayer
import com.llpop.koil.ui.component.rememberSnackbar
import com.llpop.koil.ui.component.LocalSnackbarBackdrop
import com.llpop.koil.ui.component.HintHost
import com.llpop.koil.ui.component.LocalSnackbarHostState
import com.llpop.koil.ui.component.LocalWallpaperBackdrop
import com.llpop.koil.ui.component.liquid.rememberCombinedBackdrop
import com.llpop.koil.ui.component.liquid.IosLiquidGlassNavigationBar
import com.llpop.koil.ui.screen.HomeScreen
import com.llpop.koil.ui.screen.MonthDetailScreen
import com.llpop.koil.ui.screen.OverviewScreen
import com.llpop.koil.ui.screen.price.PriceHomeScreen
import com.llpop.koil.ui.screen.settings.OilPriceDetailScreen
import com.llpop.koil.ui.screen.settings.SettingsMoreScreen
import com.llpop.koil.ui.screen.settings.AboutScreen
import com.llpop.koil.ui.theme.FloatingBottomBarStyle
import com.llpop.koil.ui.theme.KOiLTheme
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import top.yukonga.miuix.kmp.basic.NavigationItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.utils.MiuixPopupUtils
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.glass.GlassNavigationRail
import top.yukonga.miuix.kmp.glass.GlassNavigationRailDefaults
import top.yukonga.miuix.kmp.glass.rememberGlassNavigationRailState
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Data
import top.yukonga.miuix.kmp.icon.symbol.HomeScreen
import top.yukonga.miuix.kmp.icon.symbol.AppSettings
import top.yukonga.miuix.kmp.icon.symbol.QuickNotes
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.foundation.gestures.Orientation
import com.llpop.koil.ui.component.blur.LocalBlurEnabled
import com.llpop.koil.ui.component.effect.KOiLGlassEdgeTier
import com.llpop.koil.ui.component.effect.rememberEffectiveGlassSpec
import com.llpop.koil.ui.component.effect.rememberKOiLGlassEdgeStroke
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme
import com.llpop.koil.ui.component.LocalTopAppBarTitleAlpha
import com.llpop.koil.ui.component.LocalTopAppBarCenterObstructionStart
import com.llpop.koil.util.ContainerSizeProvider
import com.llpop.koil.util.rememberIsWideScreen
import top.yukonga.miuix.kmp.utils.PagerGestureNestedScrollConnection
import top.yukonga.miuix.kmp.utils.PagerInterceptionMode
import top.yukonga.miuix.kmp.utils.pagerGestureOverride
import top.yukonga.miuix.kmp.utils.PagerNavigationSpringSpec
import top.yukonga.miuix.kmp.utils.springAnimateToPage
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import com.llpop.koil.ui.component.effect.rememberKOiLGlassEdgeStrokeStatic
import com.llpop.koil.ui.component.KOiLGlassShadow
import com.llpop.koil.ui.component.KOiLIndicatorAlpha
import com.llpop.koil.ui.component.rememberKOiLGlassMaterial
import com.llpop.koil.ui.component.rememberGlassActive

/**
 * Main screen: three tabs (entry / overview / settings) + bottom navigation + three theme tiers.
 *
 * The bottom bar uses the floating navigation system:
 * - the bar always floats (no toggle), only the floating style is selectable
 * - styles: Miuix (the official glass capsule GlassNavigationBar) / iOS liquid glass (IosLiquidGlassNavigationBar)
 */
@Composable
fun MainScreen(
    /** Opened from the "new version" notification: lands on the About page on the first frame so the user need not dig one level deeper */
    openAboutOnLaunch: Boolean = false,
    /** Consumes that request so returning home does not bounce back to About again */
    onOpenAboutHandled: () -> Unit = {},
    /** Opened from the "monthly fuel report" notification: opens the month's detail named in the notification (yyyy-MM) */
    openMonthOnLaunch: String? = null,
    /** Consumes the report's open request so returning does not bounce back to it again */
    onOpenMonthHandled: () -> Unit = {},
    /** Opened from the launcher's long-press "quick entry" shortcut: back to the home tab (whose first screen is the entry form) */
    openAddOnLaunch: Boolean = false,
    /** Consumes the "quick entry" request */
    onOpenAddHandled: () -> Unit = {},
    /** Reported once the theme is computed (including the actual light/dark under follow-system) so the Activity can refresh the system-bar icon brightness */
    onDarkThemeChange: (Boolean) -> Unit = {},
    viewModel: MainViewModel = koinViewModel(),
) {
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val language by viewModel.language.collectAsStateWithLifecycle()
    val floatingStyle by viewModel.floatingBottomBarStyle.collectAsStateWithLifecycle()
    val blurEnabled by viewModel.blurEnabled.collectAsStateWithLifecycle()
    val pagerGestureMode by viewModel.pagerGestureMode.collectAsStateWithLifecycle()
    val swipeDismissEnabled by viewModel.swipeDismissEnabled.collectAsStateWithLifecycle()
    // Wide-screen side rail expanded state (persisted)
    val navRailExpanded by viewModel.navRailExpanded.collectAsStateWithLifecycle()
    // Page-switch gesture: maps one to one to miuix PagerInterceptionMode (cross_axis = cross-axis interception)
    val pagerInterceptionMode = if (pagerGestureMode == "native") {
        PagerInterceptionMode.Native
    } else {
        PagerInterceptionMode.CrossAxis
    }
    val interceptPagerGestures = pagerInterceptionMode == PagerInterceptionMode.CrossAxis

    val darkTheme = when (themeMode) {
        AppSettings.ThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppSettings.ThemeMode.LIGHT -> false
        AppSettings.ThemeMode.DARK -> true
    }
    // System-bar icon brightness follows the app theme: with the system light and the app dark, computing from the system value would leave icons invisible on a black base
    LaunchedEffect(darkTheme) { onDarkThemeChange(darkTheme) }

    // Runtime language switching (including putting the registry owner back), see MainScreenHost.kt
    val hostLocalization = rememberHostLocalization(language)

    // Clear focus when going to the background (avoid popping the keyboard on return / being dragged back home by a side effect), see MainScreenHost.kt
    ClearInputFocusOnWindowBlur()

    // The official AppHost's approach: only the host merges platform safe areas, outer padding and navigation chrome once,
    // and pages read it through LocalAppPageInsets. Our outer layer has no rail / search capsule, so both are constantly 0.
    val appPageInsets = rememberAppPageInsets(
        hostPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
        startAlreadyReserved = false,
        overlayStart = { 0.dp },
        searchTop = { 0.dp },
    )
    androidx.compose.runtime.CompositionLocalProvider(
        LocalAppPageInsets provides appPageInsets,
        // Inject the "app language" into the composition explicitly. A Dialog/Popup is an independent composition root and overwrites
        // LocalConfiguration/LocalContext with the window's own configuration (MainScreen's override cannot reach it),
        // while a custom CompositionLocal is inherited down the parent composition — so the dialog puts the language back through it.
        LocalAppLocale provides hostLocalization.locale,
        androidx.compose.ui.platform.LocalConfiguration provides hostLocalization.overrideConfig,
        androidx.compose.ui.platform.LocalContext provides hostLocalization.localizedContext,
        androidx.activity.compose.LocalActivityResultRegistryOwner provides hostLocalization.resultRegistryOwner,
        // The overall blur switch: passed all the way down to page Scaffolds / overlays / the bottom bar; turning it off falls back to opaque everywhere
        LocalBlurEnabled provides blurEnabled,
    ) {
        KOiLTheme(darkTheme = darkTheme) {
        val surfaceColor = MiuixTheme.colorScheme.surface
        // The recording layers map one to one to the official GlassPage:
        //  - wallpaperBackdrop: records only the "fixed wallpaper" layer (the wallpaper is pinned to the screen and paging only moves what is on it)
        //  - contentBackdrop: records the content of every page in the Pager (the official page's own `backdrop` layer)
        //  - pageBackdrop: records the whole Scaffold (bottom bar + content + each page's top bar) for overlays to sample,
        //    matching the official `Scaffold(modifier = Modifier.layerBackdrop(pageBackdrop))`
        val wallpaperBackdrop = rememberLayerBackdrop()
        val contentBackdrop = rememberBlurBackdrop()
        val pageBackdrop = rememberLayerBackdrop()
        // The official bottom bar is `GlassNavigationBar(backdrop = backdrop)` — sampling the "wallpaper + content" layer, so
        // real refraction happens as content scrolls under it. The same semantics here: wallpaper layer + Pager content layer.
        val navBarBackdrop = if (blurEnabled && isRuntimeShaderSupported()) {
            if (contentBackdrop != null) rememberCombinedBackdrop(wallpaperBackdrop, contentBackdrop) else wallpaperBackdrop
        } else {
            null
        }
        // Inject the container size at the root (as the official App.kt): the wide-screen decision reads it first instead of the window size alone.
        // This is also the former bottom-most fill container; the Scaffold is transparent, so without a background the window base shows through.
        ContainerSizeProvider(
            modifier = Modifier
                .fillMaxSize()
                .background(surfaceColor),
        ) {
            // The order matches the official GlassPage: layerBackdrop first, then background.
            // With .background() written before layerBackdrop the base colour sits **outside** the recording layer
            // and only the animated base remains inside; once the live wallpaper is off the layer is fully transparent and every glass surface
            // (cards / top bar / bottom bar) samples an empty layer and brightens into a white-grey block.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .layerBackdrop(wallpaperBackdrop)
                    .background(surfaceColor),
            ) {
                // The live wallpaper has been removed app-wide (kept only on the About page), so only a flat surface is laid here.
                // The order is still "layerBackdrop first, then background": the base colour must land inside the recording layer,
                // otherwise the layer is empty and every glass surface samples an empty layer and brightens into a white-grey block.
            }
            // ---- Wide-screen side rail (the official GlassNavigationRail) ----
            // Library KDoc, verbatim: "The rail is an overlay… Place it over the page, outside the
            // recorded backdrop. Move the page clear of the panel with progress."
            // so the rail sits as a sibling of NavDisplay (see the Box below), and its yield is driven continuously by progress.
            val useRail = rememberIsWideScreen()
            val railState = if (useRail) {
                rememberGlassNavigationRailState(initialExpanded = navRailExpanded)
            } else {
                null
            }
            // The two-column switch only looks at the "target state": expanded = the panel yields, collapsed = 0. Judging by
            // the animating progress would make the layout flip repeatedly between two columns and one during the expand/collapse transition.
            val targetRailStartInset = if (railState != null && railState.expanded) {
                GlassNavigationRailDefaults.Margin + GlassNavigationRailDefaults.ExpandedWidth
            } else {
                0.dp
            }
            val railStartInset: () -> Dp = remember(railState) {
                {
                    val state = railState
                    if (state == null) {
                        0.dp
                    } else {
                        (GlassNavigationRailDefaults.Margin + GlassNavigationRailDefaults.ExpandedWidth) * state.progress
                    }
                }
            }
            // The collapsed capsule presses on the top bar's centre: the official hides the title by progress and the title reappears once it expands into the left panel
            val topBarTitleAlpha: () -> Float = remember(railState) { { railState?.progress ?: 1f } }
            // Whole-height obstruction of the collapsed capsule: 56dp × (1 - progress), official.
            // The two-column secondary column's top bar shifts down accordingly, so the title and back key are not pressed under the capsule.
            val collapsedRailTopObstruction: () -> Dp = remember(railState) {
                { 56.dp * (1f - (railState?.progress ?: 1f)) }
            }
            if (railState != null) {
                // The user taps the expand/collapse button inside the rail → written back to settings (drop(1) skips the first frame's initial value)
                LaunchedEffect(railState) {
                    snapshotFlow { railState.expanded }.drop(1).collect { viewModel.setNavRailExpanded(it) }
                }
                // When the stored value arrives after the first frame (or on a theme/language rebuild), sync the persisted state back into the rail
                LaunchedEffect(navRailExpanded) { railState.expanded = navRailExpanded }
            }
            // The rail's glass base samples the composed "wallpaper + whole page" layer: the page container itself is transparent (its base comes from the wallpaper layer),
            // so sampling only the page layer would record mostly transparent pixels, leaving the glass without a base and looking like a solid.
            // The same sampling basis as the bottom bar (rememberCombinedBackdrop).
            val sidebarBackdrop = if (useRail && blurEnabled && isRuntimeShaderSupported()) {
                rememberCombinedBackdrop(wallpaperBackdrop, pageBackdrop)
            } else {
                null
            }
            // With the collapsed capsule lying across the top bar's centre, its start position is handed to the top bar for obstruction yielding (same-named local as the official reference implementation)
            val centerObstructionStart = if (
                railState != null && !railState.expanded && railState.collapsedWidth > 0.dp
            ) {
                railState.collapsedStart
            } else {
                Dp.Unspecified
            }
            // The four pages are carried by a HorizontalPager (oil price / add / data / settings):
            // pages stay resident with swipe transition animations, avoiding the jank of a when-switch destroying and rebuilding the whole tree
            val pagerState = rememberPagerState(pageCount = { 4 })
            val scope = rememberCoroutineScope()
            // Global hint host: every page / dialog shares one Snackbar channel (replacing scattered Toasts)
            // The hint channel: the official miuix host draws every capsule, so animation, swipe and announcements are
            // the library's own; HintHost only adds what its public API lacks — fire-and-forget start, a wipe on route
            // change, and a count so an empty host is not composed. Its coroutines ride the root scope here, so leaving
            // a page never cancels a hint mid-flight.
            val hintScope = rememberCoroutineScope()
            val hintHost = remember(hintScope) { HintHost(hintScope) }
            // The root host Scaffold has no bottomBar, so the Snackbar sits 12dp above the bottom by default; here the page Scaffold's
            // bottom slot height is measured and fed back so the hint lands above the navigation bar (matching the official demo's placement)
            var snackbarBottomInset by remember { mutableStateOf(0.dp) }
            val selectedTab by remember { computedStateOf { pagerState.currentPage } }
            // Immediate selection of the official glass bottom bar: tapping a tab sets the index locally first so the indicator springs into place at once;
            // after the Pager settles (settledPage changes) it is handed back to currentPage. The official demo sets selectedIndex directly in onSelect;
            // here it derives from the Pager, and without this layer the indicator would wait until the page is past halfway before moving.
            var navBarImmediateIndex by remember { mutableStateOf<Int?>(null) }
            LaunchedEffect(pagerState) {
                snapshotFlow { pagerState.settledPage }.collect { navBarImmediateIndex = null }
            }
            // Secondary pages (about / price detail) are carried by the navigation layer now: Main stays resident in the back stack
            // and secondary pages are pushed as entries, with transitions and interactive edge-swipe back handled by NavDisplay
            // The stack is saved through rememberSaveable: an Activity recreation (locale switch, font scaling, process death)
            // must not drop the pushed secondary page back to the four-tab root, which is exactly what a language switch used to do.
            val backStack = rememberSaveable(saver = mainBackStackSaver) { mutableStateListOf<NavKey>(Route.Main) }
            // A hint answers an action on the page that raised it: when the route changes (e.g. the user backs out of a
            // secondary page right after a refresh), every capsule raised there goes away instead of hanging over the page
            // the user returned to.
            val hintRouteKey = backStack.lastOrNull()
            LaunchedEffect(hintRouteKey) { hintHost.clearAll() }
            // Show-time route: the capsule records which page raised it, so HintLayer can drop it in the same frame the
            // top of the stack changes. SideEffect (not composition) keeps the write out of the snapshot apply itself.
            SideEffect { hintHost.bindRoute(hintRouteKey) }
            // The "quick entry" shortcut: increments on every tap and home uses it to scroll back to the top of the form
            var homeScrollSignal by remember { mutableIntStateOf(0) }
            // The right-column stack of the wide-screen two-column settings: isomorphic to the official AppNavigation (the left column always stays on the settings list,
            // secondary pages are pushed only onto this stack and never into backStack). Only on narrow screens does nav.push open them full-page.
            // Saved with the same mechanism: the wide layout's right-column page must also survive a recreation.
            val settingsDetailStack = rememberSaveable(saver = routeStackSaver) { mutableStateListOf<NavKey>() }
            val nav = remember(backStack) { NavController(backStack) }
            // Opening a month detail is idempotent: the same month tapped twice (a double tap, or a second notification tap
            // while that month is already open) used to push a second identical page, and back then walked through the same
            // screen twice, which reads as the app being stuck. If that month is the top entry, the tap is a no-op.
            val openMonthDetail: (String) -> Unit = { monthKey ->
                if (backStack.lastOrNull() != Route.MonthDetail(monthKey)) nav.push(Route.MonthDetail(monthKey))
            }
            // The two-column switch judges by "container width − target yield − horizontal safe area" (the official AppNavigation's basis),
            // never reading the Pager page width nor the rail's animating progress: the case where collapsing the rail threw it back to
            // single column was those two bases stacked on the 761dp boundary.
            val horizontalSafe = rememberHorizontalSafeInsets()
            val containerWidthDp = with(LocalDensity.current) {
                LocalWindowInfo.current.containerSize.width.toDp()
            }
            val isSettingsDualPane =
                (containerWidthDp - targetRailStartInset - horizontalSafe.start - horizontalSafe.end) >= 761.dp
            // When switching between one and two columns, pages are moved between the two stacks so a secondary page is neither lost nor duplicated:
            // into two columns → the already-pushed full-page secondary page is folded into the right column and settings is shown again.
            LaunchedEffect(isSettingsDualPane) {
                if (isSettingsDualPane) {
                    val settingsSuffix = backStack.drop(1)
                        .takeIf { it.isNotEmpty() && it.all { key -> (key as? Route)?.isSettingsPaneRoute == true } }
                    if (settingsSuffix != null) {
                        settingsDetailStack.clear()
                        settingsDetailStack.addAll(settingsSuffix)
                        while (backStack.size > 1) nav.pop()
                        pagerState.scrollToPage(3)
                    }
                }
            }
            // Out of two columns: the right column's page is handed back as a pushed full page — but only once the user is actually
            // looking at the settings tab. Restoring it in the frame the layout changed cannot work: shrinking the window while a
            // different tab is showing would push a settings page over that tab, so the old single-shot condition simply skipped
            // the restore, losing the page and leaving the stack entry behind to reappear on the next visit to two columns.
            // backStack.size is part of the key as well: a page left pending while some other route was on top becomes restorable
            // again the moment that route is popped, and the tab has not changed so selectedTab alone would not re-run this.
            LaunchedEffect(isSettingsDualPane, selectedTab, backStack.size) {
                if (!isSettingsDualPane && selectedTab == 3 && backStack.size == 1 && settingsDetailStack.isNotEmpty()) {
                    settingsDetailStack.toList().forEach { nav.push(it) }
                    settingsDetailStack.clear()
                }
            }
            // Notification taps: only a state change takes effect (tapping a notification while the app is in the foreground goes through onNewIntent, and without recomposition the new value is never read)
            LaunchedEffect(openAboutOnLaunch) {
                if (openAboutOnLaunch) {
                    if (backStack.last() != Route.About) nav.push(Route.About)
                    onOpenAboutHandled()
                }
            }
            // Monthly fuel report notification: open that month's detail. The same "only a state change takes effect" reasoning as above.
            LaunchedEffect(openMonthOnLaunch) {
                if (openMonthOnLaunch != null) {
                    openMonthDetail(openMonthOnLaunch)
                    onOpenMonthHandled()
                }
            }
            // The "quick entry" shortcut: first return to the bottom of the four-tab stack (the user may be on a detail page), then switch to the add page (index 1).
            // The add page's first screen is the entry form, so no particular route needs finding.
            LaunchedEffect(openAddOnLaunch) {
                if (openAddOnLaunch) {
                    if (backStack.last() != Route.Main) {
                        backStack.clear()
                        backStack.add(Route.Main)
                    }
                    scope.launch { pagerState.springAnimateToPage(1) }
                    homeScrollSignal++
                    onOpenAddHandled()
                }
            }

            // Back gesture on top-level pages: the overview / settings are not home, so back returns home first without exiting the app;
            // only back on home is handed to the system (Activity finish).
            // Secondary pages (detail / about) have their own BackHandler, registered deeper than this one, so they consume the event first;
            // it is excluded here once more rather than relying on registration order as a fallback.
            BackHandler(enabled = selectedTab != 0 && backStack.last() == Route.Main) {
                scope.launch { pagerState.springAnimateToPage(0) }
            }

            // The nav item list is cached by labels so every recomposition does not rebuild a listOf of four NavigationItems
            // (including stringResource resolution), pure waste under the high-frequency recomposition of Pager swiping.
            val navHomeLabel = stringResource(R.string.koil_nav_home)
            val navInputLabel = stringResource(R.string.koil_nav_input)
            val navRecordsLabel = stringResource(R.string.koil_nav_records)
            val navSettingsLabel = stringResource(R.string.koil_nav_settings)
            // Symbol icons are materialized into ImageVectors before entering the remember list: toImageVector() rebuilds the path every call,
            // and putting it inside the list lambda means recomputing it for nothing on every recomposition (the lambda is not a @Composable scope either).
            // Index 0, home: the official HomeScreen solid house
            val navHomeIcon = remember { MiuixIcons.Symbol.HomeScreen.toImageVector() }
            // Index 1, entry: the official AiWriting (writing / pen-stroke semantics), matching the "quick entry" action
            val navInputIcon = remember { MiuixIcons.Symbol.QuickNotes.toImageVector() }
            val navDataIcon = remember { MiuixIcons.Symbol.Data.toImageVector() }
            // The official sample bottom bar's AppSettings (hexagonal gear): `Settings` is an outlined gear and, at the default
            // Regular 330, is a step thinner than the solid glyphs of home / data beside it; after swapping to AppSettings and bumping to
            // Max, the stroke weight lines up with the other two solid icons
            val navSettingsIcon = remember {
                MiuixIcons.Symbol.AppSettings.toImageVector(weight = SymbolWeights.Max)
            }
            val navigationItems = remember(
                navHomeLabel, navInputLabel, navRecordsLabel, navSettingsLabel,
                navHomeIcon, navInputIcon, navDataIcon, navSettingsIcon,
            ) {
                listOf(
                    NavigationItem(label = navHomeLabel, icon = navHomeIcon),
                    NavigationItem(label = navInputLabel, icon = navInputIcon),
                    NavigationItem(label = navRecordsLabel, icon = navDataIcon),
                    NavigationItem(label = navSettingsLabel, icon = navSettingsIcon),
                )
            }
            // The official Glass navigation bar's items: built separately from basic NavigationItem, the two have different types.
            // The bottom bar always shows "icon + text" — the Glass component has no showLabel toggle, so the item's label goes straight on screen.
            val glassNavigationItems = remember(
                navHomeLabel, navInputLabel, navRecordsLabel, navSettingsLabel,
                navHomeIcon, navInputIcon, navDataIcon, navSettingsIcon,
            ) {
                listOf(
                    GlassNavigationItem(icon = navHomeIcon, label = navHomeLabel, contentDescription = navHomeLabel),
                    GlassNavigationItem(icon = navInputIcon, label = navInputLabel, contentDescription = navInputLabel),
                    GlassNavigationItem(icon = navDataIcon, label = navRecordsLabel, contentDescription = navRecordsLabel),
                    GlassNavigationItem(icon = navSettingsIcon, label = navSettingsLabel, contentDescription = navSettingsLabel),
                )
            }
            val isFloatingStyleIos = floatingStyle == FloatingBottomBarStyle.IosLike.storageValue
            val isDark = darkTheme

            // Edge-swipe back: the direction uses the physical direction (not mirrored by layout), reversed under RTL
            val swipeBackDirection = if (LocalLayoutDirection.current == LayoutDirection.Rtl) {
                NavSwipeDirection.RightToLeft
            } else {
                NavSwipeDirection.LeftToRight
            }
            val swipeDismiss = if (swipeDismissEnabled) swipeBackDirection else null

            // The official AppPageInsets contract: a rail that exists as an overlay counts into contentInsets' start side.
            // overlayStart is read lazily in the layout phase (no whole-page recomposition during animations) and pageContentPadding
            // folds it into every page's start — the five pages need not pass extraStart themselves.
            val appPageInsetsWithRail = rememberAppPageInsets(
                hostPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                startAlreadyReserved = false,
                overlayStart = railStartInset,
                searchTop = { 0.dp },
            )
            // Two-column right column only: its start is not at the screen's start edge, so horizontally it should only take the End safe area
            // (the official counterpart is LocalHorizontalCutoutSides = End), and overlayStart must be zero too.
            // startAlreadyReserved = true is exactly this: safeInsets drops the Start side.
            val appPageInsetsDualPane = rememberAppPageInsets(
                hostPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                startAlreadyReserved = true,
                overlayStart = { 0.dp },
                searchTop = { 0.dp },
            )
            androidx.compose.runtime.CompositionLocalProvider(
                LocalWallpaperBackdrop provides wallpaperBackdrop,
                // Overlays sample the "whole page" (matching the official GlassDialog / GlassBottomSheet backdrop = pageBackdrop)
                LocalPageBackdrop provides pageBackdrop,
                // The hint bar wears the bottom capsule's material, so it samples the same combined layer the capsule nav does
                LocalSnackbarBackdrop provides navBarBackdrop,
                LocalSnackbarHostState provides hintHost,
                // The rail's start inset applies to page content and the top bar: the former is folded into each page's start by AppPageInsets,
                // the latter shifts the top bar's content right so the expanded panel does not cover the title and back key
                LocalAppPageInsets provides appPageInsetsWithRail,
                // The top bar consumes contentInsets itself via appPageTopBarInsets() (including the rail's overlayStart),
                // and page content folds the same start in through pageContentPadding — each takes it once, no stacking.
                LocalTopAppBarTitleAlpha provides topBarTitleAlpha,
                // The collapsed capsule presses on the top bar's centre: the top bar yields the title / buttons accordingly (Unspecified when not collapsed)
                LocalTopAppBarCenterObstructionStart provides centerObstructionStart,
            ) {
                // The root overlay host: the official example's GlassPageHost plays this role. It only handles
                // popupHost (carrying GlassDialog / GlassBottomSheet / dropdown panels) and **does not mount
                // layerBackdrop and does not record**. That way overlays fall outside the pageBackdrop recording layer and
                // glass sampling "the whole page including top and bottom bars, excluding the overlay itself" holds; otherwise the overlay
                // is recorded into the very layer it samples, at best showing itself misplaced through the background, at worst re-entering during draw and crashing.
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = Color.Transparent,
                    contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
                    // Hints are drawn in the overlay host's own layer, **after** the popups it carries, so a hint sits above
                    // every dialog / sheet / dropdown while staying ordinary content of this window: it keeps sampling the
                    // real backdrop (the glass look) and keeps the exact placement the old Scaffold slot gave it.
                    snackbarHost = {},
                    popupHost = {
                        MiuixPopupUtils.MiuixPopupHost()
                        HintLayer(
                            state = hintHost,
                            // The same spot as before: directly above the measured bottom bar on the main route, the bare
                            // bottom edge elsewhere (secondary pages have no bottom bar)
                            bottomInset = if (backStack.last() == Route.Main && railState == null) snackbarBottomInset else 0.dp,
                            // Lets the layer drop a secondary page's capsule in the very frame the top changes
                            routeKey = hintRouteKey,
                        )
                    },
                ) {
            // Wide-screen shell: the outer layer only clips overflow (clipToBounds) and lays no base colour, so the wallpaper shows through unchanged.
            // NavDisplay sits as a sibling of the rail; the rail enters no recording layer and the glass base samples the whole-page recording layer
            // (pageBackdrop, recorded by each page Scaffold with the rail outside it, so sampling never includes itself).
            Box(
                Modifier
                    .fillMaxSize()
                    .then(if (useRail) Modifier.clipToBounds() else Modifier),
            ) {
            Box(
                Modifier
                    .fillMaxSize(),
            ) {
            NavDisplay(
                backStack = backStack,
                onBack = { nav.pop() },
                modifier = Modifier.fillMaxSize(),
            ) {
                entry<Route.Main>(swipeDismiss = swipeDismiss) {
            // Export / backup / re-validate / import results are consumed **here only**, not per page. Two page-level collectors
            // showed one message twice (both pages stay composed in the Pager). This must also live inside the route scope, not
            // at MainScreen's root: page ViewModels are scoped to this back-stack entry, so a root-level koinViewModel() would
            // resolve the Activity instance and never see the message the pages publish.
            val noticeViewModel: SettingsViewModel = koinViewModel()
            // Outcome-based duration (noticeNeedsLongRead): failures and results with a count / path stay 10s with the ×,
            // a plain "saved, connection fine" is an acknowledgement and goes in 4s
            val exportSnackbar = rememberSnackbar()
            val exportSnackbarLong = rememberSnackbar(
                duration = SnackbarDuration.Long,
                withDismissAction = true,
            )
            val exportNotice by noticeViewModel.exportMessage.collectAsStateWithLifecycle()
            val exportText = exportNotice.key?.let { formatNotice(it, exportNotice.args) }
            LaunchedEffect(exportText) {
                if (exportText != null) {
                    // Clear before showing: rememberSnackbar launches its own coroutine, so nothing suspends in this keyed effect
                    noticeViewModel.clearExportMessage()
                    if (noticeNeedsLongRead(exportNotice.key ?: "")) exportSnackbarLong(exportText) else exportSnackbar(exportText)
                }
            }
            // Cloud-sync results (test connection / backup / restore / first pairing) are consumed **here as well**, not inside
            // the sync panel: the panel is only composed while the switch is on, and the WebDAV config row survives with the switch
            // off — so a "test connection" result published from there used to have no subscriber at all and vanished silently.
            // One consumer at the route scope is the same rule the export notices follow.
            val syncViewModel: SyncViewModel = koinViewModel()
            val syncNotice by syncViewModel.message.collectAsStateWithLifecycle()
            val syncText = syncNotice?.let { formatSyncNotice(it) }
            LaunchedEffect(syncText) {
                if (syncText != null) {
                    syncViewModel.consumeMessage()
                    if (noticeNeedsLongRead(syncNotice ?: "")) exportSnackbarLong(syncText) else exportSnackbar(syncText)
                }
            }
            // As the official reference implementation: clear the collapsed capsule's central obstruction inside the main page (the main page's top bar uses the wide-title layout)
            androidx.compose.runtime.CompositionLocalProvider(
                LocalTopAppBarCenterObstructionStart provides Dp.Unspecified,
            ) {
            Scaffold(
                    // Official: Scaffold(modifier = Modifier.fillMaxSize().layerBackdrop(pageBackdrop))
                    // Records the "top bar + bottom bar + content" page, excluding overlays and the scrim
                    modifier = Modifier.layerBackdrop(pageBackdrop),
                    containerColor = Color.Transparent,
                    // Overlays are rendered by the outer root host: this layer is inside the recording layer, so rendering overlays here too
                    // would record them into pageBackdrop, which makes sampling self-inclusive.
                    popupHost = {},
                    bottomBar = {
                        // Wide screen goes through the rail (official form: the rail replaces the bottom bar), so the bottom slot is not placed at all
                        if (railState == null) {
                        val bottomBarDensity = LocalDensity.current
                        // Measured bottom bar height: the bottom inset is computed by the navigation component itself (including navigationBars),
                        // and what is measured is exactly the height the Scaffold uses to place the Snackbar
                        Box(
                            modifier = Modifier.onGloballyPositioned { coords ->
                                val h = with(bottomBarDensity) { coords.size.height.toDp() }
                                if (h != snackbarBottomInset) snackbarBottomInset = h
                            },
                        ) {
                        if (isFloatingStyleIos) {
                            // iOS liquid-glass floating navigation bar
                            IosLiquidGlassNavigationBar(
                                items = navigationItems,
                                selectedIndex = selectedTab,
                                onItemClick = { index -> scope.launch { pagerState.springAnimateToPage(index) } },
                                backdrop = navBarBackdrop,
                                isBlurActive = navBarBackdrop != null,
                                isDark = isDark,
                                showLabels = true,
                            )
                        } else {
                            // The official OS4 glass capsule navigation bar: material, edge and shadow are built into the component,
                            // so no textureBlur is stacked on top. The bottom inset is computed by the component from navigationBars
                            // (the same as the in-house iOS bar), so the Scaffold's bottomBar slot does not consume it again.
                            GlassNavigationBar(
                                items = glassNavigationItems,
                                selectedIndex = navBarImmediateIndex ?: selectedTab,
                                onSelect = { index ->
                                    navBarImmediateIndex = index
                                    scope.launch { pagerState.springAnimateToPage(index) }
                                },
                                backdrop = navBarBackdrop,
                                // The edge uses the app-wide basis (static version; the bottom bar does not recompose on tilt)
                                stroke = rememberKOiLGlassEdgeStrokeStatic(
                                    isDark = LocalKOiLDarkTheme.current,
                                    spec = rememberEffectiveGlassSpec(),
                                ),
                                // 16.dp horizontally to match the official demo (the demo uses padding(16.dp)).
                                // The bottom is not padded here: the component's defaultWindowInsetsPadding supplies
                                // the system navigation-bar inset (the larger of the gesture bar height and 24dp).
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp),
                            )
                        }
                        }
                        }
                    },
                ) { innerPadding ->
                    // The page container is full screen (content extends under the floating bar and
                    // the slot area shows the page content itself rather than a bare background band),
                    // top insets go to each page's inner Scaffold TopAppBar (the outer MainPage
                    // Scaffold only passes bottomPadding and the inner page Scaffold handles topBar), so no top padding is added here.
                    // The bottom bar samples the fixed wallpaper layer (see navBarBackdrop above) instead of recording the whole page content.
                    val contentModifier = Modifier.fillMaxSize()
                    // Bottom padding takes the slot height the Scaffold computed: valid for both the floating capsule and an ordinary bar,
                    // no longer hardcoding a guess of "capsule height + 20dp" (which breaks as soon as the capsule size changes)
                    val bottomPad = innerPadding.calculateBottomPadding()
                    // The Pager content recording layer: records all page content (without the bottom bar — it is the Scaffold's
                    // bottomBar slot, outside this recording tree, so the bottom bar sampling it never samples itself).
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (contentBackdrop != null) Modifier.layerBackdrop(contentBackdrop) else Modifier),
                    ) {
                        // flingBehavior uses miuix PagerNavigationSpringSpec:
                        // the spring curves for page switching and release bounce are unified, avoiding the harsh snap
                        // of the default fling and its "jerk" feel.
                        // Both are @Composable and carry their own remember internally (foundation PagerDefaults),
                        // so the "new object on every recomposition" claim does not hold; do not wrap them in remember again.
                        val pagerFlingBehavior = PagerDefaults.flingBehavior(
                            state = pagerState,
                            snapAnimationSpec = PagerNavigationSpringSpec,
                        )
                        // The miuix custom gesture pipeline: the cross-axis interceptor takes over horizontal swipes
                        // (in-page vertical scrolling and Pager horizontal swiping no longer fight) + the matching nested-scroll connection.
                        // Note: the interceptor only applies to the three tab pages in the Pager; the price-record detail page has been promoted to
                        // a MainScreen-level full-screen page (outside the Pager, see if(showOilPriceDetail) below),
                        // so dragging its province strip / trend chart is unaffected by the interceptor (secondary pages likewise).
                        // The 0.9.5 Pager interception API is still there (miuix-ui's PagerGestureUtilsKt / PagerGestureNestedScrollConnection):
                        // in cross_axis mode the interceptor takes over horizontal swipes (main axis judged first, in-page vertical scrolling and paging no longer fight),
                        // while the Pager's own swipe is off so the two gesture pipelines do not fight; in native mode everything returns to the Pager.
                        // The interceptor only applies to the three tab pages in the Pager; the price detail / about pages are outside the Pager and unaffected.
                        val nativePagerNestedScrollConnection = PagerDefaults.pageNestedScrollConnection(
                            state = pagerState,
                            orientation = Orientation.Horizontal,
                        )
                        // All three pages share one gesture pipeline: the data page no longer has "whole-page horizontal tier switching", so there is no need to
                        // drop the mode back to Native / turn off the Pager's own swipe per page. That earlier approach meant that with cross-axis
                        // interception on (cross_axis), the data page was "no interceptor node + the Pager itself off",
                        // and nothing handled horizontal swipes → the data page would not slide. Here it all goes through the mode in settings,
                        // which incidentally removes the old problem of "mode switching per page mid-settle → the interceptor detaches and cancels the settle
                        // → the page stuck between two pages" (mode no longer changes with the current page).
                        HorizontalPager(
                                state = pagerState,
                                // Cross-axis interception: the main axis is judged before horizontal swiping (in-page vertical scrolling and paging no longer fight);
                                // in native mode miuix hands the gesture back to the Pager unchanged
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pagerGestureOverride(
                                        pagerState = pagerState,
                                        flingBehavior = pagerFlingBehavior,
                                        mode = pagerInterceptionMode,
                                    ),
                                verticalAlignment = Alignment.Top,
                                // Preload adjacent pages: by the time the user swipes the page is composed, so animation frames only draw without composing,
                                // avoiding the frame drops of a whole-page first-frame composition on switching
                                beyondViewportPageCount = 1,
                                overscrollEffect = null,
                                // In interceptor mode the cross-axis interception node takes over horizontal swiping and the Pager's own swipe is off,
                                // so the two gesture pipelines do not fight; in native mode it all goes to the Pager.
                                userScrollEnabled = !interceptPagerGestures,
                                pageNestedScrollConnection = if (interceptPagerGestures) {
                                    PagerGestureNestedScrollConnection
                                } else {
                                    nativePagerNestedScrollConnection
                                },
                                flingBehavior = pagerFlingBehavior,
                        ) { page ->
                            // The animated background has moved outside the Pager (one resident playback app-wide), so pages no longer
                            // advance the colour stage by visibility.
                            when (page) {
                                    0 -> PriceHomeScreen(
                                        modifier = contentModifier,
                                        bottomPadding = bottomPad,
                                        // The library card's right-column record capsule on home → the price-record detail page
                                        onOpenRecords = { nav.push(Route.PriceDbDiagnostics) },
                                    )
                                    1 -> HomeScreen(
                                        modifier = contentModifier,
                                        bottomPadding = bottomPad,
                                        // The add page's current / previous month spend row: tap into that month's detail
                                        onOpenMonth = openMonthDetail,
                                        scrollToTopSignal = homeScrollSignal,
                                    )
                                    2 -> OverviewScreen(
                                        modifier = contentModifier,
                                        bottomPadding = bottomPad,
                                        // The #5 empty-state "go to entry" one-tap jump to the entry page: goes through springAnimateToPage like the bottom navigation
                                        onNavigateToAdd = { scope.launch { pagerState.springAnimateToPage(1) } },
                                        // The monthly index row: tap into that month's detail
                                        onOpenMonth = openMonthDetail,
                                    )
                                    3 -> MainSettingsPage(
                                        modifier = contentModifier,
                                        bottomPadding = bottomPad,
                                        railStartInset = railStartInset,
                                        isSettingsDualPane = isSettingsDualPane,
                                        settingsDetailStack = settingsDetailStack,
                                        nav = nav,
                                        dualPaneInsets = appPageInsetsDualPane,
                                        collapsedRailTopObstruction = collapsedRailTopObstruction,
                                    )
                                }
                            }
                        }
                    }
                }
                }
                entry<Route.About>(swipeDismiss = swipeDismiss) {
                    AboutScreen(onBack = { nav.pop() })
                }
                entry<Route.MonthDetail>(swipeDismiss = swipeDismiss) { detail ->
                    MonthDetailScreen(monthKey = detail.monthKey, onBack = { nav.pop() })
                }
                // Detail and diagnostics are one page (the former Route.OilPriceDetail has been merged here)
                entry<Route.PriceDbDiagnostics>(swipeDismiss = swipeDismiss) {
                    OilPriceDetailScreen(onBack = { nav.pop() })
                }
                entry<Route.More>(swipeDismiss = swipeDismiss) {
                    SettingsMoreScreen(onBack = { nav.pop() })
                }
            }
            if (railState != null) {
                // The same edge as grouped cards: the material is still generated by the library from the theme (blur + three colour layers),
                // and only the edge is swapped for the app-wide tilt-driven edge — the expanded panel and the collapsed capsule are two forms of one component,
                // and one parameter injection takes effect on both.
                val railGlassSpec = rememberEffectiveGlassSpec()
                val railIsDark = LocalKOiLDarkTheme.current
                val railEdgeStroke = rememberKOiLGlassEdgeStroke(isDark = railIsDark, spec = railGlassSpec)
                // The same threshold as segmented controls / capsules (including isRuntimeShaderSupported); do not leave one out
                val railGlassActive = rememberGlassActive(sidebarBackdrop)
                val railShowsEdge = railGlassActive &&
                    railGlassSpec.edgeTier != KOiLGlassEdgeTier.Disabled
                // Library KDoc: selectedIndex = -1 means "not currently on any top-level destination" (a secondary page);
                // tapping a tab from a secondary page first folds the stack back to Main, then switches pages.
                GlassNavigationRail(
                    items = glassNavigationItems,
                    selectedIndex = if (backStack.last() == Route.Main) navBarImmediateIndex ?: selectedTab else -1,
                    onSelect = { index ->
                        if (backStack.last() != Route.Main) nav.popUntil { it is Route.Main }
                        navBarImmediateIndex = index
                        // Official reference implementation: no Pager page animation while the rail is expanded (animatePageChanges = !expanded)
                        if (railState.expanded) {
                            scope.launch { pagerState.scrollToPage(index) }
                        } else {
                            scope.launch { pagerState.springAnimateToPage(index) }
                        }
                    },
                    backdrop = sidebarBackdrop,
                    state = railState,
                    // The material must be static puredThinGlass, not the library's default dynamicGlassMaterial:
                    // the rail sits exactly over the top bar area and dynamic would be dragged along by the top bar's solid button material,
                    // turning the collapsed capsule into an opaque grey — mismatching segmented controls / grouped cards
                    // The material goes through the app's only entry point (the same one as cards / capsules / segmented bars, including the dynamic-colour third layer),
                    // no separate puredThinGlass written here again
                    material = rememberKOiLGlassMaterial(isDark = railIsDark),
                    stroke = if (railShowsEdge) railEdgeStroke.value else null,
                    // The indicator block (the selected cell in the collapsed state) uses the same basis as segmented controls:
                    // dark 13.3% / pressed 26%, light 6% / 14%
                    indicatorColor = MiuixTheme.colorScheme.onSurface.copy(
                        alpha = KOiLIndicatorAlpha.rest(railIsDark),
                    ),
                    indicatorPressedColor = MiuixTheme.colorScheme.onSurface.copy(
                        alpha = KOiLIndicatorAlpha.pressed(railIsDark),
                    ),
                    // The shadow also goes through that one app-wide constant: rail, cards, segmented bars and overlays share the basis
                    shadow = KOiLGlassShadow,
                )
            }
            }
            }
            }
            }
                }
        }
        }
    }

private data class HorizontalSafeInsets(val start: Dp, val end: Dp)

/** Horizontal safe area: notch + navigation bar (excluding the status bar), the same basis as the official window-size decision. */
@Composable
private fun rememberHorizontalSafeInsets(): HorizontalSafeInsets {
    val layoutDirection = LocalLayoutDirection.current
    val padding = WindowInsets.displayCutout.union(WindowInsets.navigationBars).asPaddingValues()
    return HorizontalSafeInsets(
        start = padding.calculateStartPadding(layoutDirection),
        end = padding.calculateEndPadding(layoutDirection),
    )
}

/**
 * Saver for a plain route stack (the wide layout's right column).
 *
 * The list is stored as persistence keys, one string per route, so a restored stack keeps the same pages in the same order.
 * A route that cannot be expressed as a key is dropped rather than crashing the restore.
 */
private val routeStackSaver: Saver<SnapshotStateList<NavKey>, Any> = listSaver(
    save = { stack -> stack.mapNotNull { (it as? Route)?.toPersistenceKey() } },
    restore = { keys ->
        mutableStateListOf<NavKey>().apply {
            keys.forEach { add(routeFromPersistenceKey(it)) }
        }
    },
)

/**
 * Saver for the main back stack. Main is the root of every stack, so it is re-inserted when missing:
 * a restored stack without it would have nothing to pop back to on the four-tab root.
 */
private val mainBackStackSaver: Saver<SnapshotStateList<NavKey>, Any> = listSaver(
    save = { stack -> stack.mapNotNull { (it as? Route)?.toPersistenceKey() } },
    restore = { keys ->
        mutableStateListOf<NavKey>().apply {
            keys.forEach { add(routeFromPersistenceKey(it)) }
            if (isEmpty() || first() != Route.Main) add(0, Route.Main)
        }
    },
)
