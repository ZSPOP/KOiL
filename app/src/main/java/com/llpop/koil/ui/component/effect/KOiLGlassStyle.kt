package com.llpop.koil.ui.component.effect

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.material.EdgeStroke
import top.yukonga.miuix.kmp.material.EdgeStrokes

/**
 * The bevel (edge stroke) width used app-wide on glass.
 *
 * The official [EdgeStrokes] Small tier is "2.6dp light / 2.3dp dark". On a light card face, which is solid white, the 5% white highlight has almost
 * no luminance contrast and only the bevel itself is visible, so 2.6dp reads as a thick ring; on a dark base the contrast is enough and 2.3dp is right.
 * So everywhere (cards / capsules / segments / dialogs / sheets / bottom bar / rail / top-bar round buttons) is pulled to 2.3dp:
 * the light theme thins by one step and dark is unchanged. The width ([EdgeStroke.width] = 0.8dp) and alpha (5% light / 8% dark) stay put —
 * the bevel decides how thick and the alpha decides how bright; do not use alpha to make up for thickness.
 */
val KOiLEdgeBevel: Dp = 2.3.dp

/**
 * The edge-stroke tier for glass cards: the same name and meaning as the official example's `EdgeStrokeConfig.Container`.
 */
enum class KOiLGlassEdgeTier {
    Disabled,
    Large,
    Medium,
    Small;

    fun resolve(isDark: Boolean): EdgeStroke? {
        val base = when (this) {
            Disabled -> null
            Large -> if (isDark) EdgeStrokes.BigDark else EdgeStrokes.BigLight
            Medium -> if (isDark) EdgeStrokes.MiddleDark else EdgeStrokes.MiddleLight
            Small -> if (isDark) EdgeStrokes.SmallDark else EdgeStrokes.SmallLight
        }
        return base?.copy(bevel = KOiLEdgeBevel)
    }
}

/**
 * The single source of glass-card parameters app-wide. Changing the look touches only this one place and every glass-enabled component follows;
 * overriding [LocalKOiLGlassSpec] at runtime takes effect immediately too.
 *
 * Only the four items the current pipeline really reads remain: `enabled` / `edgeTier` / `tiltDriven` plus the two sensitivities.
 * The material (`puredThinGlass(isDark)`'s three colour layers, the R20 radius, noise) and brightness / contrast / saturation
 * are all decided inside `glassPanel(material =)` now; a second copy in the spec would never be read
 * and only make people believe a change has an effect — to tune the material change `rememberKOiLGlassMaterial`.
 *
 * @param enabled whether glass is on overall (turning it off falls back to the solid everywhere).
 * @param edgeTier the edge-stroke tier; the official demo defaults to Small Container.
 * @param tiltDriven whether the two edge-stroke light sources shift with device tilt.
 * @param primarySensitivity / secondarySensitivity tilt-follow sensitivities of the two light sources.
 */
@Immutable
data class KOiLGlassSpec(
    val enabled: Boolean = true,
    val edgeTier: KOiLGlassEdgeTier = KOiLGlassEdgeTier.Small,
    val tiltDriven: Boolean = true,
    val primarySensitivity: Float = 0.15f,
    val secondarySensitivity: Float = 0.12f,
)

/** The glass-card parameter scope; defaults are [KOiLGlassSpec]'s. */
val LocalKOiLGlassSpec = compositionLocalOf { KOiLGlassSpec() }

/**
 * Takes the parameters actually in effect.
 *
 * This only pulls the spec out of the scope — material and light/dark tiers are decided in `rememberKOiLGlassMaterial`
 * via `puredThinGlass(isDark)` (including the third layer becoming `surfaceContainerHigh @ 60%` under dynamic colour),
 * and no colour layer is changed here, so two places do not decide the same thing.
 */
@Composable
fun rememberEffectiveGlassSpec(): KOiLGlassSpec = LocalKOiLGlassSpec.current
