package com.llpop.koil.ui.theme

/**
 * Floating navigation bar style.
 */
enum class FloatingBottomBarStyle(val storageValue: String) {
    /** iOS liquid-glass floating navigation bar (IosLiquidGlassNavigationBar) */
    IosLike("ios_like"),

    /** Miuix capsule floating navigation bar (FloatingNavigationBar) */
    Miuix("miuix");

    companion object {
        fun fromStorage(value: String): FloatingBottomBarStyle =
            entries.firstOrNull { it.storageValue == value } ?: Miuix
    }
}

/**
 * Page-switch gesture. Values map one to one to miuix PagerInterceptionMode:
 * - CrossAxis → PagerInterceptionMode.CrossAxis (cross-axis interception; the main axis is judged before horizontal paging)
 * - Native → PagerInterceptionMode.Native (native Pager gesture)
 */
enum class PagerGestureMode(val storageValue: String) {
    CrossAxis("cross_axis"),
    Native("native");

    companion object {
        fun fromStorage(value: String): PagerGestureMode =
            entries.firstOrNull { it.storageValue == value } ?: CrossAxis
    }
}
