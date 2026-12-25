package com.llpop.koil.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import com.llpop.koil.ui.component.blur.rememberEmptyBackdrop
import com.llpop.koil.ui.component.effect.KOiLGlassEdgeTier
import com.llpop.koil.ui.component.effect.rememberEffectiveGlassSpec
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRowDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The app's only segmented control: the overview's range filter, the oil-price detail's grade and the import preview's category tabs all use it.
 *
 * Why it exists: with every screen assembling its own parameters, material, stroke and press feel drifted into several sets. Here
 * "sampled base + stroke + gauze fallback" is fixed once, and pages pass only labels, the selection and callbacks; the animation (indicator double spring,
 * finger-following drag, press scale and colour) all goes through the official [GlassSegmentedTabRow], so it is identical everywhere.
 *
 * Glass basis (two material tiers, see [KOiLSegmentedMaterial]):
 * - page tier (default): the surface and stroke go through [koilGlassPanelSurface], the same spec as grouped glass cards
 *   (same tier for brightness / contrast / saturation / tint layer / stroke), with the official material disabled entirely;
 * - overlay tier: dialog panels use the official dialog material, and the card tier would be a step brighter than the panel, so inside overlays the
 *   dialog-tier material and static stroke are restored (both decided inside the unified entry), with the sampling source unchanged.
 * - with blur off both tiers fall back to [koilGlassFallbackSurface] (`surfaceContainer` solid + the one app-wide
 *   `edgeStroke`), and the indicator reads [KOiLIndicatorAlpha], matching glass-off cards,
 *   no longer a white gauze over the wallpaper.
 * - when no base can be sampled (blur off / spec off / unsupported device) it likewise uses the solid fallback.
 *
 * @param backdrop the sampling target: the wallpaper layer by default, falling back to the page's recorded layer; overlays (dialogs) follow this too.
 * @param material the material tier: [KOiLSegmentedMaterial.Card] for page glass cards,
 *   [KOiLSegmentedMaterial.Overlay] in dialogs / bottom sheets.
 * @param height the only size parameter allowed to be tuned per case — lower it if it feels tall in a dialog; material and animation are not separately configurable.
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
    // The sampling source resolves by material tier:
    // - the overlay tier prefers the "composed page layer" (in a dialog = host.backdrop, already dimmed by DialogContentAlpha,
    //   the very layer the panel samples); preferring the wallpaper instead would make the dialog's track a step brighter than the panel and bluish
    //   — the wallpaper layer is not dimmed, so the blur brings brightness the panel does not have.
    // - the page tier prefers the wallpaper layer (the wallpaper behind the screen), the same basis as grouped glass cards.
    val resolvedBackdrop: Backdrop? = backdrop ?: when (material) {
        KOiLSegmentedMaterial.Overlay -> LocalPageBackdrop.current ?: LocalWallpaperBackdrop.current
        KOiLSegmentedMaterial.Card -> LocalWallpaperBackdrop.current ?: LocalPageBackdrop.current
    }
    val glassSpec = rememberEffectiveGlassSpec()
    // The same gate as grouped cards: a base can be sampled + blur master switch + spec enabled + the device can draw textureBlur
    val glassActive = rememberGlassActive(resolvedBackdrop)
    val showsEdge = glassActive && glassSpec.edgeTier != KOiLGlassEdgeTier.Disabled
    val fallbackShape = GlassSegmentedTabRowDefaults.shape(height)
    // The official surface's own material uses the official default brightness / saturation, darker and flatter than grouped cards; on the page tier
    // the official surface is therefore made fully transparent, keeping only geometry / text / indicator animation, and the background is drawn by koilGlassPanelSurface
    // from the same spec. Page tier: surface and stroke go through the card primitive (the official material fully disabled, avoiding two solid layers)
    // Both tiers go through one entry: the tier only swaps the source of material / stroke, never the parameter values.
    // The overlay tier used to assemble material + static stroke itself and leave the background to the official drawing, so the shadow fell back on the library default;
    // now the background is drawn by this pipeline too and the official layer is fully disabled (the same basis as the page tier).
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
        // The background (overlay tier included) is entirely taken over by koilGlassPanelSurface, so the official layer must be fully disabled
        surfaceAlpha = 0f,
        material = GlassSegmentedTabRowDefaults.material(),
        // Fully transparent while the material is raised, letting the sampled layer take over completely; at rest it uses gauze rather than the official opaque
        // resting colour (the latter is designed to stop content showing through and would be much more solid than the neighbouring card)
        trackColor = if (glassActive) {
            Color.Transparent
        } else {
            // With blur off the card falls back to a solid surfaceContainer, and the track must match, or over the wallpaper
            // it shows a brighter patch than the card (the measured mismatch was exactly this)
            colors.surfaceContainer
        },
        // With glass off the indicator no longer uses the ad-hoc 16% but the app-wide basis (13.3% dark / 6% light),
        // the same value as the card and rail selection blocks, avoiding two selection strengths on one screen
        indicatorColor = if (glassActive) {
            GlassSegmentedTabRowDefaults.indicatorColor()
        } else {
            colors.onSurface.copy(alpha = KOiLIndicatorAlpha.rest(isDark = LocalKOiLDarkTheme.current))
        },
        stroke = null,
        // The overlay tier's background is drawn by the official side, so the shadow must be taken over explicitly: the official default is GlassShadows.Float,
        // whose 5% black on a light white panel presses out a grey stripe (invisible in dark mode, which is why it never surfaced).
        // Same basis as self-drawn surfaces, so changing KOiLGlassShadow alone propagates app-wide.
        shadow = KOiLGlassShadow,
        modifier = modifier
            // Glass off: the whole thing takes the unified fallback (solid + stroke + shadow), no more hand-drawn 1dp 6% hairline —
            // that edge is not the same drawing as the card / capsule edgeStroke and looks visibly thinner in dark mode
            .then(glassSurface ?: if (glassActive) Modifier else Modifier.koilGlassFallbackSurface(fallbackShape)),
    )
}
