package com.llpop.koil.ui.navigation

import top.yukonga.miuix.kmp.nav.core.NavKey

/**
 * App routes. Main stays at the bottom of the stack (its three tabs are carried by a Pager inside it),
 * secondary pages are pushed as entries, and transitions and interactive edge-swipe back go to the navigation layer.
 */
sealed interface Route : NavKey {
    data object Main : Route

    /**
     * The fuelling spend detail for one month. [monthKey] is always `yyyy-MM` (the same basis as the first 7 characters of a record date).
     *
     * Three entry points land on the same page: the home current / previous month spend row, the data page's monthly index row, and the monthly report notification on the 1st.
     */
    data class MonthDetail(val monthKey: String) : Route
    /** The price-adjustment records for one province and year: the library card's record capsule and the settings page's library row both land here */
    data object PriceAdjustRecords : Route
    data object About : Route
    /** General settings: appearance, language, the floating bar, blur, gestures */
    data object GeneralSettings : Route
    /**
     * Capture assist (camera + recognition). A real entry rather than an overlay, so it enters and leaves with the
     * same push/pop transition and edge-swipe back as every other secondary page instead of appearing in one frame.
     */
    data object CaptureAssist : Route
}

/** Secondary page carried by the settings right column: on the right stack in the wide two-column layout, pushed full-page in single column. */
val Route.isSettingsPaneRoute: Boolean
    get() = this is Route.PriceAdjustRecords ||
        this is Route.About || this is Route.GeneralSettings

/**
 * Persistence key of a route, used when the back stack is saved through `rememberSaveable`.
 *
 * Every route must round-trip through [routeFromPersistenceKey]: the stack is restored after any Activity recreation
 * (locale switch, font scaling, process death), and a pushed page that cannot be expressed here would silently collapse
 * back to the settings list -- exactly the "language switch kicks the user out of a secondary page" symptom.
 */
fun Route.toPersistenceKey(): String = when (this) {
    Route.Main -> MAIN_KEY
    Route.About -> ABOUT_KEY
    Route.GeneralSettings -> GENERAL_SETTINGS_KEY
    Route.PriceAdjustRecords -> PRICE_ADJUST_RECORDS_KEY
    Route.CaptureAssist -> CAPTURE_ASSIST_KEY
    is Route.MonthDetail -> MONTH_PREFIX + monthKey
}

/**
 * Inverse of [toPersistenceKey]. An unknown or truncated value degrades to [Route.Main] instead of throwing:
 * a lost route must never crash the restored stack.
 */
fun routeFromPersistenceKey(value: String): Route = when {
    value == ABOUT_KEY -> Route.About
    value == GENERAL_SETTINGS_KEY -> Route.GeneralSettings
    value == PRICE_ADJUST_RECORDS_KEY -> Route.PriceAdjustRecords
    value == CAPTURE_ASSIST_KEY -> Route.CaptureAssist
    value.length > MONTH_PREFIX.length && value.startsWith(MONTH_PREFIX) ->
        Route.MonthDetail(value.removePrefix(MONTH_PREFIX))
    else -> Route.Main
}

private const val MAIN_KEY = "main"
private const val ABOUT_KEY = "about"
private const val GENERAL_SETTINGS_KEY = "general-settings"
private const val PRICE_ADJUST_RECORDS_KEY = "price-adjust-records"
private const val CAPTURE_ASSIST_KEY = "capture-assist"
private const val MONTH_PREFIX = "month:"
