package com.llpop.koil.ui.component

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import com.llpop.koil.ui.component.blur.LocalBlurEnabled
import com.llpop.koil.ui.component.effect.KOiLGlassEdgeTier
import com.llpop.koil.ui.component.effect.rememberEffectiveGlassSpec
import com.llpop.koil.ui.component.effect.rememberKOiLGlassEdgeStroke
import com.llpop.koil.ui.component.effect.rememberKOiLGlassEdgeStrokeStatic
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassDialogDefaults
import top.yukonga.miuix.kmp.glass.glassPanel
import top.yukonga.miuix.kmp.glass.glassShadow
import top.yukonga.miuix.kmp.material.GlassColorBlendMode
import top.yukonga.miuix.kmp.material.GlassColorLayer
import top.yukonga.miuix.kmp.material.GlassMaterial
import top.yukonga.miuix.kmp.material.GlassMaterials
import top.yukonga.miuix.kmp.material.GlassShadow
import top.yukonga.miuix.kmp.material.GlassShadows
import top.yukonga.miuix.kmp.material.EdgeStroke
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.material.edgeStroke
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 「这一处到底成不成玻璃」的统一门槛，与 [koilGlassPanelSurface] 内部同一判据：
 * 采得到底（backdrop 非空）+ 模糊总开关 + 玻璃规格启用 + 设备能画 RuntimeShader。
 * 分段控件、rail、自绘面都从这里取，避免各写四条而少一条。
 */
@Composable
fun rememberGlassActive(
    backdrop: Backdrop? = LocalWallpaperBackdrop.current ?: LocalPageBackdrop.current,
): Boolean {
    val spec = rememberEffectiveGlassSpec()
    return backdrop != null &&
        LocalBlurEnabled.current &&
        spec.enabled &&
        isRuntimeShaderSupported()
}

/** 选中指示块口径（暗/亮 × 静止/按下），分段控件与 rail 收起态共用一份，避免两处硬编码漂开。 */
object KOiLIndicatorAlpha {
    const val Dark = 0.133f
    const val DarkPressed = 0.26f
    const val Light = 0.06f
    const val LightPressed = 0.14f

    fun rest(isDark: Boolean): Float = if (isDark) Dark else Light
    fun pressed(isDark: Boolean): Float = if (isDark) DarkPressed else LightPressed
}

/**
 * 自绘面的阴影档：**不画**（`null`）。
 *
 * 为什么不画：KOiL 的壁纸是纯色，阴影只能落在轮廓之外的纯色地上，
 * 读起来是一圈抹开的脏边而不是抬升感；卡片面积越大越明显，深色下又完全不可见。
 * 层次交给 `edgeStroke`（描边）承担，与官方「关玻璃后用 surfaceContainer 实底 + 描边」一致。
 *
 * 官方组件（GlassNavigationBar / GlassNavigationRail / GlassBottomSheet / GlassDialog /
 * GlassDropdownPopup）一律不传这个值，保持库自己的默认。
 */
val KOiLGlassShadow: GlassShadow? = null

/**
 * 玻璃面的档位：只决定材质与描边的来源，不改任何数值。
 * 页面（贴页）与浮层（弹窗 / 弹层内）共用 [koilGlassPanelSurface] 这一条管线。
 */
enum class KOiLGlassTier { Surface, Overlay }

/**
 * 浮层档材质：官方弹窗默认（`dialogGlass` + 0.72，tint = `surfaceContainerHigh`）。
 * 与 [rememberKOiLGlassMaterial] 一起放在本文件，玻璃的材质只有这两处可调。
 */
@Composable
fun rememberKOiLGlassOverlayMaterial(): GlassMaterial = GlassDialogDefaults.material()

/**
 * 全 App 唯一的「玻璃面」原语：分组卡片、分段条、玻璃胶囊、页面档都从这一处拿底 + 边。
 *
 * 走的是**官方悬浮胶囊导航同一条管线**（`GlassNavigationBar.kt:411` 的那次调用）：
 * 材质 `puredThinGlass(isDark)`、风格 `GlassDefaults.Style`、`shading = false`，
 * 唯一替换的是 `stroke` —— 我们那条倾斜驱动的描边。
 * 因此不再手传 `blurRadius` / 三层色标 / brightness / contrast / saturation：
 * 那些量都在材质里，深浅由 `puredThinGlass(isDark)` 自动分档。
 *
 * 返回 `null` 表示玻璃不成立（关模糊 / 无背景层 / 规格关闭 / 设备不支持 RuntimeShader），
 * 由调用方自己兜底 —— 兜底口径统一走 [koilGlassFallbackSurface]（官方那套
 * `surfaceContainer` 实底 + 同一条描边）。
 *
 * @param drawEdge 只在整块面是单一轮廓时传 true。多段拼成的卡片逐段画边会在卡中间
 *   拉出一圈圈亮线，所以卡片只在「首段且末段」时传 true。
 * @param surfaceAlpha 整块（底 + 边）的透明度，仅供展开时要让位的胶囊类使用。
 * @param tier 档位只决定「用哪份材质、描边读静态还是倾斜驱动」，参数值本身不在这里改：
 *   [KOiLGlassTier.Surface] 用 `puredThinGlass(isDark)` + 倾斜描边；
 *   [KOiLGlassTier.Overlay] 用弹窗那档材质（[rememberKOiLGlassOverlayMaterial]）+ 静态描边
 *   （弹窗内容不随设备倾斜重组）。浮层里的分段条也走这里，不再自己拼材质和描边。
 */
