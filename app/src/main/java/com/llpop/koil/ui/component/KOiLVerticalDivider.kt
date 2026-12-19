package com.llpop.koil.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import top.yukonga.miuix.kmp.basic.DividerDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The page-wide vertical divider: the boundary between two columns side by side, or a 1dp line between two blocks on one row.
 *
 * The same basis as [KOiLHorizontalDivider] — thickness and colour are decided once here and the call site only decides height,
 * with no page writing its own width/height/background. Inside a glass card ([LocalOnGlassSurface] is true) it likewise switches
 * to the low-alpha onSurface neutral line; the reasoning is in the horizontal one's comment.
 */
@Composable
fun KOiLVerticalDivider(modifier: Modifier = Modifier) {
    val onGlass = LocalOnGlassSurface.current
    Box(
        modifier = modifier
            .width(DividerDefaults.Thickness)
            .fillMaxHeight()
            .background(
                if (onGlass) {
                    MiuixTheme.colorScheme.onSurface.copy(alpha = 0.09f)
                } else {
                    DividerDefaults.DividerColor
                },
            ),
    )
}
