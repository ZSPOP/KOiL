package com.llpop.koil.ui.component.effect

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.material.EdgeStroke
import top.yukonga.miuix.kmp.material.EdgeStrokes

/**
 * 全站玻璃描边倒角宽度。
 *
 * 官方 [EdgeStrokes] 的 Small 档是「浅 2.6dp / 深 2.3dp」。浅色卡面是实白，5% 白高光的明度反差
 * 几乎没有，只剩这圈倒角本身可辨，2.6dp 就被看成「一圈粗边」；深色底反差足够，2.3dp 正好。
 * 因此全站（卡片 / 胶囊 / 分段 / 弹窗 / 弹层 / 底栏 / rail / 顶栏圆钮）统一收到 2.3dp：
 * 浅色变细一档，深色毫无变化。宽度（[EdgeStroke.width] = 0.8dp）与透明度（浅 5% / 深 8%）不动 ——
 * 倒角决定「多粗」，透明度决定「多亮」，不要拿透明度去补粗细。
 */
val KOiLEdgeBevel: Dp = 2.3.dp

/**
 * 玻璃卡的描边档位：与官方 example `EdgeStrokeConfig.Container` 同名同义。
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
 * 全站玻璃卡的唯一参数源。改观感只动这里一处，所有接了玻璃的组件一起变；
 * 运行时覆盖 [LocalKOiLGlassSpec] 也能立刻生效。
 *
 * 只留当前管线真正读取的四项：`enabled` / `edgeTier` / `tiltDriven` + 两个灵敏度。
 * 材质（`puredThinGlass(isDark)` 的三层色层、R20 半径、噪声）与亮度 / 对比 / 饱和度
 * 现在全部由 `glassPanel(material =)` 内部决定，spec 里再放一份不会被读取，
 * 只会让人以为改了有效果 —— 要调材质请改 `rememberKOiLGlassMaterial`。
 *
 * @param enabled 是否整体启用玻璃（关掉即全部回落实底兜底）。
 * @param edgeTier 描边档位，官方 demo 默认 Small Container。
 * @param tiltDriven 描边双光源是否随设备倾斜偏移。
 * @param primarySensitivity / secondarySensitivity 两个光源的倾斜跟随灵敏度。
 */
@Immutable
data class KOiLGlassSpec(
    val enabled: Boolean = true,
    val edgeTier: KOiLGlassEdgeTier = KOiLGlassEdgeTier.Small,
    val tiltDriven: Boolean = true,
    val primarySensitivity: Float = 0.15f,
    val secondarySensitivity: Float = 0.12f,
)

/** 玻璃卡参数作用域；默认即 [KOiLGlassSpec] 的默认值。 */
val LocalKOiLGlassSpec = compositionLocalOf { KOiLGlassSpec() }

/**
 * 取实际生效的参数。
 *
 * 这里只负责把作用域里的 spec 取出来 —— 材质与深浅分档都在 `rememberKOiLGlassMaterial`
 * 里按 `puredThinGlass(isDark)` 决定（含动态取色时第三层换 `surfaceContainerHigh @ 60%`），
 * 不再在这里改色层，避免两处同时决定同一件事。
 */
@Composable
fun rememberEffectiveGlassSpec(): KOiLGlassSpec = LocalKOiLGlassSpec.current
