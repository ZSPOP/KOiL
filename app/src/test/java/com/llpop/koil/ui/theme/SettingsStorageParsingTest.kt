package com.llpop.koil.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Parsing of the new settings' stored values: a dirty value must fall back to the default, neither throwing nor treating an illegal value as a legal level.
 * These two key groups were added later and had no test coverage before.
 */
class SettingsStorageParsingTest {

    @Test
    fun floatingBottomBarStyle_acceptsStoredValues() {
        assertEquals(FloatingBottomBarStyle.IosLike, FloatingBottomBarStyle.fromStorage("ios_like"))
        assertEquals(FloatingBottomBarStyle.Miuix, FloatingBottomBarStyle.fromStorage("miuix"))
    }

    @Test
    fun floatingBottomBarStyle_fallsBackToMiuix_onDirtyValues() {
        assertEquals(FloatingBottomBarStyle.Miuix, FloatingBottomBarStyle.fromStorage(""))
        assertEquals(FloatingBottomBarStyle.Miuix, FloatingBottomBarStyle.fromStorage("IOS_LIKE"))
        assertEquals(FloatingBottomBarStyle.Miuix, FloatingBottomBarStyle.fromStorage("  ios_like  "))
        assertEquals(FloatingBottomBarStyle.Miuix, FloatingBottomBarStyle.fromStorage("floating"))
    }

    @Test
    fun pagerGestureMode_acceptsStoredValues() {
        assertEquals(PagerGestureMode.CrossAxis, PagerGestureMode.fromStorage("cross_axis"))
        assertEquals(PagerGestureMode.Native, PagerGestureMode.fromStorage("native"))
    }

    @Test
    fun pagerGestureMode_fallsBackToCrossAxis_onDirtyValues() {
        assertEquals(PagerGestureMode.CrossAxis, PagerGestureMode.fromStorage(""))
        assertEquals(PagerGestureMode.CrossAxis, PagerGestureMode.fromStorage("CROSS_AXIS"))
        assertEquals(PagerGestureMode.CrossAxis, PagerGestureMode.fromStorage("cross axis"))
        assertEquals(PagerGestureMode.CrossAxis, PagerGestureMode.fromStorage("swipe"))
    }

    @Test
    fun storageValues_areStable() {
        // the stored value is a persistence contract, so renaming would silently reset existing users' settings
        assertEquals("ios_like", FloatingBottomBarStyle.IosLike.storageValue)
        assertEquals("miuix", FloatingBottomBarStyle.Miuix.storageValue)
        assertEquals("cross_axis", PagerGestureMode.CrossAxis.storageValue)
        assertEquals("native", PagerGestureMode.Native.storageValue)
    }
}
