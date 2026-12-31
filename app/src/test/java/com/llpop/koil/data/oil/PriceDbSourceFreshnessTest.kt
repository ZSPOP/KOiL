package com.llpop.koil.data.oil

import com.llpop.koil.data.oil.OilPriceSourceSnapshot.Channel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A live source dates its payload with the window's effective day, not with the day it was fetched.
 *
 * Judging freshness against "today" alone reported the channel as lagging for every day except the one the price
 * took effect — about 28 days a month — while the payload was already the newest round. The date is current when it
 * matches today or the newest effective day the library holds.
 */
class PriceDbSourceFreshnessTest {

    private val today = "2026-12-31"
    private val settled = "2026-12-25"

    @Test
    fun anEffectiveDayOlderThanTodayStillCountsAsCurrent() {
        assertTrue(Channel("xxapi", settled).freshOn(today, settled))
    }

    @Test
    fun aSourceThatReachesTodaysPriceCountsAsCurrent() {
        assertTrue(Channel("xxapi", today).freshOn(today, settled))
    }

    @Test
    fun aSourceStuckOnAnOlderWindowIsLagging() {
        assertFalse(Channel("xxapi", "2026-12-18").freshOn(today, settled))
    }

    @Test
    fun anUnavailableSourceIsNeverCurrent() {
        assertFalse(Channel("xxapi", null).freshOn(today, settled))
        assertFalse(Channel(null, null).freshOn(today, settled))
    }

    @Test
    fun withoutASettledDateOnlyTodayCounts() {
        assertTrue(Channel("xxapi", today).freshOn(today, null))
        assertFalse(Channel("xxapi", settled).freshOn(today, null))
    }

    @Test
    fun theDateSurvivesTheSnapshotRoundTrip() {
        val encoded = OilPriceSourceSnapshot.encode("xxapi", "xxapi", settled)
        val live = OilPriceSourceSnapshot.parse(encoded, OilPriceSourceSnapshot.KEY_LIVE)

        assertTrue(live.freshOn(today, settled))
    }
}
