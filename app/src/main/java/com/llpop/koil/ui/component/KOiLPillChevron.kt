package com.llpop.koil.ui.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/**
 * The single-chevron dropdown marker inside a capsule.
 *
 * The official symbols have no ready single chevron matching the bold line's width: shrinking something like PageDown to 11dp
 * scales the stroke down to 0.8dp, a step thinner than the DropdownArrowEndAction in settings rows. So the chevron is drawn here with the stroke fixed at 1.4dp (measured to match the official one),
 * and the whole thing rotates 180° when expanded as state feedback alongside the capsule base fading out.
 */
@Composable
fun KOiLPillChevron(
    expanded: Boolean,
    tint: Color,
) {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(200),
        label = "pillChevronRotation",
    )
    Canvas(
        modifier = Modifier
            .width(11.dp)
            .height(6.dp)
            .graphicsLayer { rotationZ = rotation },
    ) {
        val stroke = 1.4.dp.toPx()
        val w = size.width
        val h = size.height
        drawLine(
            color = tint,
            start = Offset(0f, 0f),
            end = Offset(w / 2f, h),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w / 2f, h),
            end = Offset(w, 0f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

/**
 * The plus inside a capsule (10×10dp, 1.4dp round-cap stroke), used by back entry.
 *
 * The official Add is not used: it is a 2px solid thick line on a 24 grid with square caps, which at 16dp works out to 1.33dp
 * and reads squarer and heavier next to the round-capped chevron in capsules. Drawing it here keeps the three capsules (chevron / plus / ellipsis)
 * on one stroke width and cap.
 */
@Composable
fun KOiLPillPlus(tint: Color) {
    Canvas(
        modifier = Modifier
            .width(10.dp)
            .height(10.dp),
    ) {
        val stroke = 1.4.dp.toPx()
        val w = size.width
        val h = size.height
        drawLine(
            color = tint,
            start = Offset(0f, h / 2f),
            end = Offset(w, h / 2f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w / 2f, 0f),
            end = Offset(w / 2f, h),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}
