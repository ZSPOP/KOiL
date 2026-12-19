package com.llpop.koil.ui.component

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Drag-to-select block: dragging left and right with a finger on the tab row **switches to whichever cell the grey block (the selection) lands on**.
 *
 * Every item on the row is the same width (miuix `TabRow`'s layout rule: fixed `itemSpacing`, items split evenly),
 * so the row width gives each cell's width and converting the finger's x into an index is enough, taking effect continuously while dragging.
 *
 * It consumes no event, so taps and vertical scrolling are unaffected.
 */
@Composable
fun Modifier.swipeToSwitchTab(
    tabCount: Int,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    itemSpacing: Dp = 9.dp,
): Modifier {
    val indexState = rememberUpdatedState(selectedIndex)
    val selectState = rememberUpdatedState(onSelect)
    val countState = rememberUpdatedState(tabCount)
    var rowWidthPx by remember { mutableFloatStateOf(0f) }
    val layoutDirection = LocalLayoutDirection.current
    return this
        .onSizeChanged { rowWidthPx = it.width.toFloat() }
        .pointerInput(layoutDirection) {
            val spacingPx = itemSpacing.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var index = indexState.value
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    val count = countState.value
                    val width = rowWidthPx
                    if (count <= 1 || width <= 0f) continue
                    val tabWidth = (width - spacingPx * (count - 1)) / count
                    if (tabWidth <= 0f) continue
                    // Under RTL the gesture x grows right to left, so it is mirrored into LTR coordinates before the index is computed,
                    // otherwise drag direction and landing point would invert in right-to-left languages such as Arabic/Urdu.
                    val posX = if (layoutDirection == LayoutDirection.Rtl) {
                        width - change.position.x
                    } else {
                        change.position.x
                    }
                    val target = (posX / (tabWidth + spacingPx))
                        .toInt()
                        .coerceIn(0, count - 1)
                    if (target != index) {
                        index = target
                        selectState.value(target)
                    }
                }
            }
        }
}
