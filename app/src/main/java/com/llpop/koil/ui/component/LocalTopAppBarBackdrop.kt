package com.llpop.koil.ui.component

import androidx.compose.runtime.compositionLocalOf
import top.yukonga.miuix.kmp.blur.Backdrop

/** Backdrop used for top-bar sampling: provided by BlurredBar, read by the top-bar component rather than hard-wired at the call site */
val LocalTopAppBarBackdrop = compositionLocalOf<Backdrop?> { null }
