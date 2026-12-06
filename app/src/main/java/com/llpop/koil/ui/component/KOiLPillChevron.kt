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
 * 胶囊内的单折线下拉标记。
 *
 * 官方 symbol 没有「单折线 + 双折线同线宽」的现成货：PageDown 之类缩到 11dp 会把线宽等比压到 0.8dp，
 * 比设置行里的 DropdownArrowEndAction 细一档。所以这里直接画折线，线宽固定 1.4dp（与官方双折线实测一致），
 * 展开时整体旋转 180°，配合胶囊底淡出做状态反馈。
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
 * 胶囊内的加号（10×10dp，1.4dp 圆头笔画），给「补录」用。
 *
 * 不用官方 Add：那是 24 网格里的 2px 实心粗线，16dp 下折算 1.33dp 但方头收尾，
 * 和胶囊里折角的圆头折线并排时读起来更「方、更重」。自绘保证三枚胶囊（⌄ / + / …）
 * 共用同一笔画宽度与端点。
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
