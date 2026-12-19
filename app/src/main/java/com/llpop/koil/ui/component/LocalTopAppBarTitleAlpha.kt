package com.llpop.koil.ui.component

import androidx.compose.runtime.compositionLocalOf

/** Whole-page title alpha for the top bar (used by search-bar / popup transitions, read on demand); always 1f by default */
val LocalTopAppBarTitleAlpha = compositionLocalOf<() -> Float> { { 1f } }
