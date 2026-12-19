package com.llpop.koil.ui.component

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import kotlinx.coroutines.delay

/**
 * How long to wait before requesting a scroll after the keyboard settles: the inset keeps changing during the animation,
 * and too early a request positions against a mid-animation state. One value app-wide.
 */
private const val ImeScrollDelayMillis = 240L

/**
 * Scrolls an input field with the keyboard (the single app-wide basis).
 *
 * When the keyboard is visible and [focused] is true, waits 240ms for it to settle, then scrolls the caller's node into the nearest scrollable ancestor's
 * visible area, just enough to reveal it. It deliberately requests **only the caller's node**, not the whole card or sheet panel:
 * in a short viewport (split screen / landscape) the card and the sheet panel are taller than the visible area, so a whole-block request would align the entire block to the top
 * and even tapping the first field would jump; a field-level request moves only what is needed. When focus leaves or the keyboard hides nothing is requested,
 * leaving no residual offset.
 *
 * Usage: `val req = rememberImeFieldScrollRequester(fieldFocused)`, then attach `req` to
 * the field's container (`.bringIntoViewRequester(req)`); `fieldFocused` is still maintained by each field's own
 * `onFocusChanged`, and business logic is unaffected.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun rememberImeFieldScrollRequester(focused: Boolean): BringIntoViewRequester {
    val requester = remember { BringIntoViewRequester() }
    val imeVisible = WindowInsets.isImeVisible
    LaunchedEffect(imeVisible, focused) {
        if (!imeVisible || !focused) return@LaunchedEffect
        delay(ImeScrollDelayMillis)
        requester.bringIntoView()
    }
    return requester
}
