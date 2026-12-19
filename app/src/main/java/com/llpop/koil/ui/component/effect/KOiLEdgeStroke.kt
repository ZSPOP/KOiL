package com.llpop.koil.ui.component.effect

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.remember
import top.yukonga.miuix.kmp.material.EdgeStroke
import top.yukonga.miuix.kmp.material.sensor.rememberDeviceTilt
import top.yukonga.miuix.kmp.material.withTilt

/**
 * Mirrors the official example `component/edge/ContainerEdgeStroke.kt`'s `rememberContainerEdgeStrokeState`:
 * the base stroke is taken by [KOiLGlassSpec.edgeTier], the two light sources shift with device tilt, and the glass edge moves with the phone's attitude
 * like the official demo. With [KOiLGlassEdgeTier.Disabled] it returns null (equivalent to no edge).
 */
@Composable
fun rememberKOiLGlassEdgeStroke(
    isDark: Boolean,
    spec: KOiLGlassSpec = LocalKOiLGlassSpec.current,
): State<EdgeStroke?> {
    val baseStroke = spec.edgeTier.resolve(isDark)
    val tilt = rememberDeviceTilt()
    return remember(baseStroke, spec.tiltDriven, spec.primarySensitivity, spec.secondarySensitivity, tilt) {
        computedStateOf {
            when {
                baseStroke == null -> null
                !spec.tiltDriven -> baseStroke
                else -> {
                    val sample = tilt.value
                    baseStroke.copy(
                        primary = baseStroke.primary.withTilt(sample, spec.primarySensitivity),
                        secondary = baseStroke.secondary.withTilt(sample, spec.secondarySensitivity),
                    )
                }
            }
        }
    }
}

/**
 * Static version: takes the base stroke by tier only, without device tilt. For overlays that recompose wholesale as soon as they open
 * (confirm dialogs, bottom sheets, top-bar buttons, the bottom bar) — their stroke is an ordinary value parameter, and
 * using [rememberKOiLGlassEdgeStroke] would recompose the sheet's whole content on every tilt.
 */
@Composable
fun rememberKOiLGlassEdgeStrokeStatic(
    isDark: Boolean,
    spec: KOiLGlassSpec = LocalKOiLGlassSpec.current,
): EdgeStroke? = remember(isDark, spec.edgeTier) { spec.edgeTier.resolve(isDark) }
