package com.llpop.koil

import com.llpop.koil.data.update.compareVersionNames
import com.llpop.koil.data.update.isNewerRelease
import com.llpop.koil.data.update.normalizeVersion
import com.llpop.koil.data.update.UPDATE_NOTIFY_REMIND_AFTER_MS
import com.llpop.koil.data.update.shouldBadgeUpdate
import com.llpop.koil.data.update.shouldNotifyUpdate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Version comparison and tag normalization (shared by the settings page and the update check).
 *
 * This logic decides "whether to hint an update" and "whether to light the dot": the consequence of a wrong call is that the user never sees a new version,
 * or is hinted the same version every time. So the boundaries are turned into assertions.
 */
class UpdateVersionTest {

    @Test
    fun `normalizeVersion strips the V prefix and whitespace`() {
        assertEquals("2.0.0", normalizeVersion("V2.0.0"))
        assertEquals("2.0.0", normalizeVersion("v2.0.0"))
        assertEquals("2.0.0", normalizeVersion("  V2.0.0  "))
        // without a prefix it returns as-is (a number starting with "20" must not be eaten)
        assertEquals("2.0.0", normalizeVersion("2.0.0"))
        assertEquals("", normalizeVersion("V"))
    }

    @Test
    fun `compareVersionNames compares numeric segments, not strings`() {
        // string comparison judges "2.0.10" as smaller than "2.0.9"
        assertTrue(compareVersionNames("2.0.10", "2.0.9") > 0)
        assertTrue(compareVersionNames("3.0.0", "2.0.99") > 0)
        assertTrue(compareVersionNames("3.0", "2.99.99") > 0)
        assertTrue(compareVersionNames("2.0.3", "2.0.4") < 0)
        assertEquals(0, compareVersionNames("2.0.0", "2.0.0"))
    }

    @Test
    fun `compareVersionNames pads missing segments with zero when the counts differ`() {
        assertEquals(0, compareVersionNames("2.0", "2.0.0"))
        assertTrue(compareVersionNames("2.0.1", "2.0") > 0)
        assertTrue(compareVersionNames("2.0", "2.0.1") < 0)
    }

    @Test
    fun `compareVersionNames accepts the V prefix on either side`() {
        // once versionName carries a V (the same shape as GitHub tags), an un-normalized side silently drops its first segment,
        // flipping the result from "1.1.4 is an update" to "no update", with no error at all
        assertEquals(1, compareVersionNames("V1.1.4", "V1.1.3"))
        // either side with or without V compares by numeric segments, and the direction must not flip
        assertEquals(1, compareVersionNames("1.1.4", "V1.1.3"))
        assertEquals(-1, compareVersionNames("V1.1.2", "1.1.3"))
        assertEquals(0, compareVersionNames("V1.1.3", "1.1.3"))
        // the case where only one side is normalized (the actual call shape of isNewerRelease)
        assertTrue(isNewerRelease("V1.1.4", "V1.1.3"))
        assertFalse(isNewerRelease("V1.1.3", "V1.1.3"))
    }

    @Test
    fun `compareVersionNames ignores non-numeric suffixes`() {
        // suffixes like "-beta" take no part in the comparison (pre-release tags occasionally appear on GitHub)
        assertEquals(0, compareVersionNames("2.0.0-beta", "2.0.0"))
        assertTrue(compareVersionNames("2.0.1-beta", "2.0.0") > 0)
    }

    @Test
    fun `isNewerRelease looks only at the version, not whether it was read`() {
        // this is the single criterion shared by the dot, the banner and the row text, and no "read" state may be mixed in
        assertFalse(isNewerRelease("", "1.1.3"))
        assertFalse(isNewerRelease("V1.1.3", "1.1.3"))
        assertFalse(isNewerRelease("V1.1.2", "1.1.3"))
        assertTrue(isNewerRelease("V1.1.4", "1.1.3"))
    }

    @Test
    fun `shouldBadgeUpdate only asks whether there is a newer version, unaffected by a dismissed banner`() {
        val current = "1.1.3"

        assertFalse(shouldBadgeUpdate("", current))
        assertFalse(shouldBadgeUpdate("V1.1.2", current))
        assertFalse(shouldBadgeUpdate("V1.1.3", current))

        // a newer version lights it up — independent of any "read / dismissed" state
        assertTrue(shouldBadgeUpdate("V1.1.4", current))

        // after installing the latest: no longer newer than this build, so the dot goes dark naturally
        assertFalse(shouldBadgeUpdate("V1.1.4", "1.1.4"))
    }

    @Test
    fun `shouldNotifyUpdate sends at once on a version change and throttles the same version to 7 days`() {
        val day = 24L * 60 * 60 * 1000
        val now = 10 * day

        // never notified: send
        assertTrue(shouldNotifyUpdate("", 0L, "V1.0.6", now))
        // empty tag: do not send (no target to hint about)
        assertFalse(shouldNotifyUpdate("V1.0.5", 0L, "", now))
        // version changed: send at once, even if the last one just went out
        assertTrue(shouldNotifyUpdate("V1.0.5", now - 60_000L, "V1.0.6", now))
        // same version, just sent: stay quiet (this is the old 45-minute automatic bouncer)
        assertFalse(shouldNotifyUpdate("V1.0.6", now - day, "V1.0.6", now))
        // same version but 7 days passed: remind once more (the fallback for dismissed or unseen notifications)
        assertTrue(shouldNotifyUpdate("V1.0.6", now - UPDATE_NOTIFY_REMIND_AFTER_MS, "V1.0.6", now))
        // clock rolled back (timestamp in the future): judged as before the interval, do not send
        assertFalse(shouldNotifyUpdate("V1.0.6", now + day, "V1.0.6", now))
    }
}
