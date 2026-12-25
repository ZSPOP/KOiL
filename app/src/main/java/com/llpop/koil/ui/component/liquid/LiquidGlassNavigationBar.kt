// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0

package com.llpop.koil.ui.component.liquid

// Adapted from Kyant0/AndroidLiquidGlass — https://github.com/Kyant0/AndroidLiquidGlass (Apache 2.0).

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Alignment.Companion.CenterHorizontally
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.launch
import com.llpop.koil.ui.component.animation.DampedDragAnimation
import com.llpop.koil.ui.component.animation.InteractiveHighlight
import top.yukonga.miuix.kmp.basic.BadgedBox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.NavigationItem
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.internal.InternalNavigationBarApi
import top.yukonga.miuix.kmp.internal.navigationBarBottomPadding
import top.yukonga.miuix.kmp.material.EdgeLightSource
import top.yukonga.miuix.kmp.material.EdgePeak
import top.yukonga.miuix.kmp.material.EdgeStroke
import top.yukonga.miuix.kmp.material.drawEdgeStroke
import top.yukonga.miuix.kmp.material.edgeStroke
import top.yukonga.miuix.kmp.material.sensor.rememberDeviceTilt
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import com.llpop.koil.ui.theme.KOiLType

private val LocalIosTabScale = staticCompositionLocalOf { { 1f } }

internal val iosIndicatorSpecular: EdgeStroke = EdgeStroke(
    width = 1.dp,
    bevel = 2.0.dp,
    color = Color.White.copy(alpha = 0.12f),
    primary = EdgeLightSource(
        x = 0.5f,
        y = -0.3f,
        z = -0.05f,
        color = Color.White,
        intensity = 1f,
    ),
    secondary = EdgeLightSource(
        x = 0.5f,
        y = 0.8f,
        z = -0.5f,
        color = Color.White,
        intensity = 0.4f,
    ),
    peak = EdgePeak.Axial,
)

// Kept in sync with HighlightStyle.kt's LIGHT_REF.
private const val LIGHT_REF_X = 0.5f
private const val LIGHT_REF_Y = 0.7f
private const val GRAVITY_DIR_THRESHOLD_SQ = 0.01f // |g_xy| > 0.1, roughly 6° of tilt

// Quantization step of the gravity direction angle (3°): a change smaller than one step is imperceptible and not worth a redraw.
private val GRAVITY_ANGLE_STEP_RAD = (3.0 * PI / 180.0).toFloat()

/**
 * Returns the gravity direction angle in the screen plane (radians, quantized to a 3° step) as a [State].
 *
 * Deliberately returns only a State instead of reading it during composition: the sensor writes the tilt snapshot at about 50Hz with no throttling,
 * and reading it while composing lets invalidation climb into the whole caller's scope and recompose every tick. Consumers should sink
 * the `State.value` read into drawBackdrop's highlight lambda (evaluated in the draw phase),
 * so sensor updates only invalidate drawing; computedStateOf deduplicates by structural equality and lowers draw invalidation
 * from the sensor rate to only when the direction truly crosses a quantization step. Its only difference from derivedStateOf is "no cached computation, recomputed on every read";
 * invalidation semantics are decided by the same policy.
 */
@Composable
private fun rememberQuantizedGravityAngle(): State<Float> {
    val tiltState = rememberDeviceTilt()
    return remember(tiltState) {
        computedStateOf {
            val tilt = tiltState.value
            val gx = tilt.gravityX
            val gy = tilt.gravityY
            val gMagSq = gx * gx + gy * gy
            if (gMagSq > GRAVITY_DIR_THRESHOLD_SQ) {
                (atan2(gy, gx) / GRAVITY_ANGLE_STEP_RAD).roundToInt() * GRAVITY_ANGLE_STEP_RAD
            } else {
                // With a nearly horizontal hold the in-plane gravity direction is unstable, so it is pinned to (0, -1)
                (-PI / 2).toFloat()
            }
        }
    }
}

