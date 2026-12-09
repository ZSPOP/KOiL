package com.llpop.koil.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.SinkFeedback
import top.yukonga.miuix.kmp.utils.pressable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/**
 * 胶囊展开淡出时该用哪份 backdrop：完全收起（appear 归 1）才走玻璃，动画期间返回 null 走兜底实底。
 *
 * 起因：同屏挂上 `GlassDropdownPopup` 后，这枚胶囊的 `glassPanel` 会把壁纸层采成黑色
 * （首页省份胶囊实测，关掉模糊即消失）。淡出只在 180ms 内发生，这一段用实底肉眼无感；
 * 上游修好采样问题后，只改这一处即可全站切回真玻璃。
 */
@Composable
internal fun rememberCapsuleBackdrop(appear: Float): Backdrop? =
    if (appear >= 1f) LocalWallpaperBackdrop.current else null

/**
 * 全 App 唯一的玻璃胶囊（数据页「補錄」、油价明细两个下拉 pill 都用它）。
 * 之前每个胶囊各写一遍采样 + 描边 + 兜底，参数一改就漂；这里收成一处：同一个 [GlassShape]
 * （[CardCornerRadius]）、同一套 [rememberEffectiveGlassSpec] 参数、同一条全站描边与按下推送反馈；
 * 调用方只管内容和内距。
 *
 * @param surfaceAlpha 整块（底 + 边）的透明度，只给「展开时胶囊让位给锚面」这类场景用。
 * @param onClick 传 null 则是纯展示胶囊，不参与点击，也没有按下反馈。
 *
 * 材质只有一套，**底不再由调用方给**：语义只由内容里的文字色承载，胶囊本身不再铺一块
 * 语义色实底（12% 主色 / 白 10% 那两块已全部去掉）。层次走与月份索引行同一档口径——
 * 玻璃生效时在玻璃之上叠 5.5% `onSurface`（浅色：白卡上约 #F0F0F0，模糊与描边都还在），
 * 玻璃不成立时回落实色面（浅色 #EEEEEE、深色 `surfaceContainer`）+ 同一条全站描边。
 */
@Composable
fun KOiLGlassCapsule(
    modifier: Modifier = Modifier,
    backdrop: Backdrop? = LocalWallpaperBackdrop.current,
    surfaceAlpha: Float = 1f,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    onClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val capsuleShape = remember { GlassShape(CardCornerRadius) }
    val isDark = LocalKOiLDarkTheme.current
    val scheme = MiuixTheme.colorScheme
    // 底与边都走全 App 唯一原语（与分组卡片同一份采样参数、同一条描边）。
    val panelSurface = Modifier.koilGlassPanelSurface(
        shape = capsuleShape,
        backdrop = backdrop,
        surfaceAlpha = surfaceAlpha,
    )
    // 浅色玻璃档的中性叠色：白卡上薄纱 + 采样都接近白，不叠这一层胶囊就会和卡片融成一片。
    // 深色不叠（薄纱在深底上本来就能读出来），实色档按深浅各给一档，见 fallback 分支。
    val glassTint = if (isDark) null else scheme.onSurface.copy(alpha = 0.055f * surfaceAlpha)
    val interaction = remember { MutableInteractionSource() }
    val pressFeedback = remember { SinkFeedback() }
    val clickableModifier = if (onClick != null) {
        Modifier
            .pressable(
                interactionSource = interaction,
                indication = pressFeedback,
                delay = null,
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    } else {
        Modifier
    }
    val surface: Modifier = panelSurface?.let { glass ->
        if (glassTint != null) {
            glass.then(Modifier.clip(capsuleShape).background(glassTint))
        } else {
            glass
        }
    } ?: run {
        // 实色档：浅色压一档灰（否则白胶囊叠在白卡上只剩描边），深色仍用官方那条
        // surfaceContainer 实底 —— 与关掉玻璃的卡片段、导航条同一形态。
        val color = if (isDark) scheme.surfaceContainer else lerp(scheme.surface, scheme.onSurface, 0.035f)
        Modifier.koilGlassFallbackSurface(capsuleShape, surfaceAlpha, color = color)
    }

    Box(
        modifier = modifier
            .then(surface)
            .then(clickableModifier),
    ) {
        Row(
            modifier = Modifier.padding(contentPadding),
            verticalAlignment = verticalAlignment,
            content = content,
        )
    }
}
