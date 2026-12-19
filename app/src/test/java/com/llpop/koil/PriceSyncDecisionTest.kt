package com.llpop.koil

import com.llpop.koil.data.oil.decideForceCheckOnLaunch
import com.llpop.koil.data.oil.isPastLastEffectiveWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * Regression for the boot verification decision / stale window decision.
 *
 * These two decisions govern "does the first launch after installing a new version fetch new prices by itself" and "does the 8-hour throttle lock a certainly stale"
 * "price on screen forever" — both are user-visible behaviour, so they are extracted into pure functions and pinned here.
 */
class PriceSyncDecisionTest {

    // ---- decideForceCheckOnLaunch ----

    @Test
    fun `a fresh install is not forced`() {
        // lastVer = 0 (never recorded) and lastCheck = 0 (never checked) = a true first install
        assertEquals(false, decideForceCheckOnLaunch(lastVer = 0L, cur = 198L, lastCheck = 0L, autoOn = true))
    }

    @Test
    fun `an upgrade from an old version (no version record but a check history) is forced`() {
        // V1.1.14 never wrote the last-run-version-code field, so the check history is used to tell it is not a first install
        assertEquals(true, decideForceCheckOnLaunch(lastVer = 0L, cur = 198L, lastCheck = 1_700_000_000_000L, autoOn = true))
    }

    @Test
    fun `a version record with a changed version is forced`() {
        assertEquals(true, decideForceCheckOnLaunch(lastVer = 197L, cur = 198L, lastCheck = 0L, autoOn = true))
    }

    @Test
    fun `the same version is not forced`() {
        assertEquals(false, decideForceCheckOnLaunch(lastVer = 198L, cur = 198L, lastCheck = 1_700_000_000_000L, autoOn = true))
    }

    @Test
    fun `a downgrade also counts as a version change`() {
        // the user manually reinstalls an older version: a mismatched version number triggers one verification, the same branch as an upgrade (harmless and sensible)
        assertEquals(true, decideForceCheckOnLaunch(lastVer = 198L, cur = 197L, lastCheck = 0L, autoOn = true))
    }

    @Test
    fun `with automatic updates off an upgrade is not forced either`() {
        // key point: force = true would bypass the switch check too, so the decision layer must close that first
        assertEquals(false, decideForceCheckOnLaunch(lastVer = 197L, cur = 198L, lastCheck = 1_700_000_000_000L, autoOn = false))
        assertEquals(false, decideForceCheckOnLaunch(lastVer = 0L, cur = 198L, lastCheck = 1_700_000_000_000L, autoOn = false))
    }

    // ---- isPastLastEffectiveWindow ----

    /** The effective instant on the same basis as the implementation: 00:00 on the day after the window day (**Beijing time**, independent of the device time zone) */
    private fun effectiveAt(windowDay: String): Long =
        LocalDate.parse(windowDay).plusDays(1).atStartOfDay()
            .atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()

    @Test
    fun `the effective instant is computed in Beijing time and does not drift with the device time zone`() {
        // 00:00 (Beijing) on the day after the window day is 16:00 UTC the day before; there is no need to compare hourly offsets against other zones
        // (daylight saving makes the offset a non-integer hour), so pinning the absolute instant is steadier.
        assertEquals(
            java.time.Instant.parse("2026-11-12T16:00:00Z").toEpochMilli(),
            effectiveAt("2026-11-12"),
        )
        // the same sentence computed in another time zone necessarily differs: exactly the hole in the former systemDefault()
        val effNy = LocalDate.parse("2026-11-12").plusDays(1).atStartOfDay()
            .atZone(ZoneId.of("America/New_York")).toInstant().toEpochMilli()
        assertNotEquals(effNy, effectiveAt("2026-11-12"))
    }

    @Test
    fun `a last check earlier than the effective instant is stale`() {
        val eff = effectiveAt("2026-11-12")            // effective 11-13 00:00
        assertEquals(true, isPastLastEffectiveWindow(eff - 1L, "2026-11-12"))
    }

    @Test
    fun `a last check exactly at the effective instant is not stale`() {
        // boundary: the 00:00 check is itself the one that got the new price
        val eff = effectiveAt("2026-11-12")
        assertEquals(false, isPastLastEffectiveWindow(eff, "2026-11-12"))
    }

    @Test
    fun `a last check later than the effective instant is not stale`() {
        val eff = effectiveAt("2026-11-12")
        assertEquals(false, isPastLastEffectiveWindow(eff + 60_000L, "2026-11-12"))
    }

    @Test
    fun `never successfully checked always counts as stale`() {
        assertEquals(true, isPastLastEffectiveWindow(0L, "2026-11-12"))
        assertEquals(true, isPastLastEffectiveWindow(-1L, null))
    }

    @Test
    fun `with no prev window archive it falls back to the throttle`() {
        // the scene where the first sync has no prev yet: no archive must not mean unbounded networking
        assertEquals(false, isPastLastEffectiveWindow(1_700_000_000_000L, null))
        assertEquals(false, isPastLastEffectiveWindow(1_700_000_000_000L, ""))
        assertEquals(false, isPastLastEffectiveWindow(1_700_000_000_000L, "   "))
    }

    @Test
    fun `with a prev that is not a legal date it falls back to the throttle`() {
        assertEquals(false, isPastLastEffectiveWindow(effectiveAt("2026-11-12") - 1L, "11\u670812\u65E5"))
    }
}