@Composable
fun Modifier.koilGlassPanelSurface(
    shape: GlassShape,
    backdrop: Backdrop? = LocalWallpaperBackdrop.current ?: LocalPageBackdrop.current,
    drawEdge: Boolean = true,
    surfaceAlpha: Float = 1f,
    tier: KOiLGlassTier = KOiLGlassTier.Surface,
): Modifier? {
    val spec = rememberEffectiveGlassSpec()
    val isDark = LocalKOiLDarkTheme.current
    val edgeStroke = rememberKOiLGlassEdgeStroke(isDark = isDark, spec = spec)
    val staticEdge = rememberKOiLGlassEdgeStrokeStatic(isDark = isDark, spec = spec)
    if (backdrop == null) return null
    if (!rememberGlassActive(backdrop)) return null
    val showsEdge = drawEdge && spec.edgeTier != KOiLGlassEdgeTier.Disabled
    val material = when (tier) {
        KOiLGlassTier.Surface -> rememberKOiLGlassMaterial(isDark)
        KOiLGlassTier.Overlay -> rememberKOiLGlassOverlayMaterial()
    }
    // 描边一律在绘制阶段读取（lambda 重载）：倾斜驱动不触发重组、不重建模糊。
    val strokeProvider: () -> EdgeStroke? = when (tier) {
        KOiLGlassTier.Surface -> { { if (showsEdge) edgeStroke.value else null } }
        KOiLGlassTier.Overlay -> { { if (showsEdge) staticEdge else null } }
    }
    return then(
        remember(backdrop, shape, material, surfaceAlpha, showsEdge, tier) {
            Modifier.glassPanel(
                backdrop = backdrop,
                shape = shape,
                alpha = surfaceAlpha,
                material = material,
                stroke = strokeProvider,
                // 自绘面不投影（详见 KOiLGlassShadow）；官方组件各自保留库默认
                shadow = KOiLGlassShadow,
                shading = false,
            )
        },
    )
}

/**
 * 官方材质档：`GlassMaterials.puredThinGlass(isDark)`，与底栏 / rail 用的 `material()` 同值；
 * 动态取色时照 `dynamicGlassMaterial` 只换第三层为 `surfaceContainerHigh @ 60%`。
 */
@Composable
fun rememberKOiLGlassMaterial(isDark: Boolean): GlassMaterial {
    val base = GlassMaterials.puredThinGlass(isDark)
    // 浅色垫一层不透明白实底（官方卡片 surfaceContainer 口径）：
    // 页底 #F7F7F7 与卡面 255 差 8 级，薄玻璃叠在纯色页上只剩 250（差 3 级）才发闷。
    // 深色档不动 —— 那里的底本来就是 #242424 的 Luminosity / Overlay 三层。
    val based = if (isDark) base else base.copy(
        first = GlassColorLayer(Color.White, GlassColorBlendMode.SrcOver),
    )
    if (!MiuixTheme.isDynamicColor) return based
    val tint = MiuixTheme.colorScheme.surfaceContainerHigh
    return remember(based, tint) {
        based.copy(third = GlassColorLayer(tint.copy(alpha = 0.6f), GlassColorBlendMode.SrcOver))
    }
}

/**
 * 只画全站那条描边、不铺底：给「本来该是玻璃、但模糊被关掉」的实色兜底用。
 * 官方导航条关玻璃后描边照画，卡片也得照画，否则同屏只有导航有边、卡片没边。
 */
@Composable
fun Modifier.koilGlassEdge(shape: GlassShape): Modifier {
    val spec = rememberEffectiveGlassSpec()
    if (spec.edgeTier == KOiLGlassEdgeTier.Disabled) return this
    val edgeStroke = rememberKOiLGlassEdgeStroke(
        isDark = LocalKOiLDarkTheme.current,
        spec = spec,
    )
    return edgeStroke(shape, { edgeStroke.value })
}

/**
 * 关玻璃后的兜底形态：`clip(shape)` + 实底 + 同一条描边。
 *
 * 底默认取 `surfaceContainer`（浅 `#FFFFFF` / 深 `#242424`），与官方
 * `GlassNavigationBar` / `GlassNavigationRail` 的 fallback 同色；调用方也可以传自己的语义色。
 * 边与开玻璃态是同一条 `edgeStroke`，深色下不会出现「导航有亮线、卡片是平的」。
 * 阴影按 [KOiLGlassShadow] 的口径**不画**（`glassShadow(shape, null)` 在官方源码里就是 no-op），
 * 与开玻璃态保持一致 —— 这里不是漏了官方 fallback 的某一样。
 */
@Composable
fun Modifier.koilGlassFallbackSurface(
    shape: GlassShape,
    surfaceAlpha: Float = 1f,
    drawEdge: Boolean = true,
    color: Color = MiuixTheme.colorScheme.surfaceContainer,
): Modifier {
    val spec = rememberEffectiveGlassSpec()
    val isDark = LocalKOiLDarkTheme.current
    val edgeStroke = rememberKOiLGlassEdgeStroke(isDark = isDark, spec = spec)
    val showsEdge = drawEdge && spec.edgeTier != KOiLGlassEdgeTier.Disabled
    return this
        .graphicsLayer { alpha = surfaceAlpha }
        .glassShadow(shape, KOiLGlassShadow, surfaceAlpha)
        .clip(shape)
        .background(color)
        .then(if (showsEdge) Modifier.edgeStroke(shape, { edgeStroke.value }) else Modifier)
}
