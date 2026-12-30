package com.llpop.koil.ui.component

import android.animation.ValueAnimator
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.llpop.koil.ui.component.blur.LocalBlurEnabled
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassDropdownPopup
import top.yukonga.miuix.kmp.glass.GlassPopupDefaults
import top.yukonga.miuix.kmp.glass.GlassPopupAnchor
import top.yukonga.miuix.kmp.glass.GlassPopupSizing
import top.yukonga.miuix.kmp.utils.MiuixPopupUtils.Companion.PopupLayout

/**
 * The mount layer for the official glass dropdown: mounts `GlassDropdownPopup` on the root Scaffold's full-screen layer.
 *
 * Exactly the same path as inside the official `GlassDropdownPreference`:
 * `PopupLayout(renderInRootScaffold = true)` → full-screen `Box` → `GlassDropdownPopup`.
 * so the panel can cover a glass dialog without being clipped by its corners; the panel's positioning (by anchorBounds/anchor),
 * expand/collapse animation, blur and outside-tap dismissal are all done by the official component, and this only handles mount and unmount timing.
 *
 * When [anchor] is given the official `rememberGlassPopupAnchor()` and the value text is tagged with `glassPopupAnchorValue`,
 * the panel expands from the value text instead (hugging it horizontally, spreading down from it vertically), the value fades during expansion,
 * exactly the same behaviour as the official `GlassDropdownPreference` (the settings dropdown).
 */
@Composable
fun GlassPopupOverlay(
    show: Boolean,
    anchorBounds: Rect,
    backdrop: Backdrop?,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    anchor: GlassPopupAnchor? = null,
    maxHeight: Dp = 360.dp,
    minWidth: Dp = 200.dp,
    // Passing null uses the official default content padding; a case like a calendar that swallows gestures across the whole block passes 0,
    // adding its own padding so the ring at the panel edge can no longer be dragged by the official verticalScroll
    contentPadding: androidx.compose.foundation.layout.PaddingValues? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val mounted: MutableState<Boolean> = remember { mutableStateOf(false) }
    LaunchedEffect(show) {
        if (show) {
            mounted.value = true
        } else if (mounted.value) {
            // Unmount the host only after the official collapse animation finishes (the panel's own exit is about 150ms, allowed 260ms).
            // The scale is read on the spot: when accessibility / developer options slow animations down the official animation is not truncated,
            // and at 0 (animations off) it unmounts immediately rather than hanging an extra empty layer.
            val animatorScale = ValueAnimator.getDurationScale().coerceAtLeast(0f)
            delay((260L * animatorScale).toLong())
            mounted.value = false
        }
    }
    if (!mounted.value) return
    // The same basis as sheets and dialogs: with glass off no sampling layer is emitted, and the official GlassDropdownPopup falls back by
    // backdrop == null to its own opaque background, avoiding "switch off but the dropdown is still blurred".
    val effectiveBackdrop = if (LocalBlurEnabled.current) backdrop else null
    PopupLayout(
        visible = mounted,
        enterTransition = EnterTransition.None,
        exitTransition = ExitTransition.None,
        enableWindowDim = false,
        enableBackHandler = false,
        // Official semantics: block only while shown, release as soon as the exit animation starts.
        enableTouchBlocking = show,
        renderInRootScaffold = true,
    ) {
        Box(Modifier.fillMaxSize()) {
            GlassDropdownPopup(
                show = show,
                onDismissRequest = onDismissRequest,
                anchorBounds = anchorBounds,
                anchor = anchor,
                backdrop = effectiveBackdrop,
                modifier = modifier,
                sizing = GlassPopupSizing(
                    minWidth = minWidth,
                    maxHeight = maxHeight,
                ),
                contentPadding = contentPadding
                    ?: androidx.compose.foundation.layout.PaddingValues(
                        vertical = GlassPopupDefaults.ContentPaddingVertical,
                    ),
                content = content,
            )
        }
    }
}
