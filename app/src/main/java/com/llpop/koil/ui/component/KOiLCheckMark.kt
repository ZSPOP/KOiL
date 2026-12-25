package com.llpop.koil.ui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The circular check-state marker: checked = filled circle + white tick, unchecked = hollow stroked circle.
 *
 * It exists to give an entirely tappable container a **display-only** state indicator and never takes taps itself — the outer container drives taps
 * (e.g. the \"auto update\" button on a library card: tapping the whole button toggles, the marker only reflects the state).
 *
 * Unlike switch-style controls (a slider Switch / mini switch): this draws no slider and occupies no slot, only on / off,
 * so narrow buttons never run into the control-size vs text-size ratio problem.
 */
@Composable
fun KOiLCheckMark(
    checked: Boolean,
    activeColor: Color,
    inactiveColor: Color,
    modifier: Modifier = Modifier,
    iconSize: Dp = 20.dp,
) {
    Canvas(modifier = modifier.size(iconSize)) {
        val side = size.minDimension
        val radius = side / 2f
        if (checked) {
            drawCircle(color = activeColor, radius = radius)
            // The tick: top-left → bottom-middle → top-right, with the stroke width proportional to the icon side so it reads the same at any size
            val strokeWidth = side * 0.11f
            val start = Offset(side * 0.28f, side * 0.52f)
            val bottom = Offset(side * 0.44f, side * 0.69f)
            val end = Offset(side * 0.73f, side * 0.34f)
            drawLine(Color.White, start, bottom, strokeWidth = strokeWidth, cap = StrokeCap.Round)
            drawLine(Color.White, bottom, end, strokeWidth = strokeWidth, cap = StrokeCap.Round)
        } else {
            drawCircle(
                color = inactiveColor,
                radius = radius - side * 0.06f,
                style = Stroke(width = side * 0.075f),
            )
        }
    }
}
