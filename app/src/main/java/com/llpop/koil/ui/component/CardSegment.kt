package com.llpop.koil.ui.component

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.interfaces.HoldDownInteraction
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.squircle.rememberSquircleShape
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.SinkFeedback
import top.yukonga.miuix.kmp.utils.TiltFeedback
import top.yukonga.miuix.kmp.utils.pressable
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.runtime.getValue

/** The app-wide card corner radius. Aligned with the official `GlassCardDefaults.CornerRadius` (20.dp): the two cards on the about page became
 * 20dp once switched to GlassCard, so a segmented card left at 16dp would not line up with them. */
val CardCornerRadius: Dp = 20.dp

/**
 * One segment as its own lazy item, stitched into a visually continuous card with the neighbouring segments through per-corner squircle backgrounds: the first segment rounds the top
 * corners, the last rounds the bottom corners, middle segments have none, and segments meet flush, so LazyColumn only composes / draws visible segments.
 * Card semantics: surfaceContainer background / onSurfaceContainer content colour / [CardCornerRadius] corners. Segments with a
 * corner use [squircleSurface] (fill + clip, clipping the ripple into the rounded corner); middle segments without corners use a plain [background],
 * saving one offscreen layer.
 *
 * @param topCornerRadius top corner radius, derived from [isFirst] by default; overridable.
 * @param bottomCornerRadius bottom corner radius, derived from [isLast] by default; pass an animated value for a smooth corner transition on expand/collapse.
 * @param insidePadding padding inside the segment (same meaning as Card's `insideMargin`).
 *
 * Adoption requirements: (1) passing [onClick] / [onLongPress] requires [pressFeedbackType] = `Sink` as well (or turning on
 * [showIndication]), otherwise a tap has neither ripple nor sink; (2) do not attach your own `clickable` /
 * `combinedClickable` to the content layer — the inner layer consumes first, a tap on the content area never reaches this component, and `SinkFeedback` gets no press;
 * for a whole-card tap, move the inner gesture up into this component's `onClick` / `onLongPress`.
 */
