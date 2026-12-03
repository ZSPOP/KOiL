package com.llpop.koil.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import top.yukonga.miuix.kmp.blur.Backdrop
import com.llpop.koil.ui.component.blur.rememberBlurEnabled

/**
 * 顶栏模糊包装：玻璃感由顶栏组件自身的渐进模糊承担，这里只把 backdrop 传给栏内组件。
 * 模糊不可用（开关关闭 / SDK<33 / 无 RuntimeShader）时 backdrop 为空，退化为普通内容。
 */
@Composable
fun BlurredBar(
    backdrop: Backdrop?,
    blurActive: Boolean = rememberBlurEnabled().value,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalTopAppBarBackdrop provides backdrop) {
        Box(modifier = Modifier) {
            content()
        }
    }
}
