package com.llpop.koil

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.local.DeleteOutcome
import com.llpop.koil.data.local.RecordStore
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.settings.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The two delete failure paths: when the tombstone write fails the **record really has been deleted**, returning [DeleteOutcome.SyncMarkFailed],
 * which must not be reported back as "delete failed"; cancellation counts as neither success nor failure and must propagate.
 *
 * It goes through [RecordStore.deleteWith] with an injected lambda, so the whole [AppSettings] need not be faked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class SyncTombstoneFailTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var dao: KOiLRecordDao
    private lateinit var store: RecordStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.KOiLRecordDao()
        store = RecordStore(dao, AppSettings(context))
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun entity(date: String = "2026-11-01", km: Double = 1000.0) = KOiLRecordEntity(
        reoilDate = date,
        mileage = km,
        oilAmount = 40.0,
        payableAmount = 320.0,
        actualAmount = 320.0,
        oilPrice = 8.0,
        oilGrade = "92",
        province = "\u5E7F\u4E1C",
        source = "entry_page",
        isFullTank = true,
    )

    /** The tombstone fails twice: the record is deleted, but the result is SyncMarkFailed, not "delete failed" */
    @Test
    fun `tombstone fails twice — the record is deleted and SyncMarkFailed is returned`() = runBlocking {
        val row = entity().copy(id = dao.insert(entity()))
        var writeCalls = 0

        val outcome = store.deleteWith(
            record = row,
            everConfigured = { true },
            writeTombstone = { writeCalls++; throw IllegalStateException("DataStore write failed") },
        )

        assertEquals(DeleteOutcome.SyncMarkFailed, outcome)
        assertEquals("the tombstone should be retried once (two attempts in all)", 2, writeCalls)
        assertNull("the record must already be deleted, otherwise it would be a real delete failure", dao.getById(row.id))
    }

    /** First attempt fails, the retry succeeds: still Deleted, and the user should see no hint at all */
    @Test
    fun `first attempt fails and the retry succeeds — returns Deleted`() = runBlocking {
        val row = entity(km = 1100.0).copy(id = dao.insert(entity(km = 1100.0)))
        var writeCalls = 0

        val outcome = store.deleteWith(
            record = row,
            everConfigured = { true },
            writeTombstone = {
                writeCalls++
                if (writeCalls == 1) throw IllegalStateException("transient IO failure")
            },
        )

        assertEquals(DeleteOutcome.Deleted, outcome)
        assertEquals("one retry succeeds, two attempts in all", 2, writeCalls)
        assertNull(dao.getById(row.id))
    }

    /** Cancelled during the tombstone phase: CancellationException must propagate and not be swallowed as SyncMarkFailed */
    @Test
    fun `cancelled in the tombstone phase — the exception propagates`() = runBlocking {
        val row = entity(km = 1200.0).copy(id = dao.insert(entity(km = 1200.0)))
        var writeCalls = 0

        var thrown: Throwable? = null
        try {
            store.deleteWith(
                record = row,
                everConfigured = { true },
                writeTombstone = { writeCalls++; throw CancellationException("scope cancelled") },
            )
        } catch (e: Throwable) {
            thrown = e
        }

        assertTrue("cancellation should be thrown as-is, got $thrown", thrown is CancellationException)
        assertEquals("no retry after cancellation", 1, writeCalls)
        assertNull("the row deletion is outside the tombstone, so cancellation does not undo it", dao.getById(row.id))
    }

    /** Cloud sync was never configured: no tombstone is needed and the delete counts as a success */
    @Test
    fun `cloud sync never configured — no tombstone written, Deleted returned`() = runBlocking {
        val row = entity(km = 1300.0).copy(id = dao.insert(entity(km = 1300.0)))
        var writeCalls = 0

        val outcome = store.deleteWith(
            record = row,
            everConfigured = { false },
            writeTombstone = { writeCalls++ },
        )

        assertEquals(DeleteOutcome.Deleted, outcome)
        assertEquals("without sync configured no tombstone should be written", 0, writeCalls)
        assertNull(dao.getById(row.id))
    }

    /** The row deletion itself fails: the exception must be thrown and never become SyncMarkFailed — the record is still there, so "delete failed" is the right hint */
    @Test
    fun `row deletion fails — the exception is thrown and no tombstone is written`() = runBlocking {
        val row = entity(km = 1400.0).copy(id = dao.insert(entity(km = 1400.0)))
        var writeCalls = 0
        // close the database so dao.deleteById throws (equivalent to a real write failure), which is simpler than faking a DAO
        db.close()

        var thrown: Throwable? = null
        try {
            store.deleteWith(
                record = row,
                everConfigured = { true },
                writeTombstone = { writeCalls++ },
            )
        } catch (e: Throwable) {
            thrown = e
        }

        assertTrue("a failed row deletion should reach the ViewModel's onFailure, got=$thrown", thrown is Exception)
        assertEquals("without a successful deletion the tombstone must not be reached", 0, writeCalls)
    }
}
