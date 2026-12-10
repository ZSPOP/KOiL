package com.llpop.koil.ui.screen.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import com.llpop.koil.R
import com.llpop.koil.ui.component.blur.ColorBlendToken
import com.llpop.koil.ui.component.blur.rememberBlurBackdrop
import com.llpop.koil.ui.component.AdaptiveTopAppBar
import com.llpop.koil.ui.component.BackNavigationIcon
import com.llpop.koil.ui.component.BlurredBar
import com.llpop.koil.ui.component.liquid.rememberCombinedBackdrop
import com.llpop.koil.ui.component.effect.BgEffectBackground
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme

/**
 * 关于页：结构 / 尺寸 / 字号 / 间距 / 动效。
 * 模糊与背景特效组件位于：
 *  - com.llpop.koil.ui.component.blur.{BlurExt, ColorBlendToken}
 *  - com.llpop.koil.ui.component.effect.{BgEffectBackground ...}
 * 等价件：LocalAppDarkMode → LocalKOiLDarkTheme；
 * horizontalCutoutPadding → Scaffold contentWindowInsets。
 */
@Composable
fun AboutScreen(
    onBack: () -> Unit = {},
    /**
     * 宽屏设置双栏的右栏用法：本页铺在别人的容器里，不能再自己垫 surface 底，
     * 否则右栏会出现一块不透明面板、与左栏和外层壁纸对不上。
     */
    embedded: Boolean = false,
) {
    // 二级页：侧滑 / 系统返回键回到设置页，而不是被 Activity 直接 finish
    val scrollBehavior = MiuixScrollBehavior()
    val lazyListState = rememberLazyListState()

    // 滚动进度是帧率级 State：读点限制在 topBar 与各 graphicsLayer，
    // 组合期以值读取会让整个 AboutContent 每帧重组
    val scrollProgressState = remember {
        computedStateOf {
            when {
                lazyListState.firstVisibleItemIndex > 0 -> 1f

                else -> {
                    val spacer = lazyListState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "logoSpacer" }
                    if (spacer != null && spacer.size > 0) {
                        (lazyListState.firstVisibleItemScrollOffset.toFloat() / spacer.size).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                }
            }
        }
    }
    // 布尔/夹紧后再 derive，等值去重让顶栏只在阈值区间内重组
    val heroCollapsed by remember { computedStateOf { scrollProgressState.value == 1f } }
    val titleAlpha by remember {
        computedStateOf { ((scrollProgressState.value - 0.35f) / 0.65f).coerceIn(0f, 1f) }
    }

    val backdrop = rememberBlurBackdrop()
    // 纹理模糊的开关仍然跟 hero 收起走；标题的渐进模糊由 AdaptiveTopAppBar 内部按模糊开关决定
    val blurActive = backdrop != null && heroCollapsed
    // 顶栏单独录制一层、正文一层；弹层采样两者合并，避免采到自己的宿主或被遮罩
    val barBackdrop = if (backdrop != null) rememberLayerBackdrop() else null
    val overlayBackdrop = if (backdrop != null && barBackdrop != null) {
        rememberCombinedBackdrop(backdrop, barBackdrop)
    } else {
        null
    }

    Scaffold(
        containerColor = if (embedded) Color.Transparent else MiuixTheme.colorScheme.surface,
        topBar = {
            Box(modifier = if (barBackdrop != null) Modifier.layerBackdrop(barBackdrop) else Modifier) {
                // 顶栏底材只承担"收起后才敷纹理"这一半职责，标题的渐进模糊始终由模糊开关控制
                BlurredBar(backdrop = backdrop, blurActive = blurActive) {
                    AdaptiveTopAppBar(
                        title = stringResource(R.string.koil_set_about),
                        // 二级页不折叠大标题，只做「渐显小标题 + 玻璃按钮」的过渡
                        expandable = false,
                        titleColor = colorScheme.onSurface,
                        // 右栏（embedded）里标题常显：本栏不参与整页滚动淡出
                        titleAlpha = { if (embedded) 1f else titleAlpha },
                        defaultWindowInsetsPadding = false,
                        scrollBehavior = scrollBehavior,
                        navigationIcon = { BackNavigationIcon(onClick = onBack) },
                    )
                }
            }
        },
        contentWindowInsets = WindowInsets.systemBars
            .add(WindowInsets.displayCutout)
            // 双栏右栏时起点不在屏幕边缘：横向只取 End 侧，否则左侧刘海安全区
            // 会把这栏的内容再往里推一段（官方对应 LocalHorizontalCutoutSides = End）。
            // 垂直方向的安全区必须保留，否则顶栏会顶进状态栏、内容压到导航条。
            .only(
                if (embedded) WindowInsetsSides.End + WindowInsetsSides.Vertical
                else WindowInsetsSides.Horizontal
            ),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            AboutContent(
                innerPadding = innerPadding,
                scrollBehavior = scrollBehavior,
                lazyListState = lazyListState,
                scrollProgress = { scrollProgressState.value },
                overlayBackdrop = overlayBackdrop,
            )
        }
    }
}

