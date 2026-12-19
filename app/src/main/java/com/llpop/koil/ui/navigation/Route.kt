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
    /** The oil-price library's "diagnostics and sync": source detail + recent sync runs + test / verify actions */
    data object PriceDbDiagnostics : Route
    data object About : Route
    data object More : Route
}

/** Secondary page carried by the settings right column: on the right stack in the wide two-column layout, pushed full-page in single column. */
val Route.isSettingsPaneRoute: Boolean
    get() = this is Route.PriceDbDiagnostics ||
        this is Route.About || this is Route.More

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
    Route.More -> MORE_KEY
    Route.PriceDbDiagnostics -> PRICE_DB_KEY
    is Route.MonthDetail -> MONTH_PREFIX + monthKey
}

/**
 * Inverse of [toPersistenceKey]. An unknown or truncated value degrades to [Route.Main] instead of throwing:
 * a lost route must never crash the restored stack.
 */
fun routeFromPersistenceKey(value: String): Route = when {
    value == ABOUT_KEY -> Route.About
    value == MORE_KEY -> Route.More
    value == PRICE_DB_KEY -> Route.PriceDbDiagnostics
    value.length > MONTH_PREFIX.length && value.startsWith(MONTH_PREFIX) ->
        Route.MonthDetail(value.removePrefix(MONTH_PREFIX))
    else -> Route.Main
}

private const val MAIN_KEY = "main"
private const val ABOUT_KEY = "about"
private const val MORE_KEY = "settings-more"
private const val PRICE_DB_KEY = "price-db-diagnostics"
private const val MONTH_PREFIX = "month:"
