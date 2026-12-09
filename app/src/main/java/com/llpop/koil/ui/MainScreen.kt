package com.llpop.koil.ui

import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import com.llpop.koil.ui.navigation.Route
import com.llpop.koil.ui.navigation.isSettingsPaneRoute
import top.yukonga.miuix.kmp.nav.core.NavController
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import top.yukonga.miuix.kmp.basic.Text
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
import com.llpop.koil.ui.component.LocalSnackbarHostState
import com.llpop.koil.ui.component.LocalWallpaperBackdrop
import com.llpop.koil.ui.component.KOiLVerticalDivider
import com.llpop.koil.ui.component.liquid.rememberCombinedBackdrop
import com.llpop.koil.ui.component.liquid.IosLiquidGlassNavigationBar
import com.llpop.koil.ui.screen.HomeScreen
import com.llpop.koil.ui.screen.MonthDetailScreen
import com.llpop.koil.ui.screen.OverviewScreen
import com.llpop.koil.ui.screen.SettingsScreen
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
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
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
import com.llpop.koil.ui.component.blur.LocalTopBarExtraTopInset
import com.llpop.koil.ui.component.LocalTopAppBarTitleAlpha
import com.llpop.koil.ui.component.LocalTopAppBarCenterObstructionStart
import com.llpop.koil.util.ContainerSizeProvider
import com.llpop.koil.util.rememberIsWideScreen
import com.llpop.koil.util.LocaleManager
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
import com.llpop.koil.ui.theme.KOiLType

/**
 * 主界面：三 Tab（录入 / 总览 / 设置）+ 底部导航 + 主题三档。
 *
 * 底部导航条采用悬浮导航体系：
 * - 底栏固定悬浮（不提供开关），只可选悬浮样式
 * - 悬浮样式：Miuix（官方玻璃胶囊 GlassNavigationBar） / iOS 液态玻璃（IosLiquidGlassNavigationBar）
 */
