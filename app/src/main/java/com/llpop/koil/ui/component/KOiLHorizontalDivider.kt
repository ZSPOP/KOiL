package com.llpop.koil.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import top.yukonga.miuix.kmp.basic.DividerDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The page-wide divider.
 *
 * Thickness and colour are fixed once inside the component and the call site only decides padding (Modifier),
 * rather than each page naming its own thickness / color and leaving lines of different weight inside one app.
 *
 * Drawn inside a glass card ([LocalOnGlassSurface] is true) it switches to a low-alpha onSurface neutral line:
 * the theme's dividerLine is defined for solid surfaceContainer (light #E0E0E0 / dark #393939) and
 * on a glass sheet showing the sampled wallpaper it would be invisible on one side and dirty on the other; onSurface adapts to light and dark by itself
 * (whitish on a dark theme, blackish on a light one) and follows the glass brightness most reliably.
 */
@Composable
fun KOiLHorizontalDivider(modifier: Modifier = Modifier) {
    val onGlass = LocalOnGlassSurface.current
    HorizontalDivider(
        modifier = modifier,
        thickness = DividerDefaults.Thickness,
        color = if (onGlass) {
            MiuixTheme.colorScheme.onSurface.copy(alpha = 0.09f)
        } else {
            DividerDefaults.DividerColor
        },
    )
}
