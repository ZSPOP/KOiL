package com.llpop.koil.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.layout.DialogDefaults
import com.llpop.koil.ui.component.effect.rememberEffectiveGlassSpec
import com.llpop.koil.ui.component.effect.rememberKOiLGlassEdgeStrokeStatic
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme

/**
 * KOiL 玻璃弹窗：直接委托官方 [GlassDialog]。
 *
 * 由 Scaffold 的弹层宿主托管（同窗口内渲染），backdrop 取页面 backdrop，
 * 因此能采到页面内容做真模糊、支持预测性返回与点外部关闭；不再自建系统 Dialog 窗口。
 *
 * 参数与历史调用点保持同一签名：contentPadding → insideMargin、maxHeight + scrollable
 * 由内容列自行消费，widthFraction 换算成 maxWidth。
 */
@Composable
fun KOiLGlassDialog(
    show: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    summary: String? = null,
    // 默认取官方 DialogDefaults.insideMargin（24dp）：弹窗内距只在这一处定，调用点不再各传各的，
    // 全站弹窗的上下左右白由同一个数决定
    contentPadding: Dp = 24.dp,
    /**
     * 面板内边距直接按四边给，优先于 [contentPadding]。
     * 横向给 0 时内容列贴到面板边，行节点的按下高亮就能横向铺满，四个角由面板自己的
     * squircle 裁切；纵向仍留出上下白。弹窗类面板按这个口径传 [DpSize]。
     */
    insideMargin: DpSize? = null,
    scrollable: Boolean = false,
    maxHeight: Dp? = null,
    widthFraction: Float? = null,
    /**
     * 官方居中形态开关（对应 `GlassDialog.largeScreen`）：
     * - `null`（默认）= 按窗口宽高自动判，手机上永远从底部滑出；
     * - `true` = 强制居中的缩放 + 淡入形态（只在需要"居中卡片"语义时传，不要全站打开）。
     *
     * 注意居中形态的三条官方约束会一起生效：高度上限窗口高 2/3、圆角固定 32dp、
     * 只支持点外部与返回手势关闭（没有下拉关闭）。
     */
    largeScreen: Boolean? = null,
    content: @Composable () -> Unit,
) {
    // 用当前容器宽判宽，而不是 Configuration.screenWidthDp：后者在分屏/折叠屏/宽屏右栏里
    // 报的是整窗宽，会把弹窗按比实际可用空间更大的基准放大。rail 的双栏判定用的是同一口径。
    val containerWidthDp = with(LocalDensity.current) {
        LocalWindowInfo.current.containerSize.width.toDp()
    }
    val maxWidth = if (widthFraction != null) {
        containerWidthDp * widthFraction
    } else {
        DialogDefaults.MaxWidth
    }
    // 同 GlassSheet：采样源（底色层 + 页面层）与弹窗自身层由 [rememberOverlayHost] 统一取，
    // 必须在调用点捕获后重新下发，否则弹窗正文在根宿主里读不到页面 backdrop
    val host = rememberOverlayHost(DialogContentAlpha)
    GlassDialog(
        onDismissRequest = onDismissRequest,
        show = show,
        backdrop = host.backdrop,
        modifier = modifier,
        title = title,
        summary = summary,
        maxWidth = maxWidth,
        // 材质统一从 rememberKOiLGlassOverlayMaterial 取，与底部弹层同一档；
        // 描边同样取全站基准（静态版，避免弹窗内容随设备倾斜重组）
        material = rememberKOiLGlassOverlayMaterial(),
        stroke = rememberKOiLGlassEdgeStrokeStatic(
            isDark = LocalKOiLDarkTheme.current,
            spec = rememberEffectiveGlassSpec(),
        ),
        largeScreen = largeScreen,
        insideMargin = insideMargin ?: DpSize(contentPadding, contentPadding),
    ) {
        // 弹窗自身就是玻璃面：四个 local 与「点内容空白收键盘」由 [OverlayHostSurface] 统一下发，
        // 内部提示条/分割线按「采样底」而不是「实色 surfaceContainer」挑颜色
        OverlayHostSurface(
            host = host,
            // 内容列吃满弹窗可用宽度：官方 demo 的弹窗内容里总有 fillMaxWidth 的元素，
            // 少了它按钮 Row 的 weight 会算不出整宽，按下高亮只能画出被内容裁掉的一截
            modifier = Modifier
                .fillMaxWidth()
                .then(if (maxHeight != null) Modifier.heightIn(max = maxHeight) else Modifier)
                .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier),
        ) {
            content()
        }
    }
}
