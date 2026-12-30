package com.llpop.koil

import com.llpop.koil.ui.navigation.Route
import com.llpop.koil.ui.navigation.isSettingsPaneRoute
import com.llpop.koil.ui.navigation.routeFromPersistenceKey
import com.llpop.koil.ui.navigation.toPersistenceKey
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The back stack is restored through persistence keys after an Activity recreation, so every route has to survive
 * the round trip: a page that fails here would silently collapse to the four-tab root on a language switch.
 */
class RoutePersistenceTest {

    @Test
    fun `every route round trips through its persistence key`() {
        val routes: List<Route> = listOf(
            Route.Main,
            Route.About,
            Route.GeneralSettings,
            Route.PriceAdjustRecords,
            Route.MonthDetail("1998-05"),
            Route.CaptureAssist,
        )
        routes.forEach { route ->
            assertEquals(route, routeFromPersistenceKey(route.toPersistenceKey()))
        }
    }

    @Test
    fun `month detail keeps its month key`() {
        assertEquals(Route.MonthDetail("1997-11"), routeFromPersistenceKey("month:1997-11"))
    }

    @Test
    fun `unknown or truncated keys degrade to main`() {
        assertEquals(Route.Main, routeFromPersistenceKey(""))
        assertEquals(Route.Main, routeFromPersistenceKey("month:"))
        assertEquals(Route.Main, routeFromPersistenceKey("legacy-route"))
    }

    @Test
    fun `settings pane routes stay recognisable`() {
        listOf(Route.GeneralSettings, Route.About, Route.PriceAdjustRecords).forEach { route ->
            // No cast needed: routeFromPersistenceKey already returns Route, and the cast hid that from the compiler's view
            assertEquals(true, routeFromPersistenceKey(route.toPersistenceKey()).isSettingsPaneRoute)
        }
    }
}
