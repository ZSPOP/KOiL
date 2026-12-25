package com.llpop.koil.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SnackbarData
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.material.drawEdgeStroke
import top.yukonga.miuix.kmp.material.edgeStroke
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.component.liquid.iosIndicatorSpecular
import com.llpop.koil.ui.component.liquid.lens
import com.llpop.koil.ui.component.liquid.rememberGravityRotatedStroke
import com.llpop.koil.ui.component.liquid.vibrancy
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme

/**
 * The app's own hint bar: the layout of the official `Snackbar`, but hugging its text instead of spanning the screen,
 * and wearing the floating bottom capsule's material rather than the official inverted fill.
 *
 * Why not the official `Snackbar`:
 * - its `Text` carries `weight(1f)`, so the `Row` always eats the whole line and every hint becomes a screen-wide bar
 *   whatever the message length (measured: always screen width minus 24dp);
 * - its fill is `onSecondaryVariant`, i.e. the inverse of the scheme — a dark bar in light mode and a bright bar in dark mode.
 *
 * Two deliberate departures from the official component:
 * - **width**: `weight(1f, fill = false)` lets the text take only what it needs while still being able to shrink, and
 *   [SnackbarMaxWidth] caps the bar; a longer message wraps inside the cap and then ellipsises at the second line;
 * - **material and shape**: the floating capsule nav's own liquid-glass recipe — `CircleShape` (the same shape object, so the
 *   radius follows the bar's height), backdrop sampling [LocalSnackbarBackdrop] (wallpaper + page content combined, the same
 *   layer the capsule nav samples), `vibrancy` + `blur` + `lens` refraction, the gravity-rotated specular edge, and the 10dp
 *   shadow. With blur off, on a device without RuntimeShader, or while the enter animation runs, it lands on the solid tier:
 *   the same shape and the same specular edge at the same 0.75 alpha, with an opaque `surfaceContainer` fill.
 *
 * The solid tier is also the first [GlassArmDelayMillis] of every appearance: the upstream sampling bug that makes a glass
 * panel read black during a scale / fade (see `rememberCapsuleBackdrop`) would otherwise flash. The solid fill and the glass
 * tier start from the same basis (`surfaceContainer`), so the swap happens while the bar is still fading in and is not visible.
 *
 * The host keeps the queue, the swipe-to-dismiss and the enter / exit animation: `MainScreen` only supplies this content.
 */
@Composable
fun KOiLSnackbarView(
    data: SnackbarData,
    modifier: Modifier = Modifier,
) {
    val visuals = data.visuals
    val scope = rememberCoroutineScope()
    val scheme = MiuixTheme.colorScheme
    val isDark = LocalKOiLDarkTheme.current
    val shape = remember { CircleShape }
    val backdrop = LocalSnackbarBackdrop.current
    var glassArmed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(GlassArmDelayMillis)
        glassArmed = true
    }
    // The same axial specular as the floating capsule nav, rotated by the device's gravity so the highlight always comes from above.
    // Read only in the draw phase: no recomposition per sensor tick.
    val specular = rememberGravityRotatedStroke(iosIndicatorSpecular, extraDegrees = 0f)
    // With glass on the fill is surfaceContainer at 40% (the capsule nav's value) — the layer that keeps text readable over frost.
    // active already folds in the non-null backdrop, so testing it again at the draw site would only be a second copy of the same condition
    val active = glassArmed && backdrop != null
    val containerColor = if (active) scheme.surfaceContainer.copy(alpha = 0.4f) else scheme.surfaceContainer
    // shadowColor: the same 10dp shadow in both states, so the edge weight does not drift when blur is off (the capsule nav does the same).
    val surface: Modifier = Modifier
        .dropShadow(
            shape = shape,
            shadow = Shadow(
                radius = 10.dp,
                color = Color.Black,
                alpha = if (isDark) 0.2f else 0.1f,
            ),
        )
        .then(
            if (active) {
                Modifier.drawBackdrop(
                    backdrop = backdrop,
                    shape = { shape },
                    effects = {
                        padding = maxOf(padding, 40.dp.toPx())
                        vibrancy()
                        blur(4.dp.toPx(), 4.dp.toPx())
                        lens(
                            refractionHeight = 24.dp.toPx(),
                            refractionAmount = 24.dp.toPx(),
                        )
                    },
                    onDrawFront = {
                        drawEdgeStroke(
                            shape = shape,
                            stroke = specular.value,
                            alpha = 0.75f,
                        )
                    },
                    onDrawSurface = { drawRect(containerColor) },
                )
            } else {
                // Glass off: only the blur and the lens are dropped; the same shape, the same specular stroke at the same
                // 0.75 alpha and the same 10dp shadow stay, with the fill swapped for an opaque surfaceContainer.
                Modifier
                    .background(containerColor, shape)
                    .edgeStroke(shape, { specular.value }, alpha = { 0.75f })
            },
        )
    CompositionLocalProvider(LocalContentColor provides scheme.onSurface) {
        Box(
            modifier = modifier
                .semantics(mergeDescendants = false) {
                    isTraversalGroup = true
                    liveRegion = LiveRegionMode.Polite
                }
                .padding(SnackbarOuterPadding)
                .widthIn(max = SnackbarMaxWidth)
                .then(surface),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(SnackbarInsideMargin),
            ) {
                Text(
                    text = visuals.message,
                    color = scheme.onSurface,
                    style = MiuixTheme.textStyles.body2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    // `fill = false` is the whole point: the text claims only its own width, so short hints stay short.
                    modifier = Modifier.weight(1f, fill = false),
                )
                // KOiL never passes an action label (rememberSnackbar has no such parameter), so only the dismiss icon is
                // rendered; a future action button belongs here, before the icon, and must be added together with its caller.
                if (visuals.withDismissAction) {
                    Icon(
                        painter = rememberSymbolPainter(MiuixIcons.Symbol.Close1, defaultSize = 24.dp),
                        contentDescription = "Dismiss",
                        tint = scheme.onSurfaceContainerVariant,
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .size(20.dp)
                            .clickable(
                                indication = null,
                                interactionSource = null,
                            ) {
                                scope.launch { data.dismiss() }
                            },
                    )
                }
            }
        }
    }
}

/** Cap for the hint bar: a long export message stops growing here and wraps instead of becoming a screen-wide bar. */
private val SnackbarMaxWidth = 320.dp

/** The official inside margin, widened horizontally: with a pill the text otherwise starts inside the rounded cap and reads as cramped. */
private val SnackbarInsideMargin = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 12.dp)

/** The official outer padding: the bar keeps 12dp to the sides and 8dp of breathing room above whatever sits below it. */
private val SnackbarOuterPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp)

/** Long enough to cover the host's slide-in / expand, short enough that the swap is over before the bar is fully opaque. */
private const val GlassArmDelayMillis = 200L
