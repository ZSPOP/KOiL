package com.llpop.koil.ui.screen.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import top.yukonga.miuix.kmp.basic.Text
import androidx.compose.foundation.layout.width
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurColors
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import com.llpop.koil.ui.theme.KOiLType
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import androidx.compose.ui.text.style.TextOverflow
import com.llpop.koil.ui.component.ACTION_WIDTH_FRACTION
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

@Composable
internal fun BoxScope.AboutHero(
    logoPadding: PaddingValues,
    layoutDirection: androidx.compose.ui.unit.LayoutDirection,
    density: androidx.compose.ui.unit.Density,
    blurEnabled: Boolean,
    backdrop: LayerBackdrop?,
    logoBlend: List<BlendColorEntry>,
    iconProgress: () -> Float,
    /** 胶囊单独一条更早的淡出曲线：卡片碰上来之前必须已经化掉 */
    capsuleProgress: () -> Float,
    /** 胶囊是否仍然组合：淡完之后不再组合，避免留下看不见却能点的幽灵按钮 */
    capsuleVisible: Boolean,
    versionCodeProgress: () -> Float,
    /** hero 整体向上位移的像素（与列表滚动同速）：胶囊因此不会停在原地被卡片穿过 */
    /** logo 下方的版本号文案：`1.1.17`，有新版本时是 `1.1.17 → 1.1.18` */
    versionLabel: String,
    /** 版本号下方的状态文案（正在检查… / 已是最新版本 / 检查失败）：无文案时留空位，胶囊不上下跳 */
    statusLabel: String?,
    /** 状态文案的淡入淡出进度（0f 隐藏 / 1f 全显）：出结论 5 秒后由调用方收掉 */
    statusAlpha: () -> Float,
    /** 状态区距版本号 / 状态区固定高度 / 状态区到胶囊顶 */
    statusGapTop: Dp,
    statusAreaHeight: Dp,
    statusToCapsule: Dp,
    /** 胶囊槽位高度：正好一个胶囊高（52dp），恒定 */
    capsuleSlotHeight: Dp,
    /** 状态行里的下载进度 / 待安装文案：null = 不显示 */
    downloadSlot: StatusSlot?,
    /** 上面那块的 alpha：出现时淡入，取消/失败时淡出 */
    downloadSlotAlpha: () -> Float,
    /** 胶囊与下载进度条：属于 hero 内容，跟着 hero 一起淡出、不上滑 */
    capsule: @Composable () -> Unit,
    /**
     * 当前是否真有胶囊：与 [resolveCapsuleState] 同源（非 Hidden 即有）。
     * 它只决定「要不要组合胶囊」；槽位恒为 [capsuleSlotHeight]（52dp）、与它无关——
     * hero 总高固定，信息卡不因版本状态上下跳。
     */
    hasCapsule: Boolean,
    /** hero 是否仍在可交互区间（滚动未过一半）：只用于决定胶囊要不要继续组合 */
    interactive: Boolean,
    onMeasured: (androidx.compose.ui.unit.Dp) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                top = logoPadding.calculateTopPadding() + 52.dp,
                start = logoPadding.calculateStartPadding(layoutDirection),
                end = logoPadding.calculateEndPadding(layoutDirection),
            )
            .onSizeChanged { size ->
                with(density) { onMeasured(size.height.toDp()) }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = painterResource(R.drawable.koil_logo),
            contentDescription = null,
            colorFilter = if (blurEnabled && backdrop != null) null
            else ColorFilter.tint(colorScheme.onBackground),
            modifier = Modifier
                .padding(top = 8.dp, bottom = 12.dp)
                .width(200.dp)
                .height(68.dp)
                .graphicsLayer {
                    val p = iconProgress()
                    alpha = 1 - p
                    scaleX = 1 - (p * 0.05f)
                    scaleY = 1 - (p * 0.05f)
                }
                .then(
                    if (blurEnabled && backdrop != null) {
                        Modifier.textureBlur(
                            backdrop = backdrop,
                            shape = RectangleShape,
                            blurRadius = 150f,
                            colors = BlurColors(blendColors = logoBlend),
                            contentBlendMode = BlendMode.DstIn,
                            enabled = true,
                        )
                    } else Modifier
                ),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    val p = versionCodeProgress()
                    alpha = 1 - p
                    scaleX = 1 - (p * 0.05f)
                    scaleY = 1 - (p * 0.05f)
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                color = colorScheme.onSurfaceVariantSummary,
                text = versionLabel,
                fontSize = KOiLType.BodyLarge,
                textAlign = TextAlign.Center,
            )
            // 状态区高度固定：三种文案（正在检查… / 已是最新版本 / 检查失败）与无文案时都占同一份高度，
            // 结论换来换去胶囊不会上下跳。文案本身靠 alpha 淡入淡出，不走「有就撑开、没有就塌陷」。
            // 下载进度占用同一格：下载时这行换成长条 + 一行百分比，高度仍封在 26dp 里。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    // 状态行按最小高度占位：三种文案在 1.0 倍下等高、胶囊不跳；
                    // 字号放大后允许撑高（hero 高度是量出来的，列表占位会跟着重算）
                    .heightIn(min = statusAreaHeight),
                contentAlignment = Alignment.Center,
            ) {
                val slot = downloadSlot
                if (slot is StatusSlot.Progress) {
                    DownloadProgressLine(
                        progress = slot.sample,
                        alpha = downloadSlotAlpha,
                        // 状态区 26dp 里给文案留的 6dp 上间距，进度块只用 2dp：
                        // 4dp 条 + 3dp 间隔 + 一行 11sp 文本 ≈ 23dp，加起来仍 ≤ 26dp，hero 不长高
                        modifier = Modifier.padding(top = 2.dp),
                    )
                } else if (slot is StatusSlot.Ready) {
                    // 待安装：只有一个结论，没有条。与「已是最新版本」用同一档字号，换词不换版式
                    Text(
                        color = colorScheme.onSurfaceVariantSummary,
                        text = slot.sizeMb?.let {
                            stringResource(R.string.koil_about_package_ready, it)
                        } ?: stringResource(R.string.koil_about_package_ready_plain),
                        fontSize = KOiLType.BodyLarge,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(top = statusGapTop)
                            .graphicsLayer { alpha = downloadSlotAlpha() },
                    )
                } else if (statusLabel != null) {
                    Text(
                        color = colorScheme.onSurfaceVariantSummary,
                        text = statusLabel,
                        fontSize = KOiLType.BodyLarge,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .padding(top = statusGapTop)
                            .graphicsLayer { alpha = statusAlpha() },
                    )
                }
            }
        }
        // 状态区到胶囊顶：胶囊属于 hero，只淡出不位移
        Spacer(Modifier.height(statusToCapsule))
        // 槽位恒为一个胶囊高（52dp），内容在槽位里居中。无论有没有新版、是否正在下载、是否滚动，
        // 槽位都是同一个高度——hero 总高不跳，信息卡不上下移动。
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(capsuleSlotHeight)
                // 胶囊只淡出、不位移：曲线比 logo 更早（卡片碰上来之前就已化掉），
                // 否则它就是一粒悬在信息卡上方的胶囊。
                .graphicsLayer { alpha = 1f - capsuleProgress() },
            contentAlignment = Alignment.Center,
        ) {
            if (hasCapsule && interactive && capsuleVisible) {
                capsule()
            } else {
                // interactive == false 时不组合胶囊：alpha 已经到 0，留着会变成看不见却能点的幽灵按钮，
                // 挡住滑上来的卡片。
                // 这里的 Spacer 不决定槽位高度（高度由外层 height(capsuleSlotHeight) 定死），
                // 只是标记「这里原本要放胶囊」，同时让居中逻辑在空档期也有内容可居中。
                Spacer(Modifier.height(52.dp))
            }
        }
    }
}

