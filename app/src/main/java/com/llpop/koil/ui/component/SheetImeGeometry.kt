package com.llpop.koil.ui.component

import kotlin.math.roundToInt

/**
 * The two sheet dimensions that move with the keyboard (px): content cap and bottom clearance.
 *
 * Split into pure functions so the boundaries can be pinned in unit tests — once this geometry regresses it shows up as
 * "the sheet bounces when the keyboard hides" or "it slams into the top when it opens", problems only a real device reveals.
 */
internal data class SheetImeGeometry(
    val contentCapPx: Int,
    val bottomSpacePx: Int,
)

/** Ratio of screen height used to estimate the keyboard height when the ime inset is unreadable; only for devices that never reported a non-zero ime */
internal const val SheetImeFallbackRatio = 0.45f

/**
 * Keyboard progress: 0 = fully down, 1 = fully up.
 *
 * `imePx` back at zero counts as the keyboard down, ignoring `imeVisible` — on the last frame before dismissal `ime` is already zero while
 * `imeVisible` is still `true`, and counting that as "keyboard still up" flips back on the next frame, making the panel "retract first, then pop up a little".
 * Only anomalous devices that never report a non-zero ime fall back to the visibility boolean.
 */
internal fun keyboardProgressPx(
    imePx: Int,
    imeVisible: Boolean,
    maxImePx: Int,
    windowPx: Int,
): Float {
    val denominator = if (maxImePx > 0) maxImePx else (windowPx * SheetImeFallbackRatio).toInt()
    return when {
        imePx > 0 -> (imePx.toFloat() / denominator).coerceIn(0f, 1f)
        imeVisible && maxImePx == 0 -> 1f
        else -> 0f
    }
}

/**
 * Content cap and bottom clearance in the keyboard state, computed continuously from the ime's real progress (called throughout the measure phase).
 *
 * - The cap is limited by "window height − status bar − keyboard − top clearance − bottom clearance", and as the keyboard height changes per frame the cap opens and closes per frame too.
 * - The bottom clearance interpolates linearly between "keyboard fully up = [imeGapPx]" and "keyboard fully down = navigation bar + [idleExtraPx]".
 * - The floor [minContentPx] only keeps a form from becoming unusably short, **but it must not push the panel out of the visible area**: when the keyboard eats more than half the screen
 *   the "visible area" is itself below 200dp, so forcing 200dp makes the panel rise past the keyboard's top edge and slam into the top again. The floor therefore stays inside the visible area.
 */
internal fun sheetImeGeometry(
    imePx: Int,
    imeVisible: Boolean,
    maxImePx: Int,
    windowPx: Int,
    topInsetPx: Int,
    navBottomPx: Int,
    imeGapPx: Int,
    idleExtraPx: Int,
    minContentPx: Int,
    topGapPx: Int,
    maxHeightPx: Int,
): SheetImeGeometry {
    val progress = keyboardProgressPx(
        imePx = imePx,
        imeVisible = imeVisible,
        maxImePx = maxImePx,
        windowPx = windowPx,
    )
    val idleBottomPx = navBottomPx + idleExtraPx
    // Rounding keeps half-up rounding: truncating toward zero makes clearance systematically 1px small at non-integer progress,
    // which does not match the vc100 build and leaves the last segment of "clearance grows with the keyboard" a pixel short
    val bottomSpacePx = (idleBottomPx + (imeGapPx - idleBottomPx) * progress).roundToInt()

    val keyboardOn = imePx > 0 || (imeVisible && maxImePx == 0)
    if (!keyboardOn) return SheetImeGeometry(contentCapPx = maxHeightPx, bottomSpacePx = bottomSpacePx)

    val imeForCap = if (imePx > 0) imePx else (windowPx * SheetImeFallbackRatio).toInt()
    // The live space between the keyboard's top edge and the status bar; the panel can only grow up to here
    val visiblePx = windowPx - imeForCap - topInsetPx - topGapPx - bottomSpacePx
    val floorPx = if (visiblePx > 0) minOf(minContentPx, visiblePx) else 0
    val capPx = visiblePx
        .coerceAtLeast(floorPx)
        .coerceAtMost(maxHeightPx)
    return SheetImeGeometry(contentCapPx = capPx, bottomSpacePx = bottomSpacePx)
}
