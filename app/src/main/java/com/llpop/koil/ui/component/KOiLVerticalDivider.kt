package com.llpop.koil.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import top.yukonga.miuix.kmp.basic.DividerDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 页面统一竖向分隔线：并排两栏之间的分界，或一行里左右两块之间的 1dp 竖线。
 *
 * 与 [KOiLHorizontalDivider] 同一份口径——厚度与颜色只在这里定一次，调用处只决定高度，
 * 不再各页面各自写 width/height/background。画在玻璃卡内（[LocalOnGlassSurface] 为 true）时
 * 同样改用 onSurface 的低 alpha 中性线，原因见横向那条的注释。
 */
@Composable
fun KOiLVerticalDivider(modifier: Modifier = Modifier) {
    val onGlass = LocalOnGlassSurface.current
    Box(
        modifier = modifier
            .width(DividerDefaults.Thickness)
            .fillMaxHeight()
            .background(
                if (onGlass) {
                    MiuixTheme.colorScheme.onSurface.copy(alpha = 0.09f)
                } else {
                    DividerDefaults.DividerColor
                },
            ),
    )
}
