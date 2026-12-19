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
import top.yukonga.miuix.kmp.material.EdgeStroke
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.material.edgeStroke
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The unified gate for "does this spot really become glass", the same test as inside [koilGlassPanelSurface]:
 * a base can be sampled (backdrop non-null) + blur master switch + glass spec enabled + the device can draw RuntimeShader.
 * Segmented controls, the rail and self-drawn surfaces all take it from here, so nobody writes four conditions and misses one.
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

/** The selection indicator basis (dark/light × rest/pressed), shared by segmented controls and the collapsed rail so two hardcoded copies cannot drift. */
object KOiLIndicatorAlpha {
    const val Dark = 0.133f
    const val DarkPressed = 0.26f
    const val Light = 0.06f
    const val LightPressed = 0.14f

    fun rest(isDark: Boolean): Float = if (isDark) Dark else Light
    fun pressed(isDark: Boolean): Float = if (isDark) DarkPressed else LightPressed
}

/**
 * The shadow tier for self-drawn surfaces: **not drawn** (`null`).
 *
 * Why not: KOiL's wallpaper is a flat colour, so a shadow can only land on flat colour outside the outline,
 * reading as a smeared dirty ring rather than lift; the larger the card the more obvious, and in dark mode it is invisible anyway.
 * Depth is carried by `edgeStroke` (the outline), matching the official "solid surfaceContainer + stroke with glass off".
 *
 * Official components (GlassNavigationBar / GlassNavigationRail / GlassBottomSheet / GlassDialog /
 * GlassDropdownPopup) never pass this value and keep the library's own default.
 */
val KOiLGlassShadow: GlassShadow? = null

/**
 * The glass surface tier: only decides where material and stroke come from, changing no values.
 * Pages (on-page) and overlays (inside dialogs / sheets) share the one [koilGlassPanelSurface] pipeline.
 */
enum class KOiLGlassTier { Surface, Overlay }

/**
 * Overlay-tier material: the official dialog default (`dialogGlass` + 0.72, tint = `surfaceContainerHigh`).
 * Kept in this file alongside [rememberKOiLGlassMaterial]; glass material is tunable in only these two places.
 */
@Composable
fun rememberKOiLGlassOverlayMaterial(): GlassMaterial = GlassDialogDefaults.material()

/**
 * The app's only "glass surface" primitive: grouped cards, segmented tabs, glass capsules and the page tier all take their background + edge here.
 *
 * It runs **the same pipeline as the official floating capsule navigation** (the call at `GlassNavigationBar.kt:411`):
 * material `puredThinGlass(isDark)`, style `GlassDefaults.Style`, `shading = false`,
 * with only `stroke` replaced — our tilt-driven edge.
 * Hence `blurRadius` / the three-stop colour scale / brightness / contrast / saturation are no longer passed by hand:
 * all of them live in the material, and light/dark are tiered automatically by `puredThinGlass(isDark)`.
 *
 * Returning `null` means glass does not apply (blur off / no backdrop layer / spec off / device without RuntimeShader),
 * and the caller falls back itself — always through [koilGlassFallbackSurface] (the official
 * `surfaceContainer` solid + the same edge).
 *
 * @param drawEdge pass true only when the whole surface is a single outline. Drawing per segment on a stitched card pulls
 *   rings of bright lines across the middle, so a card passes true only when first-and-last segment.
 * @param surfaceAlpha alpha for the whole block (background + edge), used only by capsule-like elements that must give way while expanding.
 * @param tier the tier only decides which material is used and whether the stroke reads static or tilt-driven; the values themselves are not changed here:
 *   [KOiLGlassTier.Surface] uses `puredThinGlass(isDark)` + the tilt stroke;
 *   [KOiLGlassTier.Overlay] uses the dialog-tier material ([rememberKOiLGlassOverlayMaterial]) + a static stroke
 *   (dialog content does not recompose with device tilt). Segmented tabs inside overlays go through here too, no longer assembling their own material and stroke.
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
    // The edge is always read in the draw phase (lambda overload): the tilt driver triggers no recomposition and no blur rebuild.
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
                // Self-drawn surfaces cast no shadow (see KOiLGlassShadow); official components keep their library default
                shadow = KOiLGlassShadow,
                shading = false,
            )
        },
    )
}

/**
 * Official material tier: `GlassMaterials.puredThinGlass(isDark)`, the same value as the `material()` used by the bottom bar / rail;
 * with dynamic colour it follows `dynamicGlassMaterial` and swaps only the third layer to `surfaceContainerHigh @ 60%`.
 */
@Composable
fun rememberKOiLGlassMaterial(isDark: Boolean): GlassMaterial {
    val base = GlassMaterials.puredThinGlass(isDark)
    // In light mode an opaque white solid is laid underneath (the official card surfaceContainer basis):
    // the page background #F7F7F7 differs from the card's 255 by 8 levels, and thin glass over a flat page drops to 250 (3 levels apart), which looks dull.
    // The dark tier is untouched — its background is already the three Luminosity / Overlay layers over #242424.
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
 * Draws only the app-wide edge without a background: for the solid fallback of "should have been glass but blur is off".
 * The official navigation bar still draws its edge with glass off, and cards must too, otherwise one screen has edges on the navigation and none on the cards.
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
 * The fallback form with glass off: `clip(shape)` + solid background + the same edge.
 *
 * The background defaults to `surfaceContainer` (light `#FFFFFF` / dark `#242424`), the same colour as the official
 * `GlassNavigationBar` / `GlassNavigationRail` fallbacks; callers may pass their own semantic colour.
 * The edge is the same `edgeStroke` as the glass-on state, so dark mode never gives "bright lines on the navigation, flat cards".
 * The shadow is **not drawn** per [KOiLGlassShadow] (`glassShadow(shape, null)` is a no-op in the official source),
 * consistent with the glass-on state — this is not a missing piece of the official fallback.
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
