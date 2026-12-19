package com.llpop.koil

import com.llpop.koil.data.oil.hasTodayAdjustment
import com.llpop.koil.data.oil.normalizeRegionName
import com.llpop.koil.data.oil.priceUnchanged
import com.llpop.koil.data.oil.shouldReconcileWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Two invisible risks in wiring up the live price source.
 *
 * One, province name mapping: xxapi returns "\u5E7F\u4E1C\u7701 / \u5185\u8499\u53E4\u81EA\u6CBB\u533A / \u65B0\u7586\u7EF4\u543E\u5C14\u81EA\u6CBB\u533A" while the library's primary keys are the province codes (GD / NM / XJ).
 *    A wrong mapping throws nothing and only makes that province never find a price (an empty 4-grid) — so every suffix shape is pinned.
 *
 * Two, the stranded criterion: the root cause of the V1.1.13 production incident was judging stranding by "price difference". The official cut was 645 yuan/tonne at 24:00 on 11-12,
 *    youjia pushed the date to 11-13 while the price stayed 8.91, so "sample 8.91 = library 8.91 → no change → stranded".
 *    The live source's change field exists to plug that hole: with a change, an arbitrarily small price difference is not stranded.
 */
class OilPriceLiveSourceTest {

    // ===== One: source-side region names → the app's province primary keys =====

    @Test
    fun `provinces and municipalities drop their suffix`() {
        assertEquals("GD", normalizeRegionName("\u5E7F\u4E1C\u7701"))
        assertEquals("BJ", normalizeRegionName("\u5317\u4EAC\u5E02"))
        assertEquals("SH", normalizeRegionName("\u4E0A\u6D77\u5E02"))
        assertEquals("HL", normalizeRegionName("\u9ED1\u9F99\u6C5F\u7701"))
        assertEquals("CQ", normalizeRegionName("\u91CD\u5E86\u5E02"))
    }

    @Test
    fun `the five autonomous regions and their suffix shapes`() {
        assertEquals("NM", normalizeRegionName("\u5185\u8499\u53E4\u81EA\u6CBB\u533A"))
        assertEquals("GX", normalizeRegionName("\u5E7F\u897F\u58EE\u65CF\u81EA\u6CBB\u533A"))
        assertEquals("XJ", normalizeRegionName("\u65B0\u7586\u7EF4\u543E\u5C14\u81EA\u6CBB\u533A"))
        assertEquals("NX", normalizeRegionName("\u5B81\u590F\u56DE\u65CF\u81EA\u6CBB\u533A"))
        assertEquals("XZ", normalizeRegionName("\u897F\u85CF\u81EA\u6CBB\u533A"))
    }

    @Test
    fun `Hong Kong, Macao and Taiwan map to no province`() {
        // the 31-province list excludes them: return null rather than the original name, so nothing is written to a province that can never be found
        assertNull(normalizeRegionName("\u9999\u6E2F\u7279\u522B\u884C\u653F\u533A"))
        assertNull(normalizeRegionName("\u6FB3\u95E8\u7279\u522B\u884C\u653F\u533A"))
        assertNull(normalizeRegionName("\u53F0\u6E7E\u7701"))
    }

    @Test
    fun `empty and unknown regions all return null`() {
        assertNull(normalizeRegionName(null))
        assertNull(normalizeRegionName(""))
        assertNull(normalizeRegionName("   "))
        assertNull(normalizeRegionName("\u67D0\u67D0\u5730\u533A"))
    }

    @Test
    fun `leading and trailing whitespace does not affect the mapping`() {
        assertEquals("GD", normalizeRegionName(" GD "))
    }

    // ===== Two: the stranded criterion — change first, price difference as fallback =====

    @Test
    fun `a live-reported drop is not stranded even when the price matches the library`() {
        // the reverse of the incident: xxapi date=11-13, n92=8.39, change=-0.52
        assertFalse(priceUnchanged(change = -0.52, sampledPrice = 8.39, latestPrice = 8.91))
    }

    @Test
    fun `only a live-reported zero change is judged stranded`() {
        assertTrue(priceUnchanged(change = 0.0, sampledPrice = 8.91, latestPrice = 8.91))
        assertTrue(priceUnchanged(change = 0.002, sampledPrice = 8.91, latestPrice = 8.91))
        assertTrue(priceUnchanged(change = -0.002, sampledPrice = 8.91, latestPrice = 8.91))
        // crossing the half-cent threshold means a real adjustment
        assertFalse(priceUnchanged(change = 0.006, sampledPrice = 8.91, latestPrice = 8.91))
    }

    @Test
    fun `without a change it falls back to the price difference`() {
        // the youjia fallback: an unchanged price looks stranded, but the caller draws no stranded conclusion from it (see the syncer branch)
        assertTrue(priceUnchanged(change = null, sampledPrice = 8.91, latestPrice = 8.91))
        assertFalse(priceUnchanged(change = null, sampledPrice = 8.39, latestPrice = 8.91))
        // no price in the library yet: "no change" cannot be judged
        assertFalse(priceUnchanged(change = null, sampledPrice = 8.91, latestPrice = null))
    }

    // ===== Three: skipping when today already has a record (decides whether a wrong stranded record can be corrected) =====

    @Test
    fun `it skips when today already has a real adjustment record`() {
        assertTrue(hasTodayAdjustment("2026-11-13", false, "2026-11-13"))
    }

    @Test
    fun `a stranded record today is not a real adjustment and correction must pass`() {
        // the "11-13 stranded 8.91" written by V1.1.13 must be overridden by the live 8.39, otherwise the price stays stuck at the old value
        assertFalse(hasTodayAdjustment("2026-11-13", true, "2026-11-13"))
    }

    @Test
    fun `it does not skip when the library's latest is an older day or empty`() {
        assertFalse(hasTodayAdjustment("2026-10-31", false, "2026-11-13"))
        assertFalse(hasTodayAdjustment(null, null, "2026-11-13"))
    }

    // ===== Four: the pass conditions for cross-day correction =====

    @Test
    fun `correction is allowed on the same day too`() {
        // this is exactly how the user changed "11-13 stranded 8.91" to 8.39 on that day
        assertTrue(shouldReconcileWindow("2026-11-13", "2026-11-13"))
    }

    @Test
    fun `correction is still allowed after the effective day`() {
        // review A: users upgrading after 11-14 still get date 11-13 from the live source and must still be able to fix that wrong record
        assertTrue(shouldReconcileWindow("2026-11-13", "2026-11-14"))
    }

    @Test
    fun `it does not go backwards once the library has advanced to a later window`() {
        assertFalse(shouldReconcileWindow("2026-11-20", "2026-11-13"))
    }

    @Test
    fun `it may write when the library has no record`() {
        assertTrue(shouldReconcileWindow(null, "2026-11-13"))
    }
}
