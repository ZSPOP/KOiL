package com.llpop.koil

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.local.entity.KOiLPriceEntity
import com.llpop.koil.data.oil.CN_ZONE
import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.data.oil.OilPriceNetwork
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.AppClock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

/**
 * Price library maintenance regression (Robolectric: real Room/DataStore needed):
 * - a province with empty data must enter the failure list instead of being swallowed as a successful top-up (going through the seedRemainingProvinces production entry)
 * - deleting a record writes a tombstone; when the explicit marker key is missing it falls back to the existing evidence
 * - automatic cleanup deletes only same-price isolated fake dates, keeping real price changes
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class PriceDbMaintenanceRobolectricTest {

    private lateinit var db: AppDatabase
    private lateinit var settings: AppSettings
    private lateinit var syncer: OilPriceDbSyncer

    /** Returns an empty curve for the given provinces only; every other province returns two change points (treated as a successful top-up) */
    private inner class FakeNetwork(private val emptyProvinces: Set<String>) : OilPriceNetwork() {
        override suspend fun fetchYoujiaHistory(province: String): List<OilPriceNetwork.YoujiaHistoryPoint> {
            if (province in emptyProvinces) return emptyList()
            val today = AppClock.todayIn(CN_ZONE)
            // two change points with different prices, on the two passed windows of [WINDOWS], which is enough to trigger insert > 0
            return listOf(
                OilPriceNetwork.YoujiaHistoryPoint(today.minusDays(9).toString(), 8.00, 8.50, 9.00, 7.50),
                OilPriceNetwork.YoujiaHistoryPoint(today.minusDays(4).toString(), 8.30, 8.80, 9.30, 7.80),
            )
        }
    }

    @Before
    fun setUp() {
        // The clock is pinned instead of following the real date: these fixtures sit in the current year, and a run in early
        // January would otherwise push every "today minus N days" window into the previous year and silently change what is tested.
        AppClock.setTestClock(Clock.fixed(Instant.parse("${TEST_DAY}T04:00:00Z"), CN_ZONE))
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settings = AppSettings(context)
    }

    @After
    fun tearDown() {
        db.close()
        AppClock.setTestClock(null)
    }

    /** Two passed windows of the pinned year, and their effective days (window day + 1). */
    private fun currentYearWindows(): Pair<List<String>, List<String>> {
        val today = AppClock.todayIn(CN_ZONE)
        val windows = listOf(today.minusDays(9).toString(), today.minusDays(4).toString())
        val effective = listOf(today.minusDays(8).toString(), today.minusDays(3).toString())
        return windows to effective
    }

    /** Writes the current-year windows and empties the previous-year archive so leftovers from other tests in this class cannot leak in. */
    private suspend fun writeCurrentYearCalendar(windows: List<String>) {
        val prevYear = (AppClock.todayIn(CN_ZONE).year - 1).toString()
        settings.setPriceDbAdjustDates(windows, mapOf(prevYear to emptyList()))
    }

    private fun price(province: String, grade: String, date: String, value: Double) =
        KOiLPriceEntity(province, grade, date, value, "test", false)

    @Test
    fun `window calendars remain archived by policy year after the current key rolls over`() = runBlocking {
        settings.setPriceDbAdjustDates(listOf("2026-12-24"))
        settings.setPriceDbAdjustDates(listOf("2027-01-05"))

        val calendars = settings.priceDbWindowCalendars.first()

        assertEquals(listOf("2026-12-24"), calendars["2026"])
        assertEquals(listOf("2027-01-05"), calendars["2027"])
    }

    /** ===== A province with empty data must enter the failure list ===== */
    @Test
    fun `a province with empty data is recorded as a top-up failure, not swallowed as success`() = runBlocking {
        val (windows, effective) = currentYearWindows()
        writeCurrentYearCalendar(windows)

        // "Beijing" already covers every effective day with no stranded gap → takes the "covered, skip" branch and still counts as a success
        db.koilPriceDao().insertAll(
            listOf(
                price("BJ", "92", effective[0], 8.00),
                price("BJ", "92", effective[1], 8.30),
            )
        )

        syncer = OilPriceDbSyncer(db, db.koilPriceDao(), settings, FakeNetwork(setOf("SH")))

        val ok = syncer.seedRemainingProvinces()

        // Shanghai: the network succeeds but the curve is empty → seedProvince returns 0 → must be recorded as a failure, return false and become GAVE_UP
        assertFalse("a province with empty data was swallowed as success; the gap will never be retried", ok)
        assertEquals(OilPriceDbSyncer.SeedState.GAVE_UP, syncer.seedState)
        assertTrue(syncer.seedFailed.contains("SH"))
        assertEquals(1, syncer.seedFailedCount)
        // the other 30 provinces (including the skipped Beijing) all count as successes
        assertEquals(30, syncer.seedDone)
    }

    /** Counter-check: with complete data no failure may be reported */
    @Test
    fun `the top-up succeeds when every province has data`() = runBlocking {
        val (windows, effective) = currentYearWindows()
        writeCurrentYearCalendar(windows)
        db.koilPriceDao().insertAll(
            listOf(
                price("BJ", "92", effective[0], 8.00),
                price("BJ", "92", effective[1], 8.30),
            )
        )

        syncer = OilPriceDbSyncer(db, db.koilPriceDao(), settings, FakeNetwork(emptySet()))

        val ok = syncer.seedRemainingProvinces()

        assertTrue(ok)
        assertEquals(OilPriceDbSyncer.SeedState.IDLE, syncer.seedState)
        assertEquals(0, syncer.seedFailedCount)
        assertEquals(OilPriceDbSyncer.PROVINCES.size, syncer.seedDone)
    }

    /** Blocking regression: archived prior-year windows outside the rolling source stay alignment-only, never a permanent gap. */
    @Test
    fun `an unreachable archived prior-year window does not keep fresh seeding in GAVE_UP`() = runBlocking {
        val (windows, effective) = currentYearWindows()
        val today = AppClock.todayIn(CN_ZONE)
        val prevYear = (today.year - 1).toString()
        settings.setPriceDbAdjustDates(
            windows,
            mapOf(
                prevYear to listOf(
                    "$prevYear-01-08",
                    "$prevYear-01-22",
                    "$prevYear-02-05",
                    "$prevYear-12-25",
                )
            ),
        )
        val network = object : OilPriceNetwork() {
            override suspend fun fetchYoujiaHistory(province: String): List<OilPriceNetwork.YoujiaHistoryPoint> = listOf(
                OilPriceNetwork.YoujiaHistoryPoint("$prevYear-02-06", 8.00, 8.50, 9.00, 7.50),
                OilPriceNetwork.YoujiaHistoryPoint(today.minusDays(9).toString(), 8.30, 8.80, 9.30, 7.80),
                OilPriceNetwork.YoujiaHistoryPoint(today.minusDays(4).toString(), 8.50, 9.00, 9.50, 8.00),
            )
        }
        syncer = OilPriceDbSyncer(db, db.koilPriceDao(), settings, network)

        val ok = syncer.seedRemainingProvinces()

        assertTrue("an unreachable archived window must not fail seeding", ok)
        assertEquals(OilPriceDbSyncer.SeedState.IDLE, syncer.seedState)
        assertEquals(0, syncer.seedFailedCount)
        val gd = db.koilPriceDao().getByProvince("GD")
        assertTrue(gd.any { it.effectiveDate == effective[0] })
        assertTrue(gd.any { it.effectiveDate == effective[1] })
        assertTrue("the archived window must participate in seeding", gd.any { it.effectiveDate == "$prevYear-12-26" })
        assertTrue("an unreachable window must stay unfilled", gd.none { it.effectiveDate == "$prevYear-01-09" })
    }

    /** Non-blocking regression: an established province must not receive fabricated prior-year stranded rows. */
    @Test
    fun `an established province does not back-fill stranded rows into the prior year`() = runBlocking {
        val (windows, effective) = currentYearWindows()
        val today = AppClock.todayIn(CN_ZONE)
        val prevYear = (today.year - 1).toString()
        settings.setPriceDbAdjustDates(
            windows,
            mapOf(prevYear to listOf("$prevYear-01-22", "$prevYear-02-05", "$prevYear-12-25")),
        )
        db.koilPriceDao().insertAll(
            listOf(
                price("GD", "92", "$prevYear-12-25", 8.00),
                price("GD", "92", effective[0], 8.20),
            )
        )
        val network = object : OilPriceNetwork() {
            override suspend fun fetchYoujiaHistory(province: String): List<OilPriceNetwork.YoujiaHistoryPoint> = listOf(
                OilPriceNetwork.YoujiaHistoryPoint("$prevYear-01-23", 8.00, 8.50, 9.00, 7.50),
                OilPriceNetwork.YoujiaHistoryPoint(today.minusDays(9).toString(), 8.30, 8.80, 9.30, 7.80),
                OilPriceNetwork.YoujiaHistoryPoint(today.minusDays(4).toString(), 8.50, 9.00, 9.50, 8.00),
            )
        }
        syncer = OilPriceDbSyncer(db, db.koilPriceDao(), settings, network)

        val ok = syncer.seedRemainingProvinces()

        assertTrue(ok)
        val priorDates = db.koilPriceDao().getByProvince("GD")
            .filter { it.effectiveDate.startsWith("$prevYear-") }
            .map { it.effectiveDate }
            .distinct()
        assertEquals(listOf("$prevYear-12-25"), priorDates)
    }

    /** ===== Deleting a record writes a tombstone (including the fallback when the explicit key is missing) ===== */
    @Test
    fun `a push timestamp without an explicit marker still counts as configured`() = runBlocking {
        // simulating that the explicit marker key was not written yet: the only existing evidence is lastPushAt > 0
        settings.setSyncLastPushAt(System.currentTimeMillis())
        assertTrue(
            "key-missing fallback failed: the first delete is judged unconfigured, no tombstone is written → the old cloud record revives on push",
            settings.syncEverConfigured.first(),
        )
    }

    @Test
    fun `an ok or restore status row also counts as previously configured`() = runBlocking {
        settings.setSyncLastStatus("ok@11-09 16:12")
        assertTrue(settings.syncEverConfigured.first())

        settings.setSyncLastStatus("restore@11-09 16:13")
        assertTrue(settings.syncEverConfigured.first())
    }

    @Test
    fun `a failure status with a default marker does not trigger the tombstone decision`() = runBlocking {
        // under Robolectric the same test class's DataStore file persists, so the existing evidence is explicitly cleared first and only the pure failure state is verified
        settings.setSyncLastPushAt(0L)
        // only a failure record (never a successful push): still counted as unconfigured
        settings.setSyncLastStatus("fail:connect timeout")
        assertFalse(settings.syncEverConfigured.first())
    }

    /** ===== Automatic cleanup deletes only same-price isolated fake dates ===== */
    @Test
    fun `automatic cleanup deletes only same-price isolated days and keeps real changes`() = runBlocking {
        // The cleanup gate only runs when the stored window calendar belongs to the current year of the (pinned) clock.
        // Fixture dates are synthetic: [window] is the single legal window day, [legalDate] its effective day (window + 1),
        // and [fakeDate] is outside the whitelist.
        val year = AppClock.todayIn(CN_ZONE).year
        val window = LocalDate.of(year, 1, 1).toString()
        val legalDate = LocalDate.of(year, 1, 2).toString()
        val fakeDate = LocalDate.of(year, 1, 9).toString()
        settings.setPriceDbAdjustDates(listOf(window))

        // a legal window + 1: the previous-price baseline
        db.koilPriceDao().insertAll(
            listOf(
                price("GD", "92", legalDate, 8.15),
                price("BJ", "92", legalDate, 8.20),
            )
        )
        // the fake date is not in the legal set: Guangdong matches the previous price (a fake point, should be deleted); Beijing changed price (a real record, keep it)
        db.koilPriceDao().insertAll(
            listOf(
                price("GD", "92", fakeDate, 8.15),
                price("BJ", "92", fakeDate, 8.25),
            )
        )
        assertEquals(2, db.koilPriceDao().distinctEffectiveDates().size)

        syncer = OilPriceDbSyncer(db, db.koilPriceDao(), settings, FakeNetwork(emptySet()))
        syncer.purgeIllegalEffectiveDatesIfReady()

        assertEquals("only Guangdong's same-price fake point is deleted; Beijing's change is kept", 3, db.koilPriceDao().count())
        // Beijing's change stays for the fake date → the legal day + the fake date, two dates
        assertEquals(2, db.koilPriceDao().distinctEffectiveDates().size)
        assertNull(db.koilPriceDao().getPrice("GD", "92", fakeDate))
        assertEquals(8.25, db.koilPriceDao().getPrice("BJ", "92", fakeDate)?.price ?: 0.0, 0.0)
    }

    @Test
    fun `cleanup skips outright when there is no window calendar`() = runBlocking {
        settings.setPriceDbAdjustDates(emptyList())
        val today = AppClock.todayIn(CN_ZONE)
        db.koilPriceDao().insertAll(listOf(price("GD", "92", today.toString(), 8.15)))

        syncer = OilPriceDbSyncer(db, db.koilPriceDao(), settings, FakeNetwork(emptySet()))
        syncer.purgeIllegalEffectiveDatesIfReady()

        assertEquals(1, db.koilPriceDao().count())
    }

    /** ===== Per-year archives hold only their own year ===== */
    @Test
    fun `per-year window archives drop dates of other years`() = runBlocking {
        // The New Year projection hands over a calendar whose head carries prior-year tail windows and whose previous-year
        // projection can pick up the next-year anchor; neither may be stored under the previous year's archive key.
        settings.setPriceDbAdjustDates(
            listOf("2026-12-28", "2027-01-09", "2027-01-23"),
            mapOf("2026" to listOf("2025-12-29", "2026-01-06", "2026-12-28", "2027-01-09")),
        )

        val calendars = settings.priceDbWindowCalendars.first()
        calendars.forEach { (year, dates) ->
            assertTrue(
                "the $year archive holds foreign dates ${dates.filter { !it.startsWith(year) }}",
                dates.all { it.startsWith(year) },
            )
        }
        assertEquals(listOf("2026-01-06", "2026-12-28"), calendars["2026"])
        assertEquals(listOf("2027-01-09", "2027-01-23"), calendars["2027"])
    }

    private companion object {
        /** Pinned "today" (UTC+8 noon): a mid-year date so the fixtures' windows and effective days all sit inside one year. */
        const val TEST_DAY = "2027-03-10"
    }
}
