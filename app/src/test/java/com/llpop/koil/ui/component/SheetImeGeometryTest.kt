package com.llpop.koil.ui.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Boundary regression for overlay keyboard geometry: these cases match four bad shapes seen on real devices —
 * a bounce-back on keyboard dismissal, a jump to the top on show, the sheet covering the keyboard when the keyboard takes half the screen, and a one-size-fits-all keyboard gap.
 *
 * All sizes are in px, converted for a 1080p portrait screen (window height 2400px, status bar 120px, navigation bar 66px).
 */
class SheetImeGeometryTest {

    private val windowPx = 2400
    private val topInsetPx = 120
    private val navBottomPx = 66
    private val topGapPx = 48 // 16dp @3x
    private val idleExtraPx = 48
    private val imeGapPx = 36 // 12dp @3x
    private val minContentPx = 600 // 200dp @3x
    private val keyboardPx = 1000

    private fun geometry(
        imePx: Int,
        imeVisible: Boolean = imePx > 0,
        maxImePx: Int = keyboardPx,
        windowPx: Int = this.windowPx,
        maxHeightPx: Int = Int.MAX_VALUE,
    ) = sheetImeGeometry(
        imePx = imePx,
        imeVisible = imeVisible,
        maxImePx = maxImePx,
        windowPx = windowPx,
        topInsetPx = topInsetPx,
        navBottomPx = navBottomPx,
        imeGapPx = imeGapPx,
        idleExtraPx = idleExtraPx,
        minContentPx = minContentPx,
        topGapPx = topGapPx,
        maxHeightPx = maxHeightPx,
    )

    @Test
    fun `keyboard fully shown caps content above keyboard`() {
        val g = geometry(imePx = keyboardPx)
        // 2400 - 1000 - 120 - 48 - 36
        assertEquals(1196, g.contentCapPx)
        assertEquals(36, g.bottomSpacePx)
    }

    @Test
    fun `keyboard hidden keeps bottom space at nav plus extra`() {
        val g = geometry(imePx = 0)
        assertEquals(Int.MAX_VALUE, g.contentCapPx)
        assertEquals(navBottomPx + idleExtraPx, g.bottomSpacePx)
    }

    @Test
    fun `ime zero while still visible must not bounce back`() {
        // dismissal tail: ime is zero while isImeVisible stays true, which must count as dismissed,
        // otherwise one frame is computed with the keyboard gap and the next jumps back (a drop then a pop)
        val g = geometry(imePx = 0, imeVisible = true, maxImePx = keyboardPx)
        assertEquals(navBottomPx + idleExtraPx, g.bottomSpacePx)
        assertEquals(Int.MAX_VALUE, g.contentCapPx)
    }

    @Test
    fun `bottom space interpolates with keyboard progress`() {
        val half = geometry(imePx = keyboardPx / 2)
        // the gap takes half between 36 and 114
        assertEquals(75, half.bottomSpacePx)
        assertTrue(half.contentCapPx > geometry(imePx = keyboardPx).contentCapPx)
    }

    @Test
    fun `cap never exceeds keyboard top on small landscape`() {
        // the keyboard takes over half the screen: the visible area drops below 200dp, and the lower bound must not push the sheet back to 200dp over the keyboard
        val smallWindow = 1200
        val g = geometry(imePx = 700, windowPx = smallWindow, maxImePx = 700)
        // 1200 - 700 - 120 - 48 - 36 = 296
        assertEquals(296, g.contentCapPx)
        assertTrue(g.contentCapPx < minContentPx)
    }

    @Test
    fun `cap keeps minimum when there is room`() {
        // the keyboard is short and the visible area far above 200dp, so the lower bound does not apply and the geometry follows the visible area
        val g = geometry(imePx = 200, maxImePx = 200)
        // 2400 - 200 - 120 - 48 - 36 = 1996
        assertEquals(1996, g.contentCapPx)
    }

    @Test
    fun `unmeasurable keyboard falls back to ratio estimate once`() {
        // the device never reported a non-zero ime: visible means the keyboard is fully out, estimated at 0.45 of the screen height, so at least it does not jump to the top
        val g = geometry(imePx = 0, imeVisible = true, maxImePx = 0)
        val estimated = (windowPx * SheetImeFallbackRatio).toInt()
        assertEquals(36, g.bottomSpacePx)
        assertEquals(windowPx - estimated - topInsetPx - topGapPx - 36, g.contentCapPx)
    }

    @Test
    fun `progress clamps between zero and one`() {
        assertEquals(0f, keyboardProgressPx(imePx = 0, imeVisible = false, maxImePx = 0, windowPx = 2400))
        assertEquals(1f, keyboardProgressPx(imePx = 2000, imeVisible = true, maxImePx = 1000, windowPx = 2400))
    }
}
