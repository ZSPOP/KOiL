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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import com.llpop.koil.ui.component.effect.KOiLGlassEdgeTier
import com.llpop.koil.ui.component.effect.rememberEffectiveGlassSpec
import com.llpop.koil.ui.component.effect.rememberKOiLGlassEdgeStroke
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.material.edgeStroke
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
 * @param fallbackColor 玻璃不可用（关模糊 / 无背景层 / 不支持 RuntimeShader）时的兜底底色。
 *   传 null 走自动口径：浅色取 `surfaceContainer` —— 与关掉玻璃的卡片段、分段条同一块实底白，
 *   胶囊才不会在纯色页上比别人更灰（或更蓝）；深色仍用 8% 薄纱（白低透明度在深色底上才成立）。
 * @param tint 压在玻璃层之上、内容之下的叠色，**只在真玻璃上生效**。给「胶囊落在玻璃卡上」用：
 *   卡片与胶囊同规格、同采壁纸层（`glassPanel` 采的是壁纸而不是身后的卡片），纯胶囊在卡上
 *   只剩一圈描边能看见；叠一层语义色才拉得出来。兜底分支不叠 —— 那里的底本身就是这个色，
 *   再叠会变成两倍浓度。
 * @param onClick 传 null 则是纯展示胶囊，不参与点击，也没有按下反馈。
 */
@Composable
fun KOiLGlassCapsule(
    modifier: Modifier = Modifier,
    backdrop: Backdrop? = LocalWallpaperBackdrop.current,
    surfaceAlpha: Float = 1f,
    fallbackColor: Color? = null,
    tint: Color? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    onClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val capsuleShape = remember { GlassShape(CardCornerRadius) }
    // 底与边都走全 App 唯一原语（与分组卡片同一份采样参数、同一条描边）；
    // 不能玻璃时走 koilGlassFallbackSurface（surfaceContainer 实底 + 全站 edgeStroke），轮廓不变。
    val panelSurface = Modifier.koilGlassPanelSurface(
        shape = capsuleShape,
        backdrop = backdrop,
        surfaceAlpha = surfaceAlpha,
    )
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
    val surface: Modifier = panelSurface ?: run {
        // 只有兜底这一支才需要描边状态：玻璃成立时描边由原语内部持有，
        // 这里多挂一份倾斜监听没有意义
        val spec = rememberEffectiveGlassSpec()
        val edgeStroke = rememberKOiLGlassEdgeStroke(isDark = LocalKOiLDarkTheme.current, spec = spec)
        val tinted = fallbackColor
        if (tinted != null) {
            // 品牌色胶囊（補錄 / 一鍵沿用 / 已連接）：底色本身就是语义色，不套 surfaceContainer；
            // 边也走全站同一条 edgeStroke —— 之前这里自写的 1dp 6% 细线在深色下明显比
            // 普通胶囊细一档，同屏两种边正是本次要消掉的问题。
            Modifier
                .clip(capsuleShape)
                .background(tinted.copy(alpha = tinted.alpha * surfaceAlpha))
                .then(
                    if (surfaceAlpha >= 1f && spec.edgeTier != KOiLGlassEdgeTier.Disabled) {
                        Modifier.edgeStroke(capsuleShape, { edgeStroke.value })
                    } else {
                        Modifier
                    },
                )
        } else {
            // 普通胶囊：与官方导航条关玻璃后的形态一致 —— surfaceContainer 实底 + 同一条描边，
            // 不再用深色那层 8% 白薄纱（官方暗色是 #242424 实底）。
            Modifier.koilGlassFallbackSurface(capsuleShape, surfaceAlpha)
        }
    }

    val glassActive = panelSurface != null
    Box(
        modifier = modifier
            .then(surface)
            .then(clickableModifier),
    ) {
        // 叠色画在玻璃之上、内容之下；只叠真玻璃 —— 兜底那块的底已经是同一个色，
        // 再叠一层就成了两倍浓度。
        if (tint != null && glassActive) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(capsuleShape)
                    .background(tint.copy(alpha = tint.alpha * surfaceAlpha)),
            )
        }
        Row(
            modifier = Modifier.padding(contentPadding),
            verticalAlignment = verticalAlignment,
            content = content,
        )
    }
}