/**
 * 状态行里那格下载进度的一次采样。
 *
 * - [percent] < 0：服务端没给 `Content-Length`，分母未知 → 条走不确定态动画、文字只报已下载量
 * - [finished]：下载已结束、这块正在「定格 100%」收尾（此时条一定填满）
 */
/** 状态行这一格要显示什么：下载中（含刚下完的那一下）/ 待安装结论 / 不显示（null） */
internal sealed interface StatusSlot {
    data class Progress(val sample: DownloadSample) : StatusSlot
    data class Ready(val sizeMb: String?) : StatusSlot
}

internal data class DownloadSample(
    val percent: Int,
    val received: Long,
    val total: Long,
    val finished: Boolean,
) {
    val fraction: Float? get() = if (percent >= 0) percent / 100f else null
    fun receivedMb(): String = "%.1f".format(java.util.Locale.ROOT, received / 1048576f)
    fun totalMb(): String = "%.1f".format(java.util.Locale.ROOT, total / 1048576f)
}

/**
 * 状态行里的下载进度：上面一条细进度条（与胶囊同宽），下面一行百分比。
 *
 * 宽度直接复用 [ACTION_WIDTH_FRACTION]：和下方胶囊同一个比例，视觉上是一条竖直对齐的轴；
 * 两处各写一个 0.63f 迟早会漂。文字单独占一行（不并排）——并排时条只能缩到很窄，进度感就没了。
 */
@Composable
internal fun DownloadProgressLine(
    progress: DownloadSample,
    alpha: () -> Float,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { this.alpha = alpha() },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 目标值：正常进度用它、收尾定格给 1f；拿不到总大小（fraction == null）时不画确定进度，
        // 交给组件跑不确定态动画
        val target = if (progress.finished) 1f else progress.fraction
        val animated by animateFloatAsState(
            targetValue = target ?: 0f,
            animationSpec = tween(220),
            label = "downloadFraction",
        )
        LinearProgressIndicator(
            progress = if (target == null) null else animated,
            height = 4.dp,
            modifier = Modifier.fillMaxWidth(ACTION_WIDTH_FRACTION),
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = if (progress.finished) {
                // 收尾：有总大小就报满格；没有总大小（percent < 0）就维持「已下载 x MB」
                if (progress.percent >= 0) stringResource(
                    R.string.koil_about_percent_with_size,
                    100,
                    "%.1f".format(java.util.Locale.ROOT, progress.total / 1048576f),
                    "%.1f".format(java.util.Locale.ROOT, progress.total / 1048576f),
                ) else stringResource(R.string.koil_about_downloaded, progress.receivedMb())
            } else if (progress.percent >= 0) stringResource(
                R.string.koil_about_percent_with_size,
                progress.percent,
                progress.receivedMb(),
                progress.totalMb(),
            ) else stringResource(R.string.koil_about_downloaded, progress.receivedMb()),
            fontSize = KOiLType.CaptionLarge,
            color = colorScheme.onSurfaceVariantSummary,
            textAlign = TextAlign.Center,
            maxLines = 1,
            // 大字号下这一行放不下时省略号收尾，别把字形硬切一半（也保证不因换行撑高状态区）
            overflow = TextOverflow.Ellipsis,
        )
    }
}
