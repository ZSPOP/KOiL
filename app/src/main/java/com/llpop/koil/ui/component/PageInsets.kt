package com.llpop.koil.ui.component

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * The uniform spacing from the last line of content to the top edge of the keyboard when it is up.
 *
 * Every "input content the keyboard can push up" uses it instead of picking a number per site (8 / 16 / 20 were mixed):
 * the gap under the raised home entry card and the bottom padding of a form sheet while the keyboard is visible.
 * The bottom placeholder when the keyboard is down (system navigation bar, floating bottom bar) is not part of this basis; each follows its real height.
 */
val ImeGap = 12.dp

/**
 * Content padding on all four sides of a page: the larger of [innerPadding] / [outerPadding] per side, plus [extraXxx].
 *
 * Why not stitch `PaddingValues(top = ..., bottom = ...)` by hand: with stacked Scaffolds (outer bottom slot
 * + inner top bar) each computed padding is a floor rather than a fixed value, so assigning directly makes them overwrite each other —
 * a taller outer slot gets eaten by the inner's smaller value, or the reverse. Taking max makes every layer's demand hold, and adding a layer (split screen / side rail / search field)
 * only needs it wired in, without going back to redo every page's stitching.
 */
@Composable
fun pageContentPadding(
    innerPadding: PaddingValues,
    outerPadding: PaddingValues = PaddingValues(0.dp),
    extraTop: Dp = 0.dp,
    extraStart: Dp = 0.dp,
    extraEnd: Dp = 0.dp,
    extraBottom: Dp = 0.dp,
): PaddingValues {
    // Consistent with the official PageUtils.kt's pageContentPadding: also folded into LocalAppPageInsets.contentInsets,
    // which supplies horizontal / top safe areas uniformly; pages no longer attach horizontalCutoutPadding themselves.
    val pagePadding = LocalAppPageInsets.current.contentInsets.asPaddingValues()
    return remember(innerPadding, outerPadding, pagePadding, extraTop, extraStart, extraEnd, extraBottom) {
        object : PaddingValues {
            override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp = maxOf(
                innerPadding.calculateLeftPadding(layoutDirection),
                outerPadding.calculateLeftPadding(layoutDirection),
                pagePadding.calculateLeftPadding(layoutDirection),
            ) + if (layoutDirection == LayoutDirection.Ltr) extraStart else extraEnd

            override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp = maxOf(
                innerPadding.calculateRightPadding(layoutDirection),
                outerPadding.calculateRightPadding(layoutDirection),
                pagePadding.calculateRightPadding(layoutDirection),
            ) + if (layoutDirection == LayoutDirection.Rtl) extraStart else extraEnd

            override fun calculateTopPadding(): Dp = maxOf(
                innerPadding.calculateTopPadding(),
                outerPadding.calculateTopPadding(),
                pagePadding.calculateTopPadding(),
            ) + extraTop

            override fun calculateBottomPadding(): Dp = maxOf(
                innerPadding.calculateBottomPadding(),
                outerPadding.calculateBottomPadding(),
                pagePadding.calculateBottomPadding(),
            ) + extraBottom
        }
    }
}
