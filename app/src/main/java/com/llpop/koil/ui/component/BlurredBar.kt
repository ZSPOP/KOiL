package com.llpop.koil.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import top.yukonga.miuix.kmp.blur.Backdrop
import com.llpop.koil.ui.component.blur.rememberBlurEnabled

/**
 * Top-bar blur wrapper: the glass feel comes from the top-bar component's own progressive blur; this only passes the backdrop to the bar's children.
 * When blur is unavailable (switch off / SDK<33 / no RuntimeShader) the backdrop is null and it degrades to plain content.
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
