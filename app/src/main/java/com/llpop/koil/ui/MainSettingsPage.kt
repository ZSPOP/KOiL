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
import com.llpop.koil.ui.screen.settings.PriceAdjustRecordScreen
import com.llpop.koil.ui.screen.settings.GeneralSettingsScreen
import com.llpop.koil.ui.theme.KOiLType
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.nav.core.NavController
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The settings page's host form: main column + optional right column (secondary page).
 *
 * Two-column settings: the threshold and main column width follow the official AppNavigation.kt —
 * split only when available >= 761dp (main column from 360 + 1dp divider + secondary from 400),
 * main column = available × 0.36 clamped to 360..400dp, plus the start yield for the rail and safe area.
 *
 * In single column the secondary page is pushed full-page; the logic moving pages between the columns lives in MainScreen (isSettingsDualPane),
 * and this only does the placement.
 */
@Composable
internal fun MainSettingsPage(
    modifier: Modifier,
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
                        onOpenDiagnostics = { navigateSettings(Route.PriceAdjustRecords) },
                        onOpenAbout = { navigateSettings(Route.About) },
                        onOpenGeneralSettings = { navigateSettings(Route.GeneralSettings) },
                    )
                }
                KOiLVerticalDivider()
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clipToBounds(),
                ) {
                    // The right column already sits outside the rail's yield: overlayStart is zero,
                    // and the capsule's central obstruction is lifted too (nothing crosses the right column).
                    CompositionLocalProvider(
                        LocalAppPageInsets provides dualPaneInsets,
                        LocalTopAppBarCenterObstructionStart provides Dp.Unspecified,
                        // The official right column hands title alpha back to the default 1: the global one fades by rail progress
                        // and the right column is never under the rail, so it must not vanish with it.
                        LocalTopAppBarTitleAlpha provides { 1f },
                        // As the official right column: the whole top bar shifts down to clear the collapsed rail capsule
                        LocalTopBarExtraTopInset provides collapsedRailTopObstruction,
                    ) {
                        when (settingsDetailStack.firstOrNull()) {
                            Route.About -> AboutScreen(
                                onBack = { settingsDetailStack.clear() },
                                embedded = true,
                            )
                            // Detail and diagnostics are now one page, so this is the only secondary page on the right
                            Route.PriceAdjustRecords -> PriceAdjustRecordScreen(
                                onBack = { settingsDetailStack.clear() },
                                embedded = true,
                            )
                            Route.GeneralSettings -> GeneralSettingsScreen(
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
            // Single column: the secondary page is pushed full-page. Moving pages on the right stack is handled
            // by the isSettingsDualPane migration above; no stack clearing is repeated here.
            SettingsScreen(
                modifier = modifier,
                bottomPadding = bottomPadding,
                onOpenDiagnostics = { nav.push(Route.PriceAdjustRecords) },
                onOpenAbout = { nav.push(Route.About) },
                onOpenGeneralSettings = { nav.push(Route.GeneralSettings) },
            )
        }
    }
}
