package com.llpop.koil.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.ui.component.AppPageInsets
import com.llpop.koil.ui.component.KOiLVerticalDivider
import com.llpop.koil.ui.component.LocalAppPageInsets
import com.llpop.koil.ui.component.LocalTopAppBarCenterObstructionStart
import com.llpop.koil.ui.component.LocalTopAppBarTitleAlpha
import com.llpop.koil.ui.component.blur.LocalTopBarExtraTopInset
import com.llpop.koil.ui.navigation.Route
import com.llpop.koil.ui.screen.SettingsScreen
import com.llpop.koil.ui.screen.settings.AboutScreen
import com.llpop.koil.ui.screen.settings.OilPriceDetailScreen
import com.llpop.koil.ui.screen.settings.SettingsMoreScreen
import com.llpop.koil.ui.theme.KOiLType
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.nav.core.NavController
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 设置页宿主形态：主栏 + 可选右栏（二级页）。
 *
 * 设置双栏：阈值与主栏宽度照官方 AppNavigation.kt ——
 * available >= 761dp（主栏 360 起 + 1dp 分隔 + 从栏 400 起）才分栏，
 * 主栏 = available × 0.36 钳在 360..400dp，再补回侧栏与安全区的起始让位。
 *
 * 单栏时二级页走整页压栈；两栏之间搬页面的迁移逻辑在 MainScreen（isSettingsDualPane），
 * 这里只负责摆放。
 */
@Composable
internal fun MainSettingsPage(
    contentModifier: Modifier,
    bottomPadding: Dp,
    railStartInset: () -> Dp,
    isSettingsDualPane: Boolean,
    settingsDetailStack: SnapshotStateList<NavKey>,
    nav: NavController,
    dualPaneInsets: AppPageInsets,
    collapsedRailTopObstruction: () -> Dp,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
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
                        bottomPadding = bottomPadding,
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
                    CompositionLocalProvider(
                        LocalAppPageInsets provides dualPaneInsets,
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
                bottomPadding = bottomPadding,
                onOpenDiagnostics = { nav.push(Route.PriceDbDiagnostics) },
                onOpenAbout = { nav.push(Route.About) },
                onOpenMore = { nav.push(Route.More) },
            )
        }
    }
}
