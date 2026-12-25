package com.llpop.koil.ui.component

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Whether the current content is drawn on a glass surface (provided by [CardSegment] once glass really applies).
 *
 * Purpose: a glass card's base is the sampled wallpaper plus blending, not surfaceContainer, so boundary colours designed for solid cards
 * ([top.yukonga.miuix.kmp.basic.DividerDefaults.DividerColor] and the like) go wrong — the light theme's pale grey line
 * is nearly invisible on bright glass and the dark theme's grey line looks dirty on deep glass. Reading this local lets children switch to
 * the low-alpha onSurface neutral line that follows onSurface, so they stay in step with the glass's own light and dark.
 */
val LocalOnGlassSurface = staticCompositionLocalOf { false }
