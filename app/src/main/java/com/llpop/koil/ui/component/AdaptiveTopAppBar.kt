package com.llpop.koil.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.offset
import com.llpop.koil.R
import com.llpop.koil.ui.component.blur.LocalBlurEnabled
import com.llpop.koil.ui.component.blur.LocalTopBarExtraTopInset
import com.llpop.koil.ui.component.blur.LocalTopBarStartInset
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.component.effect.KOiLGlassEdgeTier
import com.llpop.koil.util.rememberIsWideScreen

/** Start inset: on wide screens / with a rail, shifts the whole top bar content right without touching the measurement overflow check */
private fun Modifier.topBarStartInset(startInset: () -> Dp): Modifier = layout { measurable, constraints ->
    val insetPx = startInset().roundToPx().coerceIn(0, constraints.maxWidth)
    if (insetPx == 0) {
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
    } else {
        val placeable = measurable.measure(constraints.offset(horizontal = -insetPx))
        layout(placeable.width + insetPx, placeable.height) {
            placeable.placeRelative(insetPx, 0)
        }
    }
}

/** Extra top inset: shifts the content down and grows the measured height by the same amount (isomorphic to the official topBarExtraTopInset) */
private fun Modifier.topBarExtraTopInset(extraTopInset: () -> Dp): Modifier = layout { measurable, constraints ->
    val extraPx = extraTopInset().roundToPx().coerceAtLeast(0)
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height + extraPx) {
        placeable.placeRelative(0, extraPx)
    }
}

/**
 * The unified entry for top bars: gathers the backdrop / blur switch / gradient band "library-level defaults" in one place,
 * and pages pass only business parameters. Width and collapse rules are still decided by the caller.
 */
@Composable
fun AdaptiveTopAppBar(
    title: String,
    modifier: Modifier = Modifier,
    contentModifier: Modifier = Modifier,
    expandable: Boolean = !rememberIsWideScreen(),
    subtitle: String = "",
    titleColor: Color = MiuixTheme.colorScheme.onSurface,
    titleAlpha: () -> Float = { titleColor.alpha },
    backgroundAlpha: () -> Float = { 1f },
    defaultWindowInsetsPadding: Boolean = true,
    scrollBehavior: ScrollBehavior? = null,
    isContentScrolled: Boolean? = null,
    // With the wide-screen rail collapsed the capsule sits across the top bar centre: hand this boundary to GlassTopAppBar
    // so the centre title and text are not covered by the capsule (same name, same meaning as the official reference implementation)
    centerObstructionStart: Dp = LocalTopAppBarCenterObstructionStart.current,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    bottomContent: @Composable () -> Unit = {},
) {
    val backdrop = LocalTopAppBarBackdrop.current
    val barTitleAlpha = LocalTopAppBarTitleAlpha.current
    val startInset = LocalTopBarStartInset.current
    val extraTopInset = LocalTopBarExtraTopInset.current
    val surfaceColor = MiuixTheme.colorScheme.surface
    val bandBrush = remember(surfaceColor) { GlassTopAppBarDefaults.bandBrush(surfaceColor) }
    // The top bar surface itself draws no edge; this stroke only feeds the round buttons inside the bar (back / actions).
    // It goes through the single app-wide render path (KOiLGlassEdgeTier.resolve, bevel unified at 2.3dp),
    // no longer the official button tier GlassEdgeStrokes.Small (bevel 1.2dp).
    val isDarkBar = com.llpop.koil.ui.theme.LocalKOiLDarkTheme.current
    val barButtonStroke = remember(isDarkBar) {
        KOiLGlassEdgeTier.Small.resolve(isDarkBar)
    }
    // The basis follows the official utils/PageUtils.kt AdaptiveTopAppBar:
    // contentOffset < -1f or elastic displacement overscrollOffset < -1f (the threshold is 1px rather than 0,
    // and the overscroll produced by a pull gesture counts, otherwise the band does not follow on the very frame that leaves the top)
    val resolvedContentScrolled by remember(scrollBehavior, isContentScrolled) {
        computedStateOf {
            isContentScrolled ?: (scrollBehavior?.state?.let {
                it.contentOffset < -1f || it.overscrollOffset < -1f
            } ?: false)
        }
    }
    // The official wording (PageUtils.kt AdaptiveTopAppBar):
    //   val contentInsetModifier = Modifier.appPageTopBarInsets()
    // The top bar consumes the content's horizontal insets and the top safe area itself; Scaffold no longer pads on its behalf.
    val contentInsetModifier = Modifier.appPageTopBarInsets()
    GlassTopAppBar(
        title = title,
        isContentScrolled = resolvedContentScrolled,
        centerObstructionStart = centerObstructionStart,
        modifier = modifier,
        contentModifier = contentModifier
            .topBarStartInset(startInset)
            .topBarExtraTopInset(extraTopInset)
            .then(contentInsetModifier),
        expandable = expandable,
        subtitle = subtitle,
        progressiveBlur = LocalBlurEnabled.current,
        backdrop = backdrop,
        scrollBehavior = scrollBehavior,
        bandBrush = bandBrush,
        bandOverhang = GlassTopAppBarDefaults.BandOverhang,
        defaultWindowInsetsPadding = false,
        titleAlpha = { titleAlpha() * barTitleAlpha() },
        backgroundAlpha = backgroundAlpha,
        navigationIcon = navigationIcon,
        actions = { Row(horizontalArrangement = Arrangement.spacedBy(KOiLSpace.RowGap)) { actions() } },
        bottomContent = bottomContent,
        // The stroke only feeds the round buttons in the bar; the surface itself draws no edge, and neither the blur band nor the layering is affected.
        stroke = barButtonStroke,
    )
}

/**
 * The icon action button on the right of the top bar: **the same spec** as [BackNavigationIcon] — the same [GlassIconButton]
 * (inheriting the bar's material / size / shape / stroke / shadow in the top-bar context, and the whole glass pane runs the same press animation on touch),
 * the same 28dp line icon, the same onSurface tint. The only difference between the two sides is the icon itself.
 */
@Composable
fun TopBarIconAction(
    onClick: () -> Unit,
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    GlassIconButton(
        onClick = onClick,
        modifier = modifier,
    ) {
        Icon(
            imageVector = imageVector,
            contentDescription = contentDescription,
            tint = MiuixTheme.colorScheme.onSurface,
            modifier = Modifier.size(28.dp),
        )
    }
}

@Composable
fun BackNavigationIcon(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val layoutDirection = LocalLayoutDirection.current
    val mirrorModifier = Modifier.graphicsLayer {
        scaleX = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
    }
    GlassIconButton(
        onClick = onClick,
        modifier = modifier,
    ) {
        Icon(
            imageVector = remember { MiuixIcons.Symbol.ChevronBackward.toImageVector() },
            contentDescription = stringResource(R.string.koil_back),
            tint = MiuixTheme.colorScheme.onSurface,
            modifier = mirrorModifier.size(28.dp),
        )
    }
}


