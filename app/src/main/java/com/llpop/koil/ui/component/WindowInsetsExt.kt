package com.llpop.koil.ui.component

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Horizontal safe area: the notch / punch hole and the landscape navigation bar only use the horizontal component.
 * It is 0 on a portrait phone and non-zero only in landscape or with a foldable unfolded.
 */
@Composable
fun Modifier.horizontalCutoutPadding(): Modifier = this
    .windowInsetsPadding(
        WindowInsets.displayCutout.union(WindowInsets.navigationBars).only(WindowInsetsSides.Horizontal),
    )