/**
 * Computes the key and secondary light positions of the axial two-lobe highlight from the quantized gravity angle, adding an extra [extraDegrees] rotation.
 *
 * Returns a [State] instead of reading during composition: the gravity angle changes each time it crosses a quantization step, and reading it directly would recompose
 * the whole navigation bar every tick; leaving `value` to the draw phase narrows invalidation to one draw.
 */
@Composable
internal fun rememberGravityRotatedStroke(
    base: EdgeStroke,
    extraDegrees: Float,
): State<EdgeStroke> {
    val gravityAngle = rememberQuantizedGravityAngle()
    return remember(gravityAngle, base, extraDegrees) {
        computedStateOf {
            val rad = gravityAngle.value + (extraDegrees * PI / 180.0).toFloat()
            val opposite = rad + PI.toFloat()
            base.copy(
                primary = base.primary.copy(
                    x = LIGHT_REF_X + cos(rad),
                    y = LIGHT_REF_Y + sin(rad),
                ),
                secondary = base.secondary.copy(
                    x = LIGHT_REF_X + cos(opposite),
                    y = LIGHT_REF_Y + sin(opposite),
                ),
            )
        }
    }
}

@OptIn(InternalNavigationBarApi::class)
@Composable
internal fun IosLiquidGlassNavigationBar(
    items: List<NavigationItem>,
    selectedIndex: Int,
    onItemClick: (Int) -> Unit,
    backdrop: Backdrop?,
    isBlurActive: Boolean,
    isDark: Boolean,
    showLabels: Boolean,
    modifier: Modifier = Modifier,
    badge: (Int) -> (@Composable () -> Unit)? = { null },
) {
    val pillShape = remember { CircleShape }
    val accentColor = MiuixTheme.colorScheme.primary
    val tabContentColor = MiuixTheme.colorScheme.onSurface
    val surfaceContainer = MiuixTheme.colorScheme.surfaceContainer
    val containerColor = if (isBlurActive) surfaceContainer.copy(alpha = 0.4f) else surfaceContainer

    val tabsBackdrop = rememberLayerBackdrop()
    val density = LocalDensity.current
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val animationScope = rememberCoroutineScope()
    val tabsCount = items.size

    var tabWidthPx by remember { mutableFloatStateOf(0f) }
    var totalWidthPx by remember { mutableFloatStateOf(0f) }

    val offsetAnimation = remember { Animatable(0f) }
    val rubberBandPx = with(density) { 4.dp.toPx() }
    val panelOffset by remember(rubberBandPx) {
        computedStateOf {
            if (totalWidthPx == 0f) {
                0f
            } else {
                val fraction = (offsetAnimation.value / totalWidthPx).coerceIn(-1f, 1f)
                rubberBandPx * fraction.sign * EaseOut.transform(abs(fraction))
            }
        }
    }

    var currentIndex by remember { mutableIntStateOf(selectedIndex) }
    val onItemClickUpdated by rememberUpdatedState(onItemClick)

    fun indexAt(positionX: Float): Int {
        if (tabWidthPx == 0f) return currentIndex
        val horizontalPaddingPx = with(density) { 4.dp.toPx() }
        val logicalX = if (isLtr) positionX else totalWidthPx - positionX
        return ((logicalX - horizontalPaddingPx) / tabWidthPx)
            .toInt()
            .coerceIn(0, tabsCount - 1)
    }

    val dampedDrag = remember(animationScope, tabsCount, density, isLtr) {
        DampedDragAnimation(
            animationScope = animationScope,
            initialValue = selectedIndex.toFloat(),
            valueRange = 0f..(tabsCount - 1).toFloat(),
            visibilityThreshold = 0.001f,
            initialScale = 1f,
            pressedScale = 78f / 56f,
            canDrag = { offset ->
                offset.x in 0f..totalWidthPx
            },
            onDragStarted = { position -> updateValue(indexAt(position.x).toFloat()) },
            onDragStopped = {
                val targetIndex = targetValue.roundToInt().coerceIn(0, tabsCount - 1)
                if (currentIndex != targetIndex) {
                    currentIndex = targetIndex
                    onItemClickUpdated(targetIndex)
                }
                updateValue(targetIndex.toFloat())
                animationScope.launch {
                    offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
                }
            },
            onDragCancelled = {
                updateValue(currentIndex.toFloat())
                animationScope.launch {
                    offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
                }
            },
            onDrag = { _, dragAmount ->
                if (tabWidthPx > 0f && dragAmount.x != 0f) {
                    updateValue(
                        (targetValue + dragAmount.x / tabWidthPx * if (isLtr) 1f else -1f)
                            .coerceIn(0f, (tabsCount - 1).toFloat()),
                    )
                    animationScope.launch {
                        offsetAnimation.snapTo(offsetAnimation.value + dragAmount.x)
                    }
                }
            },
        )
    }

    LaunchedEffect(selectedIndex) {
        if (currentIndex != selectedIndex) {
            currentIndex = selectedIndex
            dampedDrag.animateToValue(selectedIndex.toFloat())
        }
    }

    fun activateTab(index: Int) {
        if (index !in 0 until tabsCount) return
        if (currentIndex != index) {
            currentIndex = index
            onItemClickUpdated(index)
        }
        dampedDrag.animateToValue(index.toFloat())
    }

    // dampedDrag must be a remember key: a density change (say a DPI scaling adjustment) rebuilds dampedDrag,
    // and if this instance survives, the position lambda still captures the old dampedDrag (its value frozen) and the old panelOffset
    // delegates, so the press highlight stops following; keying on dampedDrag's identity rebuilds and refreshes both captures.
    val interactiveHighlight = remember(animationScope, tabWidthPx, dampedDrag) {
        InteractiveHighlight(
            animationScope = animationScope,
            position = { layerSize, _ ->
                Offset(
                    x = if (isLtr) {
                        (dampedDrag.value + 0.5f) * tabWidthPx + panelOffset
                    } else {
                        layerSize.width - (dampedDrag.value + 0.5f) * tabWidthPx + panelOffset
                    },
                    y = layerSize.height / 2f,
                )
            },
        )
    }

    // Holds only a State and never reads it during composition; it is consumed in the highlight lambda below (draw phase),
    // so sensor updates only invalidate drawing rather than recomposing the whole navigation bar scope.
    val baseStroke = rememberGravityRotatedStroke(iosIndicatorSpecular, extraDegrees = -45f)
    val pillStroke = rememberGravityRotatedStroke(iosIndicatorSpecular, extraDegrees = 90f)

    val combinedBackdrop = backdrop?.let { rememberCombinedBackdrop(it, tabsBackdrop) }

    val containerHeight = if (showLabels) 62.dp else 56.dp
    val indicatorHeight = if (showLabels) 54.dp else 48.dp
    val preferredHorizontalPadding = if (showLabels) 44.dp else 60.dp

    val tabsContent: @Composable RowScope.() -> Unit = {
        val tabScale = LocalIosTabScale.current
        items.forEachIndexed { index, item ->
            Column(
                modifier = Modifier
                    .semantics(mergeDescendants = true) {
                        selected = index == currentIndex
                        role = Role.Tab
                        onClick {
                            activateTab(index)
                            true
                        }
                    }
                    .onKeyEvent { event ->
                        val activationKey = event.key == Key.Enter ||
                                event.key == Key.NumPadEnter || event.key == Key.Spacebar
                        if (activationKey) {
                            if (event.type == KeyEventType.KeyUp) activateTab(index)
                            true
                        } else {
                            false
                        }
                    }
                    .focusable()
                    .weight(1f)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .fillMaxHeight()
                    .graphicsLayer {
                        val s = tabScale()
                        scaleX = s
                        scaleY = s
                    },
                verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
                horizontalAlignment = CenterHorizontally,
            ) {
                BadgedBox(badge = { badge(index)?.invoke() }) {
                    Icon(
                        modifier = Modifier.size(if (showLabels) 22.dp else 24.dp),
                        imageVector = item.icon,
                        // With a label shown the icon is pure decoration (the neighbouring label already describes the item), so null keeps TalkBack from reading it twice.
                        contentDescription = if (showLabels) null else item.label,
                    )
                }
                if (showLabels) {
                    Text(
                        text = item.label,
                        fontSize = KOiLType.CaptionLarge,
                        fontWeight = FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        BoxWithConstraints(
            modifier = Modifier
                // Horizontal safe area: in landscape the bottom navigation bar moves to a side, and punch-hole / rounded-corner screens have a
                // displayCutout on both sides too; yielding only to the bottom navigationBars would let the capsule hug the screen's side edge.
                // After the union only the horizontal part is taken; the vertical padding is supplied uniformly by navigationBarBottomPadding() below
                .padding(
                    WindowInsets.displayCutout
                        .union(WindowInsets.navigationBars)
                        .only(WindowInsetsSides.Horizontal)
                        .asPaddingValues(),
                )
                .fillMaxWidth()
                .then(navigationBarBottomPadding()),
        ) {
            val horizontalPadding = preferredHorizontalPadding.coerceAtMost(
                ((maxWidth - 48.dp * tabsCount - 8.dp) / 2).coerceAtLeast(0.dp),
            )
            Row(Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .width(horizontalPadding)
                        .height(containerHeight)
                        .pointerInput(Unit) {
                            detectTapGestures { }
                        },
                )
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                CompositionLocalProvider(LocalContentColor provides tabContentColor) {
                    Row(
                        modifier = Modifier
                            .selectableGroup()
                            .onSizeChanged { coords ->
                                totalWidthPx = coords.width.toFloat()
                                val contentWidthPx = totalWidthPx - with(density) { 8.dp.toPx() }
                                tabWidthPx = (contentWidthPx / tabsCount).coerceAtLeast(0f)
                            }
                            .graphicsLayer { translationX = panelOffset }
                            // The shadow is shared by both states: with glass off only the solid base and its own mirror edge remain,
                            // and changing the shadow along with it would make the outline's weight drift between on and off.
                            .dropShadow(
                                shape = pillShape,
                                shadow = Shadow(
                                    radius = 10.dp,
                                    color = Color.Black,
                                    alpha = if (isDark) 0.2f else 0.1f,
                                ),
                            )
                            .then(
                                if (isBlurActive && backdrop != null) {
                                    Modifier.drawBackdrop(
                                        backdrop = backdrop,
                                        shape = { pillShape },
                                        effects = {
                                            padding = maxOf(padding, 40.dp.toPx())
                                            vibrancy()
                                            blur(
                                                4.dp.toPx(),
                                                4.dp.toPx(),
                                            )
                                            lens(
                                                refractionHeight = 24.dp.toPx(),
                                                refractionAmount = 24.dp.toPx(),
                                            )
                                        },
                                        onDrawFront = {
                                            drawEdgeStroke(
                                                shape = pillShape,
                                                stroke = baseStroke.value,
                                                alpha = 0.75f,
                                            )
                                        },
                                        layerBlock = {
                                            val width = size.width.coerceAtLeast(1f)
                                            val s = lerp(1f, 1f + 16.dp.toPx() / width, dampedDrag.pressProgress)
                                            scaleX = s
                                            scaleY = s
                                        },
                                        onDrawSurface = { drawRect(containerColor) },
                                    )
                                } else {
                                    // Glass off: only blur itself is dropped and every other item matches glass-on exactly —
                                    // the same pillShape, the same baseStroke (the same 0.75 alpha),
                                    // the same layer of 10dp dropShadow, with the base swapped for an opaque surfaceContainer.
                                    Modifier
                                        .background(containerColor, pillShape)
                                        .edgeStroke(pillShape, { baseStroke.value }, alpha = { 0.75f })
                                },
                            )
                            .then(
                                if (isBlurActive) {
                                    interactiveHighlight.modifier.then(interactiveHighlight.gestureModifier)
                                } else Modifier
                            )
                            .then(dampedDrag.modifier)
                            .height(containerHeight)
                            .padding(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        content = tabsContent,
                    )
                }

                if (isBlurActive && backdrop != null) {
                    CompositionLocalProvider(
                        LocalIosTabScale provides { lerp(1f, 1.2f, dampedDrag.pressProgress) },
                        LocalContentColor provides accentColor,
                    ) {
                        Row(
                            modifier = Modifier
                                .clearAndSetSemantics {}
                                .alpha(0f)
                                .layerBackdrop(tabsBackdrop)
                                .graphicsLayer { translationX = panelOffset }
                                .drawBackdrop(
                                    backdrop = backdrop,
                                    shape = { pillShape },
                                    effects = {
                                        vibrancy()
                                        blur(4.dp.toPx(), 4.dp.toPx())
                                        lens(
                                            refractionHeight = 24.dp.toPx(),
                                            refractionAmount = 24.dp.toPx(),
                                        )
                                    },
                                    onDrawSurface = { drawRect(containerColor) },
                                )
                                .then(interactiveHighlight.modifier)
                                .height(indicatorHeight)
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            content = tabsContent,
                        )
                    }
                }

                if (tabWidthPx > 0f) {
                    val tabWidthDp = with(density) { tabWidthPx.toDp() }
                    if (isBlurActive && combinedBackdrop != null) {
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .graphicsLayer {
                                    val singleTabWidth = tabWidthPx
                                    val progressOffset = dampedDrag.value * singleTabWidth
                                    translationX = if (isLtr) progressOffset + panelOffset else -progressOffset + panelOffset
                                }
                                .drawBackdrop(
                                    backdrop = combinedBackdrop,
                                    shape = { pillShape },
                                    effects = {
                                        val progress = dampedDrag.pressProgress
                                        lens(
                                            refractionHeight = 10.dp.toPx() * progress,
                                            refractionAmount = 14.dp.toPx() * progress,
                                            depthEffect = true,
                                            chromaticAberration = 0.5f,
                                        )
                                    },
                                    onDrawFront = {
                                        drawEdgeStroke(
                                            shape = pillShape,
                                            stroke = pillStroke.value,
                                            alpha = dampedDrag.pressProgress,
                                        )
                                    },
                                    layerBlock = {
                                        scaleX = dampedDrag.scaleX
                                        scaleY = dampedDrag.scaleY
                                        val v = dampedDrag.velocity / 10f
                                        scaleX /= 1f - (v * 0.75f).coerceIn(-0.2f, 0.2f)
                                        scaleY *= 1f - (v * 0.25f).coerceIn(-0.2f, 0.2f)
                                    },
                                    onDrawSurface = {
                                        val progress = dampedDrag.pressProgress
                                        drawRect(
                                            color = if (!isDark) Color.Black.copy(alpha = 0.1f) else Color.White.copy(alpha = 0.1f),
                                            alpha = 1f - progress,
                                        )
                                        drawRect(Color.Black.copy(alpha = 0.03f * progress))
                                    },
                                )
                                .innerShadow(shape = pillShape) {
                                    InnerShadow(
                                        radius = 8.dp * dampedDrag.pressProgress,
                                        color = Color.Black.copy(alpha = 0.15f),
                                        alpha = dampedDrag.pressProgress,
                                    )
                                }
                                .height(indicatorHeight)
                                .width(tabWidthDp),
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .graphicsLayer {
                                    val progressOffset = dampedDrag.value * tabWidthPx
                                    translationX = if (isLtr) progressOffset + panelOffset else -progressOffset + panelOffset
                                }
                                .clip(pillShape)
                                .background(accentColor.copy(alpha = 0.15f), pillShape)
                                .height(indicatorHeight)
                                .width(tabWidthDp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            CompositionLocalProvider(LocalContentColor provides accentColor) {
                                Row(
                                    modifier = Modifier
                                        .clearAndSetSemantics {}
                                        .wrapContentWidth(align = Alignment.Start, unbounded = true)
                                        .requiredWidth(with(density) { (totalWidthPx - 8.dp.toPx()).toDp() })
                                        .height(indicatorHeight)
                                        .graphicsLayer {
                                            val progressOffset = dampedDrag.value * tabWidthPx
                                            translationX = if (isLtr) -progressOffset else progressOffset
                                        },
                                    verticalAlignment = Alignment.CenterVertically,
                                    content = tabsContent,
                                )
                            }
                        }
                    }
                }
                }
                Box(
                    modifier = Modifier
                        .width(horizontalPadding)
                        .height(containerHeight)
                        .pointerInput(Unit) {
                            detectTapGestures { }
                        },
                )
            }
        }
    }
}
