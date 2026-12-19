package com.llpop.koil.util

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/** Wide-screen threshold: at or above it the small title is fixed (the large title only expands on phones) */
private val WideScreenMinWidth = 600.dp

/**
 * Root container size (px). It mirrors the injection in the official `App.kt`: the root
 * `BoxWithConstraints(Modifier.fillMaxSize())` takes `constraints.maxWidth/maxHeight` and injects them here,
 * and wide-screen and viewport decisions read it first.
 *
 * `LocalWindowInfo.containerSize` is not used directly because that is the **window** size:
 * in split screen / multi-window, or when the host pads the ComposeView, it is not the actual container,
 * and the wide-screen threshold misjudges in exactly those scenarios.
 */
val LocalContainerSize = staticCompositionLocalOf<IntSize?> { null }

/**
 * Injects [LocalContainerSize] at the screen root and takes over the former root container's duty (background and other modifiers come in via [modifier]).
 * The official code replaces the root Box with `BoxWithConstraints` directly; here it is collected into a wrapper so call sites keep their bracket depth.
 */
@Composable
fun ContainerSizeProvider(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier = modifier) {
        val containerSize = IntSize(constraints.maxWidth, constraints.maxHeight)
        CompositionLocalProvider(LocalContainerSize provides containerSize, content = content)
    }
}

/** Whether the current container is wide (unfolded foldable / tablet / large landscape window) */
@Composable
fun rememberIsWideScreen(): Boolean {
    // Fall back to the window size when the root did not inject, so standalone previews and tests can still compute
    val containerSize = LocalContainerSize.current ?: LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    return with(density) { containerSize.width.toDp() >= WideScreenMinWidth }
}