@Composable
fun MainScreen(
    /** 从「新版本提醒」通知点进来：首帧就落在关于页，不用用户再找一层 */
    openAboutOnLaunch: Boolean = false,
    /** 消费掉上面那个请求，避免返回首页后又被它弹回关于页 */
    onOpenAboutHandled: () -> Unit = {},
    /** 从「油费月报」通知点进来：直接打开通知里那个月的明细（yyyy-MM） */
    openMonthOnLaunch: String? = null,
    /** 消费掉月报的打开请求，避免返回后又被它弹回来 */
    onOpenMonthHandled: () -> Unit = {},
    /** 长按图标「记一笔」快捷方式点进来：回到首页 tab（首屏即录入表单） */
    openAddOnLaunch: Boolean = false,
    /** 消费掉「记一笔」请求 */
    onOpenAddHandled: () -> Unit = {},
    /** 主题算出来（含跟随系统的实际深浅）后上报，供 Activity 刷系统栏图标明暗 */
    onDarkThemeChange: (Boolean) -> Unit = {},
    viewModel: MainViewModel = koinViewModel(),
) {
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val language by viewModel.language.collectAsStateWithLifecycle()
    val floatingStyle by viewModel.floatingBottomBarStyle.collectAsStateWithLifecycle()
    val blurEnabled by viewModel.blurEnabled.collectAsStateWithLifecycle()
    val pagerGestureMode by viewModel.pagerGestureMode.collectAsStateWithLifecycle()
    val swipeDismissEnabled by viewModel.swipeDismissEnabled.collectAsStateWithLifecycle()
    // 宽屏侧边栏展开态（持久化）
    val navRailExpanded by viewModel.navRailExpanded.collectAsStateWithLifecycle()
    // 页面切换手势：与 miuix PagerInterceptionMode 一一对应（cross_axis = 跨轴拦截）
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
    // 系统栏图标明暗跟 App 主题走：系统浅色 + App 深色时若仍按系统值算，图标会落在黑底上看不见
    LaunchedEffect(darkTheme) { onDarkThemeChange(darkTheme) }

    // 运行时语言切换：按所选 Language 覆盖 Configuration + LocalContext，
    // 使 stringResource 立即按目标 locale 取资源（无需重启 Activity）。
    val baseConfig = androidx.compose.ui.platform.LocalConfiguration.current
    val baseContext = androidx.compose.ui.platform.LocalContext.current
    // 「跟随系统」时取窗口当前配置里的 locale，而不是 Locale.getDefault()：
    // 系统语言变化（清单已声明 locale|layoutDirection 不重建 Activity）时前者一定是最新值，
    // 后者依赖框架更新进程默认 Locale，时序上可能慢一拍。同时把它作为 remember key，
    // 否则系统语言变了、language 仍是 SYSTEM，remember 命中旧值 → 界面停在上一种语言。
    val systemLocales = baseConfig.locales
    val locale = remember(language, systemLocales) {
        if (language == AppSettings.Language.SYSTEM) systemLocales[0]
        else LocaleManager.resolve(language)
    }
    val overrideConfig = remember(locale, baseConfig) {
        android.content.res.Configuration(baseConfig).apply { setLocale(locale) }
    }
    val localizedContext = remember(overrideConfig, baseContext) {
        baseContext.createConfigurationContext(overrideConfig)
    }
    // 覆盖 LocalContext 后，activity-compose 1.9.3 的
    // LocalActivityResultRegistryOwner 兜底解析（沿 LocalContext.base 链查找
    // ActivityResultRegistryOwner）会因 createConfigurationContext 的 wrapper
    // 链不含 Activity 而失败，导致首页定位权限 launcher 抛
    // No ActivityResultRegistryOwner。故从原始 baseContext 解析出 owner 显式补回。
    val registryOwner = remember(baseContext) {
        var cur: android.content.Context? = baseContext
        while (cur is android.content.ContextWrapper && cur !is androidx.activity.result.ActivityResultRegistryOwner) {
            cur = cur.baseContext
        }
        cur as? androidx.activity.result.ActivityResultRegistryOwner
    }
    check(registryOwner != null) { "KOiL: 无法从 baseContext 解析 ActivityResultRegistryOwner" }

    // 切到别的 App / 回桌面时主动清焦点。
    // 系统在窗口重新拿到焦点时会把焦点还给 ComposeView 上最后聚焦的那个节点 —— 首页录入卡的
    // 输入框正好就是它，于是回到 App 会「白弹一次键盘」；更糟的是首页那个
    // 「键盘可见 && 首页输入框有焦点 → formBringIntoView」的副作用会顺着 Pager 的滚动链
    // 把整页拽回首页，看起来像「自动跳到首页并把光标放进输入框」。
    // force = true 连 focus 组一起清，避免有节点残留可被系统恢复。
    val windowInfo = androidx.compose.ui.platform.LocalWindowInfo.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    LaunchedEffect(windowInfo) {
        snapshotFlow { windowInfo.isWindowFocused }
            .collect { isFocused -> if (!isFocused) focusManager.clearFocus(force = true) }
    }

    // 官方 AppHost 的做法：只有宿主把平台安全区、外部 padding 和导航 chrome 合并一次，
    // 页面用 LocalAppPageInsets 读。我们外层没有 rail / 搜索胶囊，两者恒为 0。
    val appPageInsets = rememberAppPageInsets(
        hostPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
        startAlreadyReserved = false,
        overlayStart = { 0.dp },
        searchTop = { 0.dp },
    )
    androidx.compose.runtime.CompositionLocalProvider(
        LocalAppPageInsets provides appPageInsets,
        // 把"应用语言"显式注入组合。Dialog/Popup 是独立组合根，会用窗口自己的
        // configuration 覆盖 LocalConfiguration/LocalContext（MainScreen 的覆盖到不了），
        // 而自定义 CompositionLocal 会随父组合继承 —— 弹窗据此把语言重新盖回去。
        LocalAppLocale provides locale,
        androidx.compose.ui.platform.LocalConfiguration provides overrideConfig,
        androidx.compose.ui.platform.LocalContext provides localizedContext,
        androidx.activity.compose.LocalActivityResultRegistryOwner provides registryOwner,
        // 模糊效果总开关：一路往下传给页面 Scaffold / 弹层 / 底栏，关掉即全部回落不透明
        LocalBlurEnabled provides blurEnabled,
    ) {
        KOiLTheme(darkTheme = darkTheme) {
        val surfaceColor = MiuixTheme.colorScheme.surface
        // 录制层与官方 GlassPage 一一对应：
        //  - wallpaperBackdrop：只录「固定壁纸」这一层（壁纸钉在屏幕上，翻页只移动其上的内容）
        //  - contentBackdrop：录 Pager 里所有页面的内容（官方页内的 `backdrop` 那一层）
        //  - pageBackdrop：录整个 Scaffold（底栏 + 内容 + 各页顶栏），供弹层/浮层采样，
        //    对应官方 `Scaffold(modifier = Modifier.layerBackdrop(pageBackdrop))`
        val wallpaperBackdrop = rememberLayerBackdrop()
        val contentBackdrop = rememberBlurBackdrop()
        val pageBackdrop = rememberLayerBackdrop()
        // 官方底栏是 `GlassNavigationBar(backdrop = backdrop)` —— 采「壁纸 + 内容」那一层，
        // 内容从底栏下面滚过时底栏会有真实折射。这里用同一语义：壁纸层 + Pager 内容层。
        val navBarBackdrop = if (blurEnabled && isRuntimeShaderSupported()) {
            if (contentBackdrop != null) rememberCombinedBackdrop(wallpaperBackdrop, contentBackdrop) else wallpaperBackdrop
        } else {
            null
        }
        // 根部注入容器尺寸（官方 App.kt 同款）：宽屏判断优先读它，不再只看窗口尺寸。
        // 这里同时就是原来的最底层填充容器，Scaffold 已透明，不铺背景会露出窗口底色。
        ContainerSizeProvider(
            modifier = Modifier
                .fillMaxSize()
                .background(surfaceColor),
        ) {
            // 顺序与官方 GlassPage 一致：先 layerBackdrop 再 background。
            // .background() 写在 layerBackdrop 之前的话，底色在录制层**外面**，
            // 录制层里只剩动态底；一旦关掉动态壁纸，层就是全透明的，所有玻璃
            // （卡片 / 顶栏 / 底栏）采样到空层 → 提亮成一片白灰块。
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .layerBackdrop(wallpaperBackdrop)
                    .background(surfaceColor),
            ) {
                // 动态壁纸已整站移除（只有「关于」页保留），这里只留 surface 纯色垫底。
                // 顺序仍是「先 layerBackdrop 再 background」：底色必须落在录制层内部，
                // 否则录制层是空的，全站玻璃采到空层会提亮成一片白灰块。
            }
            // ---- 宽屏侧边栏（官方 GlassNavigationRail）----
            // 库 KDoc 原文：“The rail is an overlay… Place it over the page, outside the
            // recorded backdrop. Move the page clear of the panel with progress.”
            // 所以 rail 挂在 NavDisplay 同级（见下方 Box），并且避让按 progress 连续驱动。
            val useRail = rememberIsWideScreen()
            val railState = if (useRail) {
                rememberGlassNavigationRailState(initialExpanded = navRailExpanded)
            } else {
                null
            }
            // 双栏开关只认「目标态」：展开 = 面板让位，收起 = 0。用动画中的 progress 判定
            // 会在展开/收起过渡里让布局反复在两栏与单栏之间跳。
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
            // 收起态胶囊压在顶栏中央：官方按 progress 隐藏标题，展开成左面板后标题重新露出
            val topBarTitleAlpha: () -> Float = remember(railState) { { railState?.progress ?: 1f } }
            // 收起态胶囊的整体高度遮挡：官方 56dp × (1 - progress)。
            // 双栏从栏的顶栏据此整体下移，避免标题与返回键被压在胶囊下面。
            val collapsedRailTopObstruction: () -> Dp = remember(railState) {
                { 56.dp * (1f - (railState?.progress ?: 1f)) }
            }
            if (railState != null) {
                // 用户点 rail 内的展开/收起按钮 → 写回设置（drop(1) 跳过首帧初始值）
                LaunchedEffect(railState) {
                    snapshotFlow { railState.expanded }.drop(1).collect { viewModel.setNavRailExpanded(it) }
                }
                // 存储值晚于首帧到达（或主题/语言重建）时，把持久化状态同步回 rail
                LaunchedEffect(navRailExpanded) { railState.expanded = navRailExpanded }
            }
            // rail 的玻璃底采样「壁纸 + 整页」的合成层：页面容器本身是透明的（底色来自壁纸层），
            // 只采整页层的话录到的多半是透明像素，玻璃就没有底材、看起来像块实色。
            // 与底栏同一套取样口径（rememberCombinedBackdrop）。
            val sidebarBackdrop = if (useRail && blurEnabled && isRuntimeShaderSupported()) {
                rememberCombinedBackdrop(wallpaperBackdrop, pageBackdrop)
            } else {
                null
            }
            // 收起态胶囊横在顶栏中央时，把它的起始位置交给顶栏做遮挡避让（官方参考实现 同名 local）
            val centerObstructionStart = if (
                railState != null && !railState.expanded && railState.collapsedWidth > 0.dp
            ) {
                railState.collapsedStart
            } else {
                Dp.Unspecified
            }
            // 四页用 HorizontalPager 承载（油价 / 添加 / 数据 / 设置）：
            // 页面常驻 + 滑动过渡动画，避免 when 切换整树销毁重建导致的卡顿
            val pagerState = rememberPagerState(pageCount = { 4 })
            val scope = rememberCoroutineScope()
            // 全局提示宿主：所有页面/弹窗共用一条 Snackbar 通道（替代散落的 Toast）
            val snackbarHostState = remember { SnackbarHostState() }
            // 根宿主 Scaffold 没有 bottomBar，Snackbar 默认贴底 12dp；这里实测页面 Scaffold
            // 的底部槽高并回填，让提示落在导航条上方（与官方 demo 的摆放一致）
            var snackbarBottomInset by remember { mutableStateOf(0.dp) }
            val selectedTab by remember { computedStateOf { pagerState.currentPage } }
            // 官方玻璃底栏的即时选中：点击 tab 时先本地置索引，指示器当场 spring 走位；
            // Pager 落位（settledPage 变化）后再交回 currentPage。官方 demo 是 onSelect 直接
            // set selectedIndex，我们这里由 Pager 派生，不补这一层指示器要等页面过半才动。
            var navBarImmediateIndex by remember { mutableStateOf<Int?>(null) }
            LaunchedEffect(pagerState) {
                snapshotFlow { pagerState.settledPage }.collect { navBarImmediateIndex = null }
            }
            // 二级页（关于 / 调价明细）改由导航层承载：back stack 里 Main 常驻，
            // 二级页作为 entry 压栈，转场与交互式侧滑返回由 NavDisplay 负责
            val backStack = remember { mutableStateListOf<NavKey>(Route.Main) }
            // 「记一笔」快捷方式：每次点都递增，首页据此滚回表单顶部
            var homeScrollSignal by remember { mutableIntStateOf(0) }
            // 宽屏设置双栏的右栏栈：与官方 AppNavigation 同构（左栏永远留在设置列表，
            // 二级页只压在这条栈里，不进 backStack）。窄屏时才走 nav.push 的整页打开。
            val settingsDetailStack = remember { mutableStateListOf<NavKey>() }
            val nav = remember(backStack) { NavController(backStack) }
            // 双栏开关按「容器宽度 − 目标让位 − 横向安全区」判定（官方 AppNavigation 同一口径），
            // 不读 Pager 页宽、也不读 rail 动画中的 progress：图 2 那种「收起侧栏后反而退回
            // 单栏」就是这两个口径叠在一起、卡在 761dp 边界上造成的。
            val horizontalSafe = rememberHorizontalSafeInsets()
            val containerWidthDp = with(LocalDensity.current) {
                LocalWindowInfo.current.containerSize.width.toDp()
            }
            val isSettingsDualPane =
                (containerWidthDp - targetRailStartInset - horizontalSafe.start - horizontalSafe.end) >= 761.dp
            // 单栏 ↔ 双栏切换时在两条栈之间搬页面，保证二级页不丢也不重复：
            // 进双栏 → 已 push 的整页二级页收进右栏并回到设置页；退单栏 → 右栏里的二级页
            // 还原成整页压栈。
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
                } else if (backStack.size == 1 && pagerState.currentPage == 3 && settingsDetailStack.isNotEmpty()) {
                    settingsDetailStack.toList().forEach { nav.push(it) }
                    settingsDetailStack.clear()
                }
            }
            // 通知点进来：状态变化才生效（App 已在前台时点通知走 onNewIntent，不重组就不会读到新值）
            LaunchedEffect(openAboutOnLaunch) {
                if (openAboutOnLaunch) {
                    if (backStack.last() != Route.About) nav.push(Route.About)
                    onOpenAboutHandled()
                }
            }
            // 油费月报通知：打开对应月份明细。与上面同一套「状态变化才生效」的理由。
            LaunchedEffect(openMonthOnLaunch) {
                if (openMonthOnLaunch != null) {
                    nav.push(Route.MonthDetail(openMonthOnLaunch))
                    onOpenMonthHandled()
                }
            }
            // 「记一笔」快捷方式：先退回四 tab 栈底（用户可能停在明细页），再切到添加页（第 1 页）。
            // 添加页首屏就是录入表单，所以不需要再找某个路由。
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

            // 一级页的返回手势：数据总览 / 设定不是首页，按返回先回首页，不退出应用；
            // 只在首页按返回才交给系统（Activity finish）。
            // 二级页（明细页 / 关于页）自己有 BackHandler，且比这里更内层注册、先消费事件；
            // enabled 里再排除一次，不依赖注册顺序兜底。
            BackHandler(enabled = selectedTab != 0 && backStack.last() == Route.Main) {
                scope.launch { pagerState.springAnimateToPage(0) }
            }

            // 导航项列表按标签缓存，避免每次重组都重新 listOf 四个 NavigationItem
            // （含 stringResource 解析）在 Pager 滑动引发的高频重组下造成纯浪费。
            val navHomeLabel = stringResource(R.string.koil_nav_home)
            val navInputLabel = stringResource(R.string.koil_nav_input)
            val navRecordsLabel = stringResource(R.string.koil_nav_records)
            val navSettingsLabel = stringResource(R.string.koil_nav_settings)
            // 符号图标先物化成 ImageVector 再进 remember 列表：toImageVector() 每次都会重建路径，
            // 放在列表 lambda 里等于每次重组白算一遍（lambda 内也不是 @Composable 作用域）。
            // 0 位首页：官方 HomeScreen 实心房子
            val navHomeIcon = remember { MiuixIcons.Symbol.HomeScreen.toImageVector() }
            // 1 位录入：官方 AiWriting（书写/落笔语义），与「记一笔」动作一致
            val navInputIcon = remember { MiuixIcons.Symbol.QuickNotes.toImageVector() }
            val navDataIcon = remember { MiuixIcons.Symbol.Data.toImageVector() }
            // 用官方示例底栏同款的 AppSettings（六边形齿轮）：`Settings` 是线稿齿轮，默认
            // Regular 330 下比同排「首页/数据」的实心字形细一圈；AppSettings 换上后再加到
            // Max，笔重与另外两个实心图标对齐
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
            // 官方 Glass 导航条的 items：与 basic NavigationItem 分开构造，两者类型不同。
            // 底栏固定「图标 + 文字」——Glass 组件没有 showLabel 开关，item 的 label 直接上屏。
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

            // 横移返回：方向取物理方向（不随布局镜像），RTL 下反过来
            val swipeBackDirection = if (LocalLayoutDirection.current == LayoutDirection.Rtl) {
                NavSwipeDirection.RightToLeft
            } else {
                NavSwipeDirection.LeftToRight
            }
            val swipeDismiss = if (swipeDismissEnabled) swipeBackDirection else null

            // 官方 AppPageInsets 契约：以浮层形式存在的侧栏算进 contentInsets 的起始侧。
            // overlayStart 在 layout 阶段惰性读（动画期间不触发整页重组），pageContentPadding
            // 再把它并进每页的 start —— 五个页面不需要各自传 extraStart。
            val appPageInsetsWithRail = rememberAppPageInsets(
                hostPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                startAlreadyReserved = false,
                overlayStart = railStartInset,
                searchTop = { 0.dp },
            )
            // 双栏右栏专用：右栏的起点不在屏幕起始边缘，横向只该吃 End 侧安全区
            // （官方对应 LocalHorizontalCutoutSides = End），overlayStart 也必须归零。
            // startAlreadyReserved = true 正是这个语义：safeInsets 丢掉 Start 侧。
            val appPageInsetsDualPane = rememberAppPageInsets(
                hostPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                startAlreadyReserved = true,
                overlayStart = { 0.dp },
                searchTop = { 0.dp },
            )
            androidx.compose.runtime.CompositionLocalProvider(
                LocalWallpaperBackdrop provides wallpaperBackdrop,
                // 弹层/浮层采样「整页」（对应官方 GlassDialog/GlassBottomSheet 的 backdrop = pageBackdrop）
                LocalPageBackdrop provides pageBackdrop,
                LocalSnackbarHostState provides snackbarHostState,
                // 侧栏起始内缩作用到页面内容与顶栏：前者由 AppPageInsets 并进各页 start，
                // 后者让顶栏内容右移，避免展开的面板压住标题与返回键
                LocalAppPageInsets provides appPageInsetsWithRail,
                // 顶栏由 appPageTopBarInsets() 自己消费 contentInsets（含侧栏 overlayStart），
                // 页面内容由 pageContentPadding 并入同一份 start —— 两者各取一次，不叠加。
                LocalTopAppBarTitleAlpha provides topBarTitleAlpha,
                // 收起态胶囊压顶栏中央：顶栏据此把标题/按钮让开（未收起时 Unspecified）
                LocalTopAppBarCenterObstructionStart provides centerObstructionStart,
            ) {
                // 根弹层宿主：官方 example 的 GlassPageHost 就是这个角色。它只负责
                // popupHost（承载 GlassDialog / GlassBottomSheet / 下拉面板），**不挂
                // layerBackdrop、不录制**。这样弹层落在 pageBackdrop 录制层之外，
                // 玻璃采样「整页含顶栏底栏、排除弹层自身」才成立；否则弹层被录进
                // 自己正在采的层里，轻则背景错位透出自己，重则绘制期重入直接闪退。
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = Color.Transparent,
                    contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
                    // 提示挂在根宿主：盖在页面与底栏之上、弹层之下，切页不中断
                    snackbarHost = {
                        SnackbarHost(
                            state = snackbarHostState,
                            // 二级页（关于 / 油价明细）没有底栏，提示回到贴底
                            modifier = Modifier.padding(
                                // 宽屏由侧边栏导航，底栏消失 → 提示回到贴底
                                bottom = if (backStack.last() == Route.Main && railState == null) snackbarBottomInset else 0.dp,
                            ),
                        )
                    },
                ) {
            // 宽屏外壳：外层只裁溢出（clipToBounds），不加底色，壁纸照原样透出来。
            // NavDisplay 与 rail 同级；rail 不进入任何录制层，玻璃底采样整页录制层
            // （pageBackdrop，由各页 Scaffold 录制，rail 在其之外，取样不自我包含）。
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
            // 官方参考实现 同款：主页面内解除收起胶囊的中央遮挡约束（主页面顶栏自带宽标题布局）
            androidx.compose.runtime.CompositionLocalProvider(
                LocalTopAppBarCenterObstructionStart provides Dp.Unspecified,
            ) {
            Scaffold(
                    // 官方：Scaffold(modifier = Modifier.fillMaxSize().layerBackdrop(pageBackdrop))
                    // 录「顶栏 + 底栏 + 内容」整页，排除弹层与 scrim
                    modifier = Modifier.layerBackdrop(pageBackdrop),
                    containerColor = Color.Transparent,
                    // 弹层统一交给外层根宿主渲染：这层在录制层内部，若也渲染弹层，
                    // 弹层会被录进 pageBackdrop，采样即自我包含。
                    popupHost = {},
                    bottomBar = {
                        // 宽屏走侧边栏（官方形态：rail 替代底栏），底栏槽位整体不摆放
                        if (railState == null) {
                        val bottomBarDensity = LocalDensity.current
                        // 实测底栏高度：底部 inset 由导航条组件自己算（含 navigationBars），
                        // 量到的就是 Scaffold 摆放 Snackbar 时会用到的那段高度
                        Box(
                            modifier = Modifier.onGloballyPositioned { coords ->
                                val h = with(bottomBarDensity) { coords.size.height.toDp() }
                                if (h != snackbarBottomInset) snackbarBottomInset = h
                            },
                        ) {
                        if (isFloatingStyleIos) {
                            // iOS 液态玻璃悬浮导航条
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
                            // 官方 OS4 玻璃胶囊导航条：材质、描边、阴影由组件内置，
                            // 不再自己叠 textureBlur。底部 inset 由组件自己按 navigationBars 计算
                            // （与自研 iOS 底栏一致），Scaffold 的 bottomBar 槽位不重复消费。
                            GlassNavigationBar(
                                items = glassNavigationItems,
                                selectedIndex = navBarImmediateIndex ?: selectedTab,
                                onSelect = { index ->
                                    navBarImmediateIndex = index
                                    scope.launch { pagerState.springAnimateToPage(index) }
                                },
                                backdrop = navBarBackdrop,
                                // 描边取全站同一基准（静态版，底栏不随倾斜重组）
                                stroke = rememberKOiLGlassEdgeStrokeStatic(
                                    isDark = LocalKOiLDarkTheme.current,
                                    spec = rememberEffectiveGlassSpec(),
                                ),
                                // 横向 16.dp 对齐官方 demo（demo 用 padding(16.dp)）。
                                // 底部不自己补：交给组件 defaultWindowInsetsPadding 的
                                // 系统导航条 inset（16dp 以内给 20dp，见官方 bottomPaddingProvider）。
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp),
                            )
                        }
                        }
                        }
                    },
                ) { innerPadding ->
                    // 页面容器全屏（内容延伸到悬浮条下方，
                    // 槽位区域显示页面内容本身而非裸露背景色带），
                    // 顶部 inset 交给各页内 Scaffold 的 TopAppBar 处理（外层 MainPage
                    // Scaffold 只传 bottomPadding，内层 page Scaffold 管 topBar），此处不加 top padding。
                    // 底栏采样固定壁纸层（见上方 navBarBackdrop），不再录制整页内容。
                    val contentModifier = Modifier.fillMaxSize()
                    // 底部留白直接取 Scaffold 算出的槽高：悬浮胶囊与普通栏都适用，
                    // 不再按"胶囊高度 + 20dp"硬编码猜测（胶囊尺寸一变就会错）
                    val bottomPad = innerPadding.calculateBottomPadding()
                    // Pager 内容录制层：录所有页面内容（不含底栏 —— 底栏是 Scaffold 的
                    // bottomBar 槽位，不在本录制树内，底栏采样它不会自采样）。
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (contentBackdrop != null) Modifier.layerBackdrop(contentBackdrop) else Modifier),
                    ) {
                        // flingBehavior 用 miuix PagerNavigationSpringSpec：
                        // 页面切换/松手回弹的弹簧曲线统一，避免默认 fling 的
                        // 生硬 snap 造成的"卡一下"观感。
                        // 这两个都是 @Composable 且内部自带 remember（foundation PagerDefaults），
                        // 每次重组新建对象的说法不成立，不要在外面再包 remember。
                        val pagerFlingBehavior = PagerDefaults.flingBehavior(
                            state = pagerState,
                            snapAnimationSpec = PagerNavigationSpringSpec,
                        )
                        // miuix 定制手势管线：跨轴拦截器接管左右滑动
                        // （页面内垂直滚动与 Pager 横向滑动不打架）+ 配套嵌套滚动连接。
                        // 注意：拦截器仅作用于 Pager 内三个 tab 页；调价记录明细页已提升为
                        // MainScreen 级全屏页（脱离 Pager，见下方 if(showOilPriceDetail)），
                        // 因此其省份横滑条/走势图拖动不受拦截器影响（二级页同理）。
                        // 0.9.5 的 Pager 拦截 API 仍在（miuix-ui 的 PagerGestureUtilsKt / PagerGestureNestedScrollConnection）：
                        // cross_axis 模式下由拦截器接管左右滑动（先判主轴，页面内垂直滚动与翻页不打架），
                        // 同时关掉 Pager 自带滑动，避免两条手势管线互相抢；native 模式则完全交回 Pager。
                        // 拦截器仅作用于 Pager 内三个 tab 页；调价明细/关于页已提升到 Pager 之外，不受影响。
                        val nativePagerNestedScrollConnection = PagerDefaults.pageNestedScrollConnection(
                            state = pagerState,
                            orientation = Orientation.Horizontal,
                        )
                        // 三页同一套手势管线：数据页不再有"整页横滑切档"，也就不需要按页把
                        // mode 临时退回 Native / 关掉 Pager 自身横滑。早先那样做时，一旦用户开着
                        // 跨轴拦截（cross_axis），数据页是"拦截器不装节点 + Pager 自己被关"，
                        // 横滑两边都没人接 → 数据页滑不动。这里统一交给设置里的模式处理，
                        // 也顺带消掉了"mode 在 settle 途中按页切换 → 拦截器 detach 取消 settle
                        // → 页面卡在两页中间"的那个老问题（现在 mode 不再随当前页变化）。
                        HorizontalPager(
                                state = pagerState,
                                // 跨轴拦截：横滑前先判主轴（页面内垂直滚动与翻页不打架）；
                                // native 模式由 miuix 把手势原样交回 Pager
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pagerGestureOverride(
                                        pagerState = pagerState,
                                        flingBehavior = pagerFlingBehavior,
                                        mode = pagerInterceptionMode,
                                    ),
                                verticalAlignment = Alignment.Top,
                                // 预载相邻页：滑动时页面已组合完毕，动画帧只有绘制无组合，
                                // 避免切换时整页首帧组合造成的掉帧
                                beyondViewportPageCount = 1,
                                overscrollEffect = null,
                                // 拦截器模式下由跨轴拦截节点接管横滑，Pager 自带滑动关掉，
                                // 避免两条手势管线互相抢；native 模式则完全交给 Pager。
                                userScrollEnabled = !interceptPagerGestures,
                                pageNestedScrollConnection = if (interceptPagerGestures) {
                                    PagerGestureNestedScrollConnection
                                } else {
                                    nativePagerNestedScrollConnection
                                },
                                flingBehavior = pagerFlingBehavior,
                        ) { page ->
                            // 动态底已提到 Pager 之外（全局一份常驻播放），页面里不需要
                            // 再按可见性择时推进色阶。
                            when (page) {
                                    0 -> PriceHomeScreen(
                                        modifier = contentModifier,
                                        bottomPadding = bottomPad,
                                        // 首页资料库卡右列「記錄」胶囊 → 调价记录明细页
                                        onOpenRecords = { nav.push(Route.PriceDbDiagnostics) },
                                    )
                                    1 -> HomeScreen(
                                        modifier = contentModifier,
                                        bottomPadding = bottomPad,
                                        // 添加页本月/上月油费栏：点进该月明细
                                        onOpenMonth = { monthKey -> nav.push(Route.MonthDetail(monthKey)) },
                                        scrollToTopSignal = homeScrollSignal,
                                    )
                                    2 -> OverviewScreen(
                                        modifier = contentModifier,
                                        bottomPadding = bottomPad,
                                        // #5 空态「去录入」一键跳转录入页：与底部导航一致走 springAnimateToPage
                                        onNavigateToAdd = { scope.launch { pagerState.springAnimateToPage(1) } },
                                        // 月度索引行：点进该月明细
                                        onOpenMonth = { monthKey -> nav.push(Route.MonthDetail(monthKey)) },
                                    )
                                    3 -> BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                                        // 设置双栏：阈值与主栏宽度照官方 AppNavigation.kt ——
                                        // available >= 761dp（主栏 360 起 + 1dp 分隔 + 从栏 400 起）才分栏，
                                        // 主栏 = available × 0.36 钳在 360..400dp，再补回侧栏与安全区的起始让位。
                                        val layoutDirection = LocalLayoutDirection.current
                                        val safePv = WindowInsets.safeDrawing.asPaddingValues()
                                        val safeStart = safePv.calculateStartPadding(layoutDirection)
                                        val safeEnd = safePv.calculateEndPadding(layoutDirection)
                                        val railNow = railStartInset()
                                        val availableWidth = (maxWidth - railNow - safeStart - safeEnd)
                                            .coerceAtLeast(0.dp)
                                        val navigateSettings: (NavKey) -> Unit = { route ->
                                            if (settingsDetailStack.size != 1 || settingsDetailStack.first() != route) {
                                                settingsDetailStack.clear()
                                                settingsDetailStack.add(route)
                                            }
                                        }
                                        if (isSettingsDualPane) {
                                            val masterWidth =
                                                (availableWidth * 0.36f).coerceIn(360.dp, 400.dp) + railNow + safeStart
                                            Row(modifier = Modifier.fillMaxSize()) {
                                                Box(
                                                    modifier = Modifier
                                                        .width(masterWidth)
                                                        .fillMaxHeight()
                                                        .clipToBounds(),
                                                ) {
                                                    SettingsScreen(
                                                        modifier = Modifier.fillMaxSize(),
                                                        bottomPadding = bottomPad,
                                                        onOpenDiagnostics = { navigateSettings(Route.PriceDbDiagnostics) },
                                                        onOpenAbout = { navigateSettings(Route.About) },
                                                        onOpenMore = { navigateSettings(Route.More) },
                                                    )
                                                }
                                                KOiLVerticalDivider()
                                                Box(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .fillMaxHeight()
                                                        .clipToBounds(),
                                                ) {
                                                    // 右栏已落在侧栏让位之外：overlayStart 归零，
                                                    // 压缩胶囊的中央遮挡约束也解除（右栏没有胶囊横在上面）。
                                                    androidx.compose.runtime.CompositionLocalProvider(
                                                        LocalAppPageInsets provides appPageInsetsDualPane,
                                                        LocalTopAppBarCenterObstructionStart provides Dp.Unspecified,
                                                        // 官方右栏把标题透明度交回默认 1：全局那份是按侧栏进度
                                                        // 淡出的，右栏本来就不在侧栏下面，不能跟着一起消失。
                                                        LocalTopAppBarTitleAlpha provides { 1f },
                                                        // 官方右栏同款：顶栏整体下移，避开收起的侧栏胶囊
                                                        LocalTopBarExtraTopInset provides collapsedRailTopObstruction,
                                                    ) {
                                                        when (settingsDetailStack.firstOrNull()) {
                                                            Route.About -> AboutScreen(
                                                                onBack = { settingsDetailStack.clear() },
                                                                embedded = true,
                                                            )
                                                            // 明细与诊断已并成一页，右栏只剩这一个二级页
                                                            Route.PriceDbDiagnostics -> OilPriceDetailScreen(
                                                                onBack = { settingsDetailStack.clear() },
                                                                embedded = true,
                                                            )
                                                            Route.More -> SettingsMoreScreen(
                                                                onBack = { settingsDetailStack.clear() },
                                                                embedded = true,
                                                            )
                                                            else -> Box(
                                                                modifier = Modifier.fillMaxSize(),
                                                                contentAlignment = Alignment.Center,
                                                            ) {
                                                                Text(
                                                                    text = stringResource(R.string.koil_settings_select_item),
                                                                    fontSize = KOiLType.Subtitle,
                                                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        } else {
                                            // 单栏：二级页走整页压栈。右栏栈的搬运由上面
                                            // isSettingsDualPane 的迁移逻辑统一负责，这里不重复清栈。
                                            SettingsScreen(
                                                modifier = contentModifier,
                                                bottomPadding = bottomPad,
                                                onOpenDiagnostics = { nav.push(Route.PriceDbDiagnostics) },
                                                onOpenAbout = { nav.push(Route.About) },
                                                onOpenMore = { nav.push(Route.More) },
                                            )
                                        }
                                    }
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
                // 明细与诊断同一个页面（原 Route.OilPriceDetail 已并入这里）
                entry<Route.PriceDbDiagnostics>(swipeDismiss = swipeDismiss) {
                    OilPriceDetailScreen(onBack = { nav.pop() })
                }
                entry<Route.More>(swipeDismiss = swipeDismiss) {
                    SettingsMoreScreen(onBack = { nav.pop() })
                }
            }
            if (railState != null) {
                // 与分组卡片同一套描边：材质仍由库按主题生成（模糊 + 三层色层），
                // 只把边换成全站那条 tilt 驱动描边 —— 展开态面板与收起态胶囊是同一组件的
                // 两种形态，参数一次注入两边同时生效。
                val railGlassSpec = rememberEffectiveGlassSpec()
                val railIsDark = LocalKOiLDarkTheme.current
                val railEdgeStroke = rememberKOiLGlassEdgeStroke(isDark = railIsDark, spec = railGlassSpec)
                // 与分段控件/胶囊同一门槛（含 isRuntimeShaderSupported），别少写一条
                val railGlassActive = rememberGlassActive(sidebarBackdrop)
                val railShowsEdge = railGlassActive &&
                    railGlassSpec.edgeTier != KOiLGlassEdgeTier.Disabled
                // 库 KDoc：selectedIndex = -1 表示「当前不在任何一级目标」（二级页）；
                // 从二级页点 tab 时先把栈收回 Main 再切页。
                GlassNavigationRail(
                    items = glassNavigationItems,
                    selectedIndex = if (backStack.last() == Route.Main) navBarImmediateIndex ?: selectedTab else -1,
                    onSelect = { index ->
                        if (backStack.last() != Route.Main) nav.popUntil { it is Route.Main }
                        navBarImmediateIndex = index
                        // 官方参考实现：rail 展开时不做 Pager 动画切页（animatePageChanges = !expanded）
                        if (railState.expanded) {
                            scope.launch { pagerState.scrollToPage(index) }
                        } else {
                            scope.launch { pagerState.springAnimateToPage(index) }
                        }
                    },
                    backdrop = sidebarBackdrop,
                    state = railState,
                    // 材质必须是静态 puredThinGlass，不能用库默认的 dynamicGlassMaterial：
                    // rail 正好压在顶栏区域，dynamic 会被顶栏那份「实心按钮材质」带着走，
                    // 收起胶囊就变成一块不透明灰 —— 与分段控件/分组卡片对不上
                    // 材质走全站唯一入口（与卡片/胶囊/分段条同一份，含动态取色的第三层替换），
                    // 不再在这里另写一遍 puredThinGlass
                    material = rememberKOiLGlassMaterial(isDark = railIsDark),
                    stroke = if (railShowsEdge) railEdgeStroke.value else null,
                    // 指示块（收起态被选中的那一格）与分段控件同一口径：
                    // 暗色 13.3%/按下 26%，亮色 6%/14%
                    indicatorColor = MiuixTheme.colorScheme.onSurface.copy(
                        alpha = KOiLIndicatorAlpha.rest(railIsDark),
                    ),
                    indicatorPressedColor = MiuixTheme.colorScheme.onSurface.copy(
                        alpha = KOiLIndicatorAlpha.pressed(railIsDark),
                    ),
                    // 阴影也走全站那一个常量：rail 与卡片、分段条、浮层同口径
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

/** 横向安全区：刘海 + 导航条（不含状态栏），与官方窗口尺寸判定同一口径。 */
@Composable
private fun rememberHorizontalSafeInsets(): HorizontalSafeInsets {
    val layoutDirection = LocalLayoutDirection.current
    val padding = WindowInsets.displayCutout.union(WindowInsets.navigationBars).asPaddingValues()
    return HorizontalSafeInsets(
        start = padding.calculateStartPadding(layoutDirection),
        end = padding.calculateEndPadding(layoutDirection),
    )
}
