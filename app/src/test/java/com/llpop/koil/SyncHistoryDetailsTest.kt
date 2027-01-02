package com.llpop.koil

import com.llpop.koil.data.oil.PriceDbFailedProvince
import com.llpop.koil.data.oil.PriceDbGradeBreakdown
import com.llpop.koil.data.oil.PriceDbOutcome
import com.llpop.koil.data.oil.PriceDbProvinceBreakdown
import com.llpop.koil.data.oil.PriceDbWriteFailureReason
import com.llpop.koil.data.oil.PriceDbWriteSummary
import com.llpop.koil.data.oil.decodePriceDbOutcome
import com.llpop.koil.data.settings.isWithinSyncHistoryRetention
import com.llpop.koil.data.settings.syncHistoryCutoffMillis
import com.llpop.koil.ui.screen.settings.SettingsViewModel
import com.llpop.koil.ui.screen.settings.filterRecentSyncHistory
import com.llpop.koil.ui.screen.settings.parseSyncHistory
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class SyncHistoryDetailsTest {

    @Test
    fun `new five field Updated encoding round trips`() {
        val outcome = PriceDbOutcome.Updated(added = 2, fixed = 1, holding = 3, failedProvinces = 4)
        assertEquals(outcome, decodePriceDbOutcome(outcome.encode()))
    }

    @Test
    fun `legacy three field Updated encoding stays in legacy mode`() {
        val decoded = decodePriceDbOutcome("updated\u001F4\u001F1")
        assertEquals(PriceDbOutcome.Updated(added = 4, fixed = 0, holding = 0, failedProvinces = 1, legacy = true), decoded)
    }

    @Test
    fun `four field intermediate Updated encoding keeps fixed and zero holding`() {
        val decoded = decodePriceDbOutcome("updated\u001F4\u001F2\u001F1")
        assertEquals(PriceDbOutcome.Updated(added = 4, fixed = 2, holding = 0, failedProvinces = 1), decoded)
    }

    @Test
    fun `write summary json round trips all breakdown fields`() {
        val summary = PriceDbWriteSummary(
            added = 2,
            fixed = 1,
            holding = 3,
            failedProvinces = listOf(PriceDbFailedProvince("GD", PriceDbWriteFailureReason.EMPTY_SOURCE)),
            byProvince = listOf(PriceDbProvinceBreakdown("GD", added = 2, fixed = 1, holding = 3)),
            byGrade = listOf(PriceDbGradeBreakdown("92", added = 2, fixed = 1, holding = 3)),
        )
        val parsed = PriceDbWriteSummary.fromJson(JSONObject(summary.toJson().toString()))
        assertEquals(summary, parsed)
        assertEquals(6, summary.total)
    }

    @Test
    fun `sync history parser reads write summary and tolerates missing summary`() {
        val summary = PriceDbWriteSummary(
            added = 1,
            fixed = 2,
            holding = 0,
            failedProvinces = listOf(PriceDbFailedProvince("JS", PriceDbWriteFailureReason.EXCEPTION)),
        )
        val withSummary = JSONObject()
            .put("ts", 1000L)
            .put("o", PriceDbOutcome.Updated(1, 2, 0, 1).encode())
            .put("src", "xxapi")
            .put("d", summary.toJson())
        val legacy = JSONObject()
            .put("ts", 900L)
            .put("o", PriceDbOutcome.Updated(5, 0, 0, 0, legacy = true).encode())
        val raw = JSONArray().put(withSummary).put(legacy).toString()
        val entries = parseSyncHistory(raw)
        assertEquals(2, entries.size)
        assertEquals(summary, entries[0].writeSummary)
        assertEquals("xxapi", entries[0].source)
        assertNull(entries[1].writeSummary)
    }

    @Test
    fun `retention window keeps today and previous six calendar days`() {
        val now = java.time.Instant.parse("2027-01-02T10:00:00Z").toEpochMilli()
        val zone = ZoneOffset.UTC
        val cutoff = syncHistoryCutoffMillis(now, zone)
        assertEquals(java.time.Instant.parse("2026-12-27T00:00:00Z").toEpochMilli(), cutoff)
        assertTrue(isWithinSyncHistoryRetention(java.time.Instant.parse("2026-12-27T00:00:00Z").toEpochMilli(), now, zone))
        assertTrue(isWithinSyncHistoryRetention(java.time.Instant.parse("2027-01-02T09:00:00Z").toEpochMilli(), now, zone))
        assertFalse(isWithinSyncHistoryRetention(java.time.Instant.parse("2026-12-26T23:59:59Z").toEpochMilli(), now, zone))
    }

    @Test
    fun `recent history filter drops entries outside the seven day window`() {
        val now = java.time.Instant.parse("2027-01-02T10:00:00Z").toEpochMilli()
        val inside = SettingsViewModel.SyncLogEntry(at = now, outcome = PriceDbOutcome.NoNewRecords)
        val cutoff = syncHistoryCutoffMillis(now, ZoneOffset.UTC)
        val boundary = SettingsViewModel.SyncLogEntry(at = cutoff, outcome = PriceDbOutcome.NoNewRecords)
        val expired = SettingsViewModel.SyncLogEntry(at = cutoff - 1, outcome = PriceDbOutcome.NoNewRecords)
        val filtered = filterRecentSyncHistory(listOf(expired, inside, boundary), now, ZoneOffset.UTC)
        assertEquals(listOf(inside, boundary), filtered)
    }
}
