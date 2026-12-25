package com.llpop.koil

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.local.entity.KOiLPriceEntity
import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.data.oil.OilPriceNetwork
import com.llpop.koil.data.settings.AppSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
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
            val today = LocalDate.now()
            // two change points with different prices, inside the current year and near a passed window, which is enough to trigger insert > 0
            return listOf(
                OilPriceNetwork.YoujiaHistoryPoint(today.minusDays(9).toString(), 8.00, 8.50, 9.00, 7.50),
                OilPriceNetwork.YoujiaHistoryPoint(today.minusDays(4).toString(), 8.30, 8.80, 9.30, 7.80),
            )
        }
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settings = AppSettings(context)
    }

    @After
    fun tearDown() {
        db.close()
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
        val today = LocalDate.now()
        // two passed windows (this year), with effective day = window day + 1
        val windows = listOf(today.minusDays(10), today.minusDays(5)).map { it.toString() }
        settings.setPriceDbAdjustDates(windows)

        // "Beijing" already covers every effective day with no stranded gap → takes the "covered, skip" branch and still counts as a success
        db.koilPriceDao().insertAll(
            listOf(
                price("BJ", "92", today.minusDays(9).toString(), 8.00),
                price("BJ", "92", today.minusDays(4).toString(), 8.30),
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
        val today = LocalDate.now()
        val windows = listOf(today.minusDays(10), today.minusDays(5)).map { it.toString() }
        settings.setPriceDbAdjustDates(windows)
        db.koilPriceDao().insertAll(
            listOf(
                price("BJ", "92", today.minusDays(9).toString(), 8.00),
                price("BJ", "92", today.minusDays(4).toString(), 8.30),
            )
        )

        syncer = OilPriceDbSyncer(db, db.koilPriceDao(), settings, FakeNetwork(emptySet()))

        val ok = syncer.seedRemainingProvinces()

        assertTrue(ok)
        assertEquals(OilPriceDbSyncer.SeedState.IDLE, syncer.seedState)
        assertEquals(0, syncer.seedFailedCount)
        assertEquals(OilPriceDbSyncer.PROVINCES.size, syncer.seedDone)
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
        val today = LocalDate.now()
        val window = today.minusDays(10).toString()
        val legalDate = today.minusDays(9).toString()
        settings.setPriceDbAdjustDates(listOf(window))

        // a legal window + 1: the previous-price baseline
        db.koilPriceDao().insertAll(
            listOf(
                price("GD", "92", legalDate, 8.15),
                price("BJ", "92", legalDate, 8.20),
            )
        )
        // today is not in the legal set: Guangdong matches the previous price (a fake point, should be deleted); Beijing changed price (a real record, keep it)
        db.koilPriceDao().insertAll(
            listOf(
                price("GD", "92", today.toString(), 8.15),
                price("BJ", "92", today.toString(), 8.25),
            )
        )
        assertEquals(2, db.koilPriceDao().distinctEffectiveDates().size)

        syncer = OilPriceDbSyncer(db, db.koilPriceDao(), settings, FakeNetwork(emptySet()))
        syncer.purgeIllegalEffectiveDatesIfReady()

        assertEquals("only Guangdong's same-price fake point is deleted; Beijing's change is kept", 3, db.koilPriceDao().count())
        // Beijing's change stays for today → the legal day + today, two dates
        assertEquals(2, db.koilPriceDao().distinctEffectiveDates().size)
        assertEquals(null, db.koilPriceDao().getPrice("GD", "92", today.toString()))
        assertEquals(8.25, db.koilPriceDao().getPrice("BJ", "92", today.toString())?.price ?: 0.0, 0.0)
    }

    @Test
    fun `cleanup skips outright when there is no window calendar`() = runBlocking {
        settings.setPriceDbAdjustDates(emptyList())
        val today = LocalDate.now()
        db.koilPriceDao().insertAll(listOf(price("GD", "92", today.toString(), 8.15)))

        syncer = OilPriceDbSyncer(db, db.koilPriceDao(), settings, FakeNetwork(emptySet()))
        syncer.purgeIllegalEffectiveDatesIfReady()

        assertEquals(1, db.koilPriceDao().count())
    }
}