@Composable
fun CardSegment(
    isFirst: Boolean,
    isLast: Boolean,
    modifier: Modifier = Modifier,
    color: Color = MiuixTheme.colorScheme.surfaceContainer,
    contentColor: Color = MiuixTheme.colorScheme.onSurfaceContainer,
    cornerRadius: Dp = CardCornerRadius,
    topCornerRadius: Dp = if (isFirst) cornerRadius else 0.dp,
    bottomCornerRadius: Dp = if (isLast) cornerRadius else 0.dp,
    outerHorizontalPadding: Dp = 12.dp,
    outerTopPadding: Dp = 0.dp,
    outerBottomPadding: Dp = 0.dp,
    insidePadding: PaddingValues = PaddingValues(0.dp),
    /**
     * Whether to render as an official-style frosted glass segment: samples the page wallpaper layer (a sibling of the content layer, so it never samples itself).
     * Radius / tint / noise / edge-stroke tier / tilt driver / brightness all come from [LocalKOiLGlassSpec].
     */
    glass: Boolean = false,
    /**
     * The neutral overlay colour on the glass surface (drawn above the glass layer and below the content only when glass is actually active).
     *
     * A glass segment does not use [color] (a self-drawn solid would cover the sampled result), so in light mode, to give a glass card layering
     * on top of a white card, only this low-alpha overlay helps — the same mechanism as
     * [com.llpop.koil.ui.component.KOiLGlassCapsule]'s `tint`. When glass does not apply the whole segment falls back to a solid surface, and [color] takes over.
     */
    glassTint: Color? = null,
    /**
     * Press feedback: `Sink` sinks the whole segment, `Tilt` tilts it, both going through the same
     * `Modifier.pressable` + the official `SinkFeedback` / `TiltFeedback`, not a self-drawn scale.
     */
    pressFeedbackType: PressFeedbackType = PressFeedbackType.None,
    /** Whether to show the system indication. The official `Card` has it off by default (press is expressed by Sink/Tilt only). */
    showIndication: Boolean = false,
    /** External pressed state (e.g. the whole card sinks when the parent capsule is held), mirrored into interactionSource. */
    holdDownState: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Glass segments use the official GlassShape (CornerBasedShape + smoothing = continuous corners): the project's solid cards use
    // squircleSurface's superellipse, and glass segments are unified onto the same outline; edgeStroke also requires CornerBasedShape,
    // and GlassShape's smoothing is picked up by the stroke shader (a plain RoundedCornerShape has smoothing 0 only).
    val glassShape = rememberSquircleShape(
        remember(topCornerRadius, bottomCornerRadius) {
            GlassShape(topCornerRadius, topCornerRadius, bottomCornerRadius, bottomCornerRadius)
        },
    )
    // One shared primitive: background and edge both come from a single KOiLGlassPanel call (null = glass does not apply, fall back to a solid segment).
    // The card draws an edge only when it is first-and-last segment (one outline for the whole card): drawing per segment would pull a bright line across the middle.
    // Whether it applies is still decided by blur master switch + spec enabled + device supporting RuntimeShader, the same test as the capsule;
    // a plain surface background does not count as "not glass" — sampling it still gives gauze plus an edge.
    //
    // The tint layer is no longer special-cased here: background and colour layer are issued by rememberEffectiveGlassSpec()
    // (official puredThin's three layers + 20f, the same source as the navigation bar material's background), and cards, capsules, segmented tabs and page tiers read one set of parameters,
    // each picking its tier for light/dark; the stroke is not in the spec and still goes through the app-wide stroke inside koilGlassPanelSurface.
    // No need to fetch the spec here — koilGlassPanelSurface fetches its own, and a second copy would be an unused variable.
    val glassSurface = if (glass) {
        Modifier.koilGlassPanelSurface(
            shape = glassShape,
            backdrop = LocalWallpaperBackdrop.current,
            drawEdge = isFirst && isLast,
        )
    } else {
        null
    }
    // Seam guard between segments: non-last segments have a zero bottom radius, and a 0.5x downscale at the boundary produces an antialiased dark seam.
    // Per the official guidance, a solid segment draws 2px further down in the same colour (glass segments are sampled and do not need this).
    // Applied on the outermost layer: the solid/superellipse layer clips internally, so an inner placement would be cut off.
    val seamExtension: Modifier =
        if (!isLast && bottomCornerRadius == 0.dp && color.alpha >= 1f) {
            Modifier.drawBehind {
                drawRect(
                    color = color,
                    topLeft = Offset(0f, size.height),
                    size = Size(size.width, 2.dp.toPx()),
                )
            }
        } else {
            Modifier
        }
    // Was glass with blur switched off: the whole thing takes the unified fallback (solid background + stroke + shadow),
    // no longer assembling "solid background + separate edge" — that path lacks the shadow and does not share the navigation/capsule form.
    // In a segmented card only the first-and-last segment owns the full outline, and edge and shadow are drawn only there.
    val glassFallback = if (glass && glassSurface == null) {
        Modifier.koilGlassFallbackSurface(
            shape = glassShape,
            drawEdge = isFirst && isLast,
            color = color,
        )
    } else {
        null
    }
    // Neutral overlay on the glass surface: clip to the same outline and lay a low-alpha solid on top, with blur and stroke still below/above,
    // so it still reads as glass, just half a step deeper.
    val glassTintLayer = if (glassSurface != null && glassTint != null) {
        Modifier.clip(glassShape).background(glassTint)
    } else {
        null
    }
    val background = when {
        // Frosted glass segment: no self-drawn surface any more (that solid would cover the sampled result), delegated to the primitive
        glassSurface != null -> if (glassTintLayer != null) glassSurface.then(glassTintLayer) else glassSurface
        glassFallback != null -> glassFallback
        topCornerRadius == 0.dp && bottomCornerRadius == 0.dp ->
            seamExtension.then(Modifier.background(color))
        else -> seamExtension.then(Modifier.squircleSurface(color, topCornerRadius, topCornerRadius, bottomCornerRadius, bottomCornerRadius))
    }
    // The interaction chain follows the official Card.kt: pressable on the outer card body handles the Sink/Tilt transform and pressed state,
    // combinedClickable on the content layer handles taps; both share one interactionSource.
    val isClickable = onClick != null || onLongPress != null
    // Consistent with the official Card.kt:99: create unconditionally and null-check at the use site — a conditional remember would
    // rebuild the instance when needsInteractionSource flips and cut off the ongoing press state / ripple.
    val interactionSource = remember { MutableInteractionSource() }
    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnLongPress by rememberUpdatedState(onLongPress)

    if (holdDownState) {
        LaunchedEffect(interactionSource) {
            val hold = HoldDownInteraction.HoldDown()
            interactionSource.emit(hold)
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable) { interactionSource.emit(HoldDownInteraction.Release(hold)) }
            }
        }
    }
    val pressFeedback = remember(pressFeedbackType) {
        when (pressFeedbackType) {
            PressFeedbackType.None -> null
            PressFeedbackType.Sink -> SinkFeedback()
            PressFeedbackType.Tilt -> TiltFeedback()
        }
    }
    val indicationToUse = if (showIndication) LocalIndication.current else null
    val clickableModifier =
        remember(isClickable, onLongPress != null, interactionSource, indicationToUse) {
            if (isClickable) {
                Modifier.combinedClickable(
                    interactionSource = interactionSource,
                    indication = indicationToUse,
                    onClick = { currentOnClick?.invoke() },
                    onLongClick = if (onLongPress != null) {
                        { currentOnLongPress?.invoke() }
                    } else {
                        null
                    },
                )
            } else {
                Modifier
            }
        }
    // When glass is actually active, broadcast "on glass" to the children so dividers and other colours designed for solid cards swap automatically
    CompositionLocalProvider(
        LocalContentColor provides contentColor,
        LocalOnGlassSurface provides (glassSurface != null),
    ) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(
                    start = outerHorizontalPadding,
                    end = outerHorizontalPadding,
                    top = outerTopPadding,
                    bottom = outerBottomPadding,
                )
                .pressable(
                    interactionSource = if (pressFeedback != null) interactionSource else null,
                    indication = pressFeedback,
                    delay = null,
                )
                .then(background)
                .then(clickableModifier)
                .padding(insidePadding),
            content = content,
        )
    }
}

