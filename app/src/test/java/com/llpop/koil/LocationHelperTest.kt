package com.llpop.koil

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.location.LocationHelper
import com.llpop.koil.data.location.normalizeProvinceName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The gate and the name mapping of the location helper (audit item A3).
 *
 * Only the two decision points are pinned here, never a real fix or a real request:
 * - [LocationHelper.hasPermission] decides whether the GPS branch runs at all; reading "no permission" as "has permission"
 *   leaves a background location call in the log and the province silently stays empty;
 * - [normalizeProvinceName] turns the geocoder's admin name into the stored code. A wrong value here is written into the
 *   record and later used as a lookup key, so it cannot be repaired by fixing the display.
 *
 * The IP fallback is deliberately not exercised: it goes through the network and a 30-minute throttle, and a unit test
 * that depends on a public endpoint is a flaky test. What is worth pinning there (the throttle, the intranet sentinel) is
 * covered by the function under test being unreachable without a location manager, not by a live call.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class LocationHelperTest {

    private val application: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun `without any location permission the helper reports no access`() {
        val helper = LocationHelper(ApplicationProvider.getApplicationContext<Context>())
        assertFalse(helper.hasPermission())
    }

    @Test
    fun `fine location is enough`() {
        shadowOf(application).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val helper = LocationHelper(ApplicationProvider.getApplicationContext<Context>())
        assertTrue(helper.hasPermission())
    }

    @Test
    fun `coarse location alone is also enough`() {
        // The province only needs a city-level fix, and Android 12+ users often grant only the approximate one;
        // requiring FINE here would silently disable the whole feature for them
        shadowOf(application).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        val helper = LocationHelper(ApplicationProvider.getApplicationContext<Context>())
        assertTrue(helper.hasPermission())
    }

    @Test
    fun `a plain province short name maps to its code`() {
        assertEquals("GD", normalizeProvinceName("\u5E7F\u4E1C"))
        assertEquals("BJ", normalizeProvinceName("\u5317\u4EAC"))
    }

    @Test
    fun `the geocoder's suffixed admin names map to the same codes`() {
        assertEquals("GD", normalizeProvinceName("\u5E7F\u4E1C\u7701"))
        assertEquals("BJ", normalizeProvinceName("\u5317\u4EAC\u5E02"))
        assertEquals("HL", normalizeProvinceName("\u9ED1\u9F99\u6C5F\u7701"))
    }

    @Test
    fun `autonomous regions strip their full suffix, not just the generic one`() {
        // The longer suffix has to win: stripping only "\u81EA\u6CBB\u533A" from "\u5E7F\u897F\u58EE\u65CF\u81EA\u6CBB\u533A"
        // leaves "\u5E7F\u897F\u58EE\u65CF", which matches no province at all
        assertEquals("GX", normalizeProvinceName("\u5E7F\u897F\u58EE\u65CF\u81EA\u6CBB\u533A"))
        assertEquals("NX", normalizeProvinceName("\u5B81\u590F\u56DE\u65CF\u81EA\u6CBB\u533A"))
        assertEquals("XJ", normalizeProvinceName("\u65B0\u7586\u7EF4\u543E\u5C14\u81EA\u6CBB\u533A"))
        assertEquals("NM", normalizeProvinceName("\u5185\u8499\u53E4\u81EA\u6CBB\u533A"))
        assertEquals("XZ", normalizeProvinceName("\u897F\u85CF\u81EA\u6CBB\u533A"))
    }

    @Test
    fun `a region outside the supported table maps to null instead of a guessed code`() {
        // HK / Macao / Taiwan are not in the price table: falling back to some code would query the wrong province
        assertNull(normalizeProvinceName("\u9999\u6E2F\u7279\u522B\u884C\u653F\u533A"))
        assertNull(normalizeProvinceName("\u53F0\u6E7E\u7701"))
        assertNull(normalizeProvinceName("\u67E5\u65E0\u6B64\u7701"))
    }

    @Test
    fun `surrounding whitespace and an already-coded value both pass through`() {
        assertEquals("GD", normalizeProvinceName("  \u5E7F\u4E1C  "))
        assertEquals("GD", normalizeProvinceName("GD"))
    }

    @Test
    fun `an empty admin name yields null rather than an empty code`() {
        assertNull(normalizeProvinceName(""))
        assertNull(normalizeProvinceName("   "))
    }
}
