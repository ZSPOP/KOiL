package com.llpop.koil.ui.component

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import top.yukonga.miuix.kmp.blur.Backdrop

/**
 * 浮层宿主（弹层 / 弹窗）的公共件，一次算完、三处共用。
 *
 * [backdrop] 是合成好的采样源，必须在**调用点**（页面树）取再重新下发 —— 浮层正文跑在根宿主里，
 * 那里读 `LocalPageBackdrop` 是 null。[OverlayHostSurface] 负责下发采样/玻璃相关的
 * CompositionLocal，并挂「点正文空白收键盘」。
 *
 * 浮层内部再开的浮层（下拉、日历）走 `rememberOverlayBackdrop` 的「已在浮层内」分支，复用
 * [backdrop]（覆盖整窗口的合成层）。面板自身不再单独录一层：rc03 采样是整块贴图，面板越出被采层
 * 会被整张裁空，只有全窗口覆盖的合成层不会漏。
 *
 * 这些判断原先在 `KOiLFormSheet` / `KOiLListSheet` / `KOiLGlassDialog` 各抄一份、三份必须同步改，
 * 漏一处就是可复现的缺陷；集中到这里只剩一份。
 */
@Immutable
internal class OverlayHost(
    val backdrop: Backdrop?,
) {
    /** 浮层是玻璃面（模糊开着且取到了采样源），内部提示条/分割线据此挑色 */
    val onGlass: Boolean get() = backdrop != null
}

/** 取浮层的采样源，语义见 [OverlayHost]。 */
@Composable
internal fun rememberOverlayHost(contentAlpha: Float): OverlayHost {
    // 必须在调用点取：正文的 lambda 在根宿主里组合，那一层读不到页面 backdrop
    val backdrop = rememberOverlayBackdrop(contentAlpha)
    return remember(backdrop) { OverlayHost(backdrop) }
}

/**
 * 浮层正文的公共容器：下发四个采样/玻璃相关的 local，并挂「点正文空白处收起键盘」。
 *
 * [modifier] 放调用方自己的布局（宽度、inset、封顶、滚动），这里只追加手势那一层，
 * 保证「点击收键盘」永远在最外层能收到整块面板的空白点击。
 */
@Composable
internal fun OverlayHostSurface(
    host: OverlayHost,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val focusManager = LocalFocusManager.current
    CompositionLocalProvider(
        // 浮层正文里再开浮层（下拉、日历）要拿到同一份页面采样源
        LocalPageBackdrop provides host.backdrop,
        LocalOverlayBackdropApplied provides host.onGlass,
        LocalOnGlassSurface provides host.onGlass,
        // 浮层（下拉/日历）改采弹层当下那份「页面 + 底色」合成层，不再采弹层自身录制层。
        // 采样是整块一张贴图：只要面板有一截越出被采层，整张就空了（面板全透明只剩描边）。
        // 合成层覆盖整个窗口，面板开多大、往哪弹都不会空；定位/高度/动画仍全由官方组件决定。
    ) {
        Column(
            modifier = modifier
                .pointerInput(Unit) { detectTapGestures(onTap = { focusManager.clearFocus() }) },
            content = content,
        )
    }
}