/** The single-segment definition of [groupedCardItems]: a stable [key] + the segment content. */
class CardItem(
    val key: String,
    val content: @Composable ColumnScope.() -> Unit,
)

/**
 * Splits a multi-row card into independent lazy items (still visually one continuous card), replacing the `item { Card { row1(); row2(); … } }`
 * anti-pattern of stuffing several components into one item, so LazyColumn composes only visible rows and recomposes row by row.
 *
 * No item animation, keeping the static `Card` feel; callers needing expand/collapse animation (e.g. the proxy group node row) apply `Modifier.animateItem(...)` inside the item themselves.
 *
 * @param keyPrefix combined with each segment's key into a globally unique key.
 * @param items the rows inside the card; an empty list produces no items.
 * @param insidePadding padding inside the segment (same meaning as Card's `insideMargin`, 0 by default).
 */
fun LazyListScope.groupedCardItems(
    keyPrefix: String,
    items: List<CardItem>,
    outerTopPadding: Dp = 0.dp,
    outerBottomPadding: Dp = 12.dp,
    outerHorizontalPadding: Dp = 12.dp,
    insidePadding: PaddingValues = PaddingValues(0.dp),
    /** Whether this grouped card goes glass as a whole (on by default); off falls back to per-segment solid cards. */
    glassEnabled: Boolean = true,
) {
    if (items.isEmpty()) return

    // Glass grouped card: the whole group collapses into one item so glass and stroke are drawn once — one pane of glass plus one ring of edge.
    if (glassEnabled) {
        item(key = "$keyPrefix:glass") {
            CardSegment(
                isFirst = true,
                isLast = true,
                outerHorizontalPadding = outerHorizontalPadding,
                outerTopPadding = outerTopPadding,
                outerBottomPadding = outerBottomPadding,
                insidePadding = insidePadding,
                glass = true,
            ) {
                items.forEach { cardItem -> cardItem.content.invoke(this) }
            }
        }
        return
    }

    val lastIndex = items.lastIndex
    items.forEachIndexed { index, cardItem ->
        item(key = "$keyPrefix:${cardItem.key}") {
            CardSegment(
                isFirst = index == 0,
                isLast = index == lastIndex,
                outerHorizontalPadding = outerHorizontalPadding,
                outerTopPadding = if (index == 0) outerTopPadding else 0.dp,
                outerBottomPadding = if (index == lastIndex) outerBottomPadding else 0.dp,
                insidePadding = insidePadding,
                content = cardItem.content,
            )
        }
    }
}
