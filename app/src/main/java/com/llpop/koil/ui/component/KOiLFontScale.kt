package com.llpop.koil.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp

/**
 * Fixed slots that hold text scale with the system font scale.
 *
 * In Compose `sp` multiplies by fontScale automatically while `dp` does not — a 48sp price placed in a 60dp slot
 * gets its line height squeezed by the parent constraint once the system font scale reaches 1.3, clipping the bottom of the glyphs
 * (this project used to overflow by 4dp inside 54dp and survived only because the glyphs themselves held it up).
 *
 * The approach here scales the whole geometry by the same ratio instead of tuning cell by cell: slots, seams and the whole card height multiply together,
 * and the proportions between the centre lines inside the block (the main cell's price centre and which row of the right column) stay exactly the same, only the block grows taller.
 * At the default fontScale 1.0 the original values are returned, so the finalized 150dp / 77dp are unaffected.
 *
 * Cap at 1.6: there is no layout room beyond that, and 1.6 already covers the system's extra-large tier, so letting content grow on its own is preferable.
 */
@Composable
@ReadOnlyComposable
fun fontScaled(base: Dp): Dp {
    val scale = LocalDensity.current.fontScale.coerceIn(1f, MAX_FONT_SCALE)
    return base * scale
}

private const val MAX_FONT_SCALE = 1.6f
