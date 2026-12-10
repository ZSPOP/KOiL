package com.llpop.koil.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp

/**
 * 装字的固定槽位随系统字体缩放。
 *
 * Compose 里 `sp` 会自动乘 fontScale，`dp` 不会 —— 48sp 的价格写进 60dp 的槽，
 * 系统字体调到 1.3 以上就会被父约束压行高，把字形底部裁掉（本项目原来在 54dp 里
 * 已经溢出过 4dp，靠字形本身撑住才没被裁）。
 *
 * 这里的做法是把整块几何按同一比例放大，而不是逐格去凑：槽、缝、整卡高度一起乘，
 * 块内各条中心线（主格价格中心与右列第几条同线）的比例完全不变，只是整块变高。
 * 默认 fontScale 1.0 时返回原值，定稿的 150dp / 77dp 不受影响。
 *
 * 上限 1.6：再往上没有版面空间，且 1.6 已覆盖系统「特大」档，宁可让内容自身撑高。
 */
@Composable
@ReadOnlyComposable
fun fontScaled(base: Dp): Dp {
    val scale = LocalDensity.current.fontScale.coerceIn(1f, MAX_FONT_SCALE)
    return base * scale
}

private const val MAX_FONT_SCALE = 1.6f
