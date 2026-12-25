package com.llpop.koil.ui.component

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp

/**
 * The starting boundary available to the top bar's centre: when a wide screen's side rail is collapsed the capsule sits across the top bar's centre
 * and the top bar gives its central title / buttons way from it; `Dp.Unspecified` means no limit.
 *
 * Mirrors the official reference `LocalTopAppBarCenterObstructionStart`; the value comes from
 * `GlassNavigationRailState.collapsedStart`.
 */
val LocalTopAppBarCenterObstructionStart = compositionLocalOf<Dp> { Dp.Unspecified }
