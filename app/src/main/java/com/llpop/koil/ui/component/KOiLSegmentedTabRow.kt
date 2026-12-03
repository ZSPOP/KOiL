package com.llpop.koil.ui.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.llpop.koil.ui.component.blur.LocalBlurEnabled
import com.llpop.koil.ui.component.blur.rememberEmptyBackdrop
import com.llpop.koil.ui.component.effect.KOiLGlassEdgeTier
import com.llpop.koil.ui.component.effect.rememberEffectiveGlassSpec
import com.llpop.koil.ui.component.effect.rememberKOiLGlassEdgeStrokeStatic
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRowDefaults
import top.yukonga.miuix.kmp.material.GlassMaterial
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 全 App 唯一的分段控件：数据总览的范围筛选、油价明细的油号、导入预览的分类页签都用它。
 *
 * 存在的理由：分段控件各处自己拼参数，材质、描边、按压手感就会漂成几套。这里把
 * 「采样底 + 描边 + 薄纱兜底」一次写死，页面只传标签、选中项和回调；动画（指示块双弹簧、
 * 跟手拖动、按下缩放与颜色）全走官方 [GlassSegmentedTabRow]，各处必然一致。
 *
 * 玻璃口径（两条材质档，见 [KOiLSegmentedMaterial]）：
 * - 页面档（默认）：底面与描边走 [koilGlassPanelSurface]，与分组玻璃卡片同一份 spec
 *   （亮度/对比度/饱和度/混色层/描边同档），官方那层材质整条关闭；
 * - 浮层档：弹窗面板用的是官方弹窗材质，塞卡片档会比面板亮一档，所以浮层里恢复
 *   弹窗档材质与静态描边（都由统一入口内部决定），采样源不变。
 * - 模糊关时两条档都退成 [koilGlassFallbackSurface]（`surfaceContainer` 实底 + 全站同一条
 *   `edgeStroke`），指示块读 [KOiLIndicatorAlpha]，与关掉玻璃的卡片同一个观感，
 *   不再是叠在壁纸上的白薄纱。
 * - 采不到底（模糊关/规格关/设备不支持）同样走实底。
 *
 * @param backdrop 采样目标，默认取壁纸层、回落到页面录制层；呼出层（弹窗）里也走这一条。
 * @param material 材质档：页面玻璃卡片用 [KOiLSegmentedMaterial.Card]，
 *   弹窗/底部弹层里用 [KOiLSegmentedMaterial.Overlay]。
 * @param height 唯一允许按场景微调的尺寸参数 —— 弹窗里觉得高就调小，材质与动画不另设。
 */
enum class KOiLSegmentedMaterial { Card, Overlay }

@Composable
fun KOiLSegmentedTabRow(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    backdrop: Backdrop? = null,
    material: KOiLSegmentedMaterial = KOiLSegmentedMaterial.Card,
    height: Dp = GlassSegmentedTabRowDefaults.Height,
) {
    if (tabs.isEmpty()) return

    val colors = MiuixTheme.colorScheme
    // 采样源按材质档解析：
    // - 浮层档优先采「页面合成层」（弹窗里 = host.backdrop，已经过 DialogContentAlpha
    //   压暗，正是面板自己采的那层）；若仍按壁纸优先，弹窗轨道会比面板亮一档、偏蓝
    //   —— 壁纸层没被压暗，模糊上来就是面板所没有的那份亮度。
    // - 页面档优先采壁纸层（屏幕后那层壁纸），与分组玻璃卡片同一口径。
    val resolvedBackdrop: Backdrop? = backdrop ?: when (material) {
        KOiLSegmentedMaterial.Overlay -> LocalPageBackdrop.current ?: LocalWallpaperBackdrop.current
        KOiLSegmentedMaterial.Card -> LocalWallpaperBackdrop.current ?: LocalPageBackdrop.current
    }
    val glassSpec = rememberEffectiveGlassSpec()
    // 与分组卡片同一门槛：采得到底 + 模糊总开关 + 规格启用 + 设备能画 textureBlur
    val glassActive = rememberGlassActive(resolvedBackdrop)
    val showsEdge = glassActive && glassSpec.edgeTier != KOiLGlassEdgeTier.Disabled
    val fallbackShape = GlassSegmentedTabRowDefaults.shape(height)
    // 官方面自带的材质走官方默认 brightness/saturation，比分组卡片暗且平；页面档
    // 因此让官方面整条透明，只保留几何/文字/指示块动画，底面改由 koilGlassPanelSurface
    // 用同一份 spec 画出来。页面档：底面与描边走卡片原语（官方那层材质整条关掉，避免两层叠实）
    // 两档都走同一个入口：档位只换材质/描边的来源，参数值不改。
    // 浮层档以前自己拼 material + 静态描边、底交给官方画，阴影就漏在库默认上；
    // 现在底面同样由这条管线画，官方那层整条关掉（与页面档同一个口径）。
    val tier = when (material) {
        KOiLSegmentedMaterial.Card -> KOiLGlassTier.Surface
        KOiLSegmentedMaterial.Overlay -> KOiLGlassTier.Overlay
    }
    val glassSurface = if (glassActive) {
        Modifier.koilGlassPanelSurface(
            shape = fallbackShape,
            backdrop = resolvedBackdrop,
            drawEdge = showsEdge,
            tier = tier,
        )
    } else {
        null
    }

    GlassSegmentedTabRow(
        tabs = tabs,
        selectedIndex = selectedIndex,
        onSelect = onSelect,
        backdrop = resolvedBackdrop ?: rememberEmptyBackdrop(),
        height = height,
        // 底面（含浮层档）全部由 koilGlassPanelSurface 接管，官方那层必须整条关掉
        surfaceAlpha = 0f,
        material = GlassSegmentedTabRowDefaults.material(),
        // 材质升起时整条透明，让采样层完全接管；静止态用薄纱而不是官方那个不透明的
        // resting 色（后者是为防内容穿透设计的，放在这里会比旁边的卡片实一大截）
        trackColor = if (glassActive) {
            Color.Transparent
        } else {
            // 模糊关时卡片退成实色 surfaceContainer，轨道必须同色，否则叠在壁纸上
            // 比卡片亮一块（实测的「不协调」就是这一条）
            colors.surfaceContainer
        },
        // 关玻璃时指示块不再用 16% 的临时值，改读全站同一份口径（暗 13.3% / 亮 6%），
        // 与卡片、rail 的选中块同值，避免"同一屏两种选中浓度"
        indicatorColor = if (glassActive) {
            GlassSegmentedTabRowDefaults.indicatorColor()
        } else {
            colors.onSurface.copy(alpha = KOiLIndicatorAlpha.rest(isDark = LocalKOiLDarkTheme.current))
        },
        stroke = null,
        // 浮层档底面由官方画，阴影也必须显式接管：官方默认是 GlassShadows.Float，
        // 黑 5% 落在浅色白面板上会压出一条灰带（深色下看不见，所以一直没暴露）。
        // 与自绘面同一口径，改 KOiLGlassShadow 一处就能全站跟着走。
        shadow = KOiLGlassShadow,
        modifier = modifier
            // 关玻璃：整体走统一兜底（实底 + 描边 + 阴影），不再自己画 1dp 6% 细线 ——
            // 那种边与卡片/胶囊的 edgeStroke 不是同一种画法，深色下会明显细一圈
            .then(glassSurface ?: if (glassActive) Modifier else Modifier.koilGlassFallbackSurface(fallbackShape)),
    )
}
