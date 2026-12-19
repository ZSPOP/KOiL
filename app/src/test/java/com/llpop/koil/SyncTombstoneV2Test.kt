package com.llpop.koil

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.local.RecordStore
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.data.sync.BackupCodec
import com.llpop.koil.data.sync.CloudSyncManager
import com.llpop.koil.data.sync.RecordMerger
import com.llpop.koil.data.sync.SyncConfig
import com.llpop.koil.data.sync.WebDavClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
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

/**
 * Delete propagation + snapshot v2 (PR ③ review checklist items 1/2/3/4/5/6/7/9/10/11/12).
 *
 * Each test name maps to one checklist item, so review can find the evidence by name.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class SyncTombstoneV2Test {

    private lateinit var context: Context
    private lateinit var settings: AppSettings
    private lateinit var db: AppDatabase
    private lateinit var dao: KOiLRecordDao
    private lateinit var store: RecordStore
    private lateinit var manager: CloudSyncManager

    private var cloudBody = ""
    private var lastPutBody = ""
    private var putStatus = HttpStatusCode.NoContent
    private val calls = mutableListOf<String>()
    private val etag = "\"tomb-etag\""

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        settings = AppSettings(context)
        settings.clearSyncSecretForTest()
        // DataStore is a process-level singleton: tombstones/revocations/cache leak over from the previous case
        settings.clearSyncTombstonesForTest()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.KOiLRecordDao()
        store = RecordStore(dao, settings)

        val engine = MockEngine { request ->
            calls.add(request.method.value)
            when (request.method.value) {
                "GET" -> respond(
                    cloudBody,
                    if (cloudBody.isEmpty()) HttpStatusCode.NotFound else HttpStatusCode.OK,
                    headersOf(
                        HttpHeaders.ETag to listOf(etag),
                        HttpHeaders.ContentType to listOf("application/json"),
                    ),
                )
                "PUT" -> {
                    lastPutBody = String(request.body.toByteArray())
                    respond("", putStatus)
                }
                "MKCOL" -> respond("", HttpStatusCode.MethodNotAllowed)
                else -> respond("", HttpStatusCode.OK)
            }
        }
        manager = CloudSyncManager(settings, dao, WebDavClient(engine), db, context).apply {
            // retry interval set to 0: otherwise the 412 case would really sleep 15s+60s
            retryDelaysMs = longArrayOf(0L, 0L)
        }

        settings.setSyncEnabled(true)
        settings.setSyncUrl(SyncConfig.DEFAULT_URL)
        settings.setSyncUsername(SyncConfig.DEFAULT_USERNAME)
        settings.setSyncAppPassword(SyncConfig.DEFAULT_APP_PASSWORD)
        settings.setSyncPasswordEverSet(true)
        settings.setSyncEverConfigured()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun entity(date: String, km: Double, amount: Double = 40.0) = KOiLRecordEntity(
        reoilDate = date,
        mileage = km,
        oilAmount = amount,
        payableAmount = amount * 8.0,
        actualAmount = amount * 8.0,
        oilPrice = 8.0,
        oilGrade = "92",
        province = "\u5E7F\u4E1C",
        source = "entry_page",
        isFullTank = true,
    )

    private fun key(date: String, km: Double) = RecordMerger.keyOf(date, km)

    /** 1 · Revocation is a physical removal: after re-recording and pushing, the key must be gone from the cloud's deleted */
    @Test
    fun `after a revocation the push leaves no such key in the cloud's deleted`() = runBlocking {
        // delete one record first (a tombstone)
        dao.insert(entity("2026-11-01", 1000.0))
        val row = dao.getRange("1970-01-01", "2999-12-31").single()
        store.delete(row)
        assertEquals(1, settings.syncDeletedKeys.first().size)

        // the user re-records the same key (deleted by mistake)
        store.insert(entity("2026-11-01", 1000.0))
        assertEquals(
            setOf(key("2026-11-01", 1000.0)),
            settings.syncRevivedKeys.first(),
        )

        cloudBody = ""
        assertTrue(manager.pushNow(force = true))

        val pushed = BackupCodec.parse(lastPutBody)
        assertEquals(2, pushed.version)
        // physical removal: the key must not be in the cloud JSON
        assertFalse(
            "a revoked key must be removed from deleted, not merely filtered locally",
            pushed.deleted.any { it.key == key("2026-11-01", 1000.0) },
        )
        // the marker is cleared only after a successful push
        assertTrue(settings.syncRevivedKeys.first().isEmpty())
    }

    /** 2 · A failed removal does not clear the marker: after 412 revivedKeys must still be there */
    @Test
    fun `on 412 the revocation marker must be kept`() = runBlocking {
        dao.insert(entity("2026-11-02", 1010.0))
        val row = dao.getRange("1970-01-01", "2999-12-31").single()
        store.delete(row)
        store.insert(entity("2026-11-02", 1010.0))
        val revivedBefore = settings.syncRevivedKeys.first()
        assertTrue(revivedBefore.isNotEmpty())

        putStatus = HttpStatusCode.PreconditionFailed
        val ok = manager.pushNow(force = true)

        assertFalse("412 must not count as success", ok)
        assertEquals("the removal failed, so the marker must not be cleared", revivedBefore, settings.syncRevivedKeys.first())
    }

    /** 4 · Revocation outranks the tombstone: delete then re-record, the record must survive */
    @Test
    fun `a re-recorded entry is not deleted on the spot by the tombstone`() = runBlocking {
        dao.insert(entity("2026-11-03", 1020.0))
        val row = dao.getRange("1970-01-01", "2999-12-31").single()
        store.delete(row)
        assertTrue(dao.getRange("1970-01-01", "2999-12-31").isEmpty())

        store.insert(entity("2026-11-03", 1020.0))

        val rows = dao.getRange("1970-01-01", "2999-12-31")
        assertEquals(1, rows.size)
        assertTrue(
            "the revocation marker must exist, or the next push deletes this one again",
            settings.syncRevivedKeys.first().contains(key("2026-11-03", 1020.0)),
        )
    }

    /** 5 · Deleting clears the revocation marker: re-record → delete again, the marker is empty and the tombstone stays */
    @Test
    fun `deleting again clears the revocation marker but keeps the tombstone`() = runBlocking {
        dao.insert(entity("2026-11-04", 1030.0))
        val row = dao.getRange("1970-01-01", "2999-12-31").single()
        store.delete(row)
        store.insert(entity("2026-11-04", 1030.0))
        assertTrue(settings.syncRevivedKeys.first().isNotEmpty())

        val again = dao.getRange("1970-01-01", "2999-12-31").single()
        store.delete(again)

        assertTrue("deleted is deleted; the revocation marker must not linger", settings.syncRevivedKeys.first().isEmpty())
        assertTrue(
            "the tombstone must remain, or the cloud will pull it back",
            settings.syncDeletedKeys.first().contains(key("2026-11-04", 1030.0)),
        )
    }

    /** 6 · A sync-side delete writes no tombstone: deleting locally to match the cloud must not add to syncDeletedKeys */
    @Test
    fun `deleting locally to match the cloud writes no tombstone`() = runBlocking {
        dao.insert(entity("2026-11-05", 1040.0))          // local-only → removed to match the cloud
        dao.insert(entity("2026-11-06", 1050.0))
        cloudBody = BackupCodec.buildBackup(listOf(entity("2026-11-06", 1050.0)), "test")

        val preview = (manager.probeReconcile() as CloudSyncManager.ReconcileProbe.Ready).preview
        assertTrue(manager.applyReconcile(preview, com.llpop.koil.data.sync.SyncReconcile.Mode.CLOUD_WINS))

        assertEquals(1, dao.getRange("1970-01-01", "2999-12-31").size)
        assertTrue(
            "a sync-side delete that writes a tombstone would push it back to the cloud next time",
            settings.syncDeletedKeys.first().isEmpty(),
        )
    }

    /** 7 · A sync insert sets no marker: merging a cloud record produces no revivedKeys */
    @Test
    fun `inserting a merged cloud record sets no revocation marker`() = runBlocking {
        dao.insert(entity("2026-11-07", 1060.0))
        val now = System.currentTimeMillis()
        cloudBody = BackupCodec.buildBackup(
            listOf(entity("2026-11-07", 1060.0), entity("2026-11-08", 1070.0)),
            "test",
            listOf(BackupCodec.DeletedEntry(key("2026-11-09", 1080.0), now)),
        )

        val preview = (manager.probeReconcile() as CloudSyncManager.ReconcileProbe.Ready).preview
        assertTrue(manager.applyReconcile(preview, com.llpop.koil.data.sync.SyncReconcile.Mode.MERGE))

        assertEquals(2, dao.getRange("1970-01-01", "2999-12-31").size)
        assertTrue(settings.syncRevivedKeys.first().isEmpty())
    }

    /** 9 · Pull-only triggers it too: a cloud v1 snapshot plus a deletion in the local cache → the deleted record must not revive */
    @Test
    fun `a device that only pulls does not revive deleted records`() = runBlocking {
        // the cloud is v1 (no deleted), but the local cache knows this one was deleted
        cloudBody = BackupCodec.buildBackup(listOf(entity("2026-11-10", 1090.0)), "test")
            .replace("\"version\":2", "\"version\":1")
            .replace(",\"deleted\":[]", "")
        settings.setSyncDeletedCache(
            mapOf(key("2026-11-10", 1090.0) to System.currentTimeMillis() - 1000),
        )

        // going through the merge path (reads the cloud, writes nothing to it)
        val preview = (manager.probeReconcile() as CloudSyncManager.ReconcileProbe.Ready).preview
        assertTrue(manager.applyReconcile(preview, com.llpop.koil.data.sync.SyncReconcile.Mode.MERGE))

        assertTrue(
            "a deletion in the cache must block this record, or a deleted entry comes back",
            dao.getRange("1970-01-01", "2999-12-31").isEmpty(),
        )
    }

    /** 10 · at clamping: a deletion marker 200 days in the device's future is clamped to within now+1d when written out */
    @Test
    fun `a future-dated deletion marker is clamped when written out`() = runBlocking {
        val now = System.currentTimeMillis()
        val day = 24L * 60 * 60 * 1000
        cloudBody = BackupCodec.buildBackup(
            emptyList(), "test",
            listOf(BackupCodec.DeletedEntry(key("2026-11-11", 1100.0), now + 200 * day)),
        )

        assertTrue(manager.pushNow(force = true))

        val pushed = BackupCodec.parse(lastPutBody)
        val at = pushed.deleted.single().at
        assertTrue("at=$at must be <= now+1d", at <= now + day + 2000)
    }

    /** 11 · deleted deduplicates by max: two entries for the same key (at=100, at=200) merge into one with at=200 */
    @Test
    fun `repeated deletions of the same key merge into only the latest one`() = runBlocking {
        val merged = RecordMerger.mergeTombstones(
            local = emptySet(),
            cloud = listOf(
                BackupCodec.DeletedEntry(key("2026-11-12", 1110.0), 100L),
                BackupCodec.DeletedEntry(key("2026-11-12", 1110.0), 200L),
            ),
            cache = emptyMap(),
            now = 300L,
        )
        assertEquals(1, merged.size)
        assertEquals(200L, merged[key("2026-11-12", 1110.0)])
    }

    /** 12 · Backward compatibility: a v1 snapshot reads (empty deleted); a wiped v2 is filled back from the cache */
    @Test
    fun `a v1 snapshot reads and the cache can put the deletions back into the cloud`() = runBlocking {
        val legacySnapshotJson = """{"version":1,"records":[{"date":"2026-11-13","mileage":1120,
            "oilAmount":40,"payableAmount":320,"actualAmount":320}]}""".trimIndent()
        val parsed = BackupCodec.parse(legacySnapshotJson)
        assertEquals(1, parsed.version)
        assertTrue(parsed.deleted.isEmpty())

        // simulating "a v2 snapshot wiped by a v1 client": the cloud has no deleted, but the local cache does
        cloudBody = BackupCodec.buildBackup(listOf(entity("2026-11-13", 1120.0)), "test")
            .replace(",\"deleted\":[]", "")
            .replace("\"version\":2", "\"version\":1")
        // at takes "just now": deletion markers older than the 180-day window are trimmed (by design)
        settings.setSyncDeletedCache(
            mapOf(key("2026-11-14", 1130.0) to System.currentTimeMillis() - 1000),
        )

        assertTrue(manager.pushNow(force = true))

        val pushed = BackupCodec.parse(lastPutBody)
        assertTrue(
            "a deletion in the cache must go back to the cloud, or one wipe erases it forever",
            pushed.deleted.any { it.key == key("2026-11-14", 1130.0) },
        )
    }

    /** Data beats deletion: the cloud says deleted while the local record exists → keep the record and remove the cloud deletion */
    @Test
    fun `the cloud deletion gives way while a local record exists`() = runBlocking {
        dao.insert(entity("2026-11-15", 1140.0))
        val now = System.currentTimeMillis()
        cloudBody = BackupCodec.buildBackup(
            listOf(entity("2026-11-15", 1140.0)), "test",
            listOf(BackupCodec.DeletedEntry(key("2026-11-15", 1140.0), now)),
        )

        assertTrue(manager.pushNow(force = true))

        // the record is still there
        assertEquals(1, dao.getRange("1970-01-01", "2999-12-31").size)
        // that cloud deletion is removed
        val pushed = BackupCodec.parse(lastPutBody)
        assertFalse(pushed.deleted.any { it.key == key("2026-11-15", 1140.0) })
    }

    /** P1-1: an unreadable cloud → "back up now" must report failure, with not a single byte uploaded */
    @Test
    fun `backing up now must fail when the cloud is unreadable`() = runBlocking {
        cloudBody = """{"version":3,"records":[{"date":"2026-11-16","mileage":1150,
            "oilAmount":40,"payableAmount":320}],"deleted":[]}"""
        calls.clear()

        val ok = manager.pushNow(force = true)

        assertFalse("the caller must not be led to believe the push succeeded", ok)
        assertEquals("fail:corrupt", settings.syncLastStatus.first())
        assertEquals("not one byte of an unreadable cloud file may be touched", 0, calls.count { it == "PUT" })
    }

    /** P1-2: a normal push carries no history cache — the cache takes part only when "the cloud may have been wiped by an old version" */
    @Test
    fun `a normal push carries no history cache`() = runBlocking {
        val old = key("2026-10-01", 900.0)
        val day = 24L * 60 * 60 * 1000
        settings.setSyncDeletedCache(mapOf(old to System.currentTimeMillis() - day))

        // the cloud is already v2 and this device wrote v2 too → the cache takes no part
        cloudBody = BackupCodec.buildBackup(listOf(entity("2026-11-17", 1160.0)), "test")
        settings.setLastPushedBackupVersion(2)
        assertTrue(manager.pushNow(force = true))

        val pushed = BackupCodec.parse(lastPutBody)
        assertFalse(
            "the cache is for repair and must not become a permanent fourth source: a normal sync writes only tombstones ∪ cloud",
            pushed.deleted.any { it.key == old },
        )

        // the same key, now with "this device has not written v2 yet" → the cache must take part, or one failure loses the deletion forever
        settings.setLastPushedBackupVersion(0)
        assertTrue(manager.pushNow(force = true))
        assertTrue(
            BackupCodec.parse(lastPutBody).deleted.any { it.key == old },
        )
    }

    /** P2-3: the cache and the written JSON share one basis and do not grow unbounded with history */
    @Test
    fun `the cache is trimmed when it exceeds its limit`() = runBlocking {
        val now = System.currentTimeMillis()
        val day = 24L * 60 * 60 * 1000
        val huge = LinkedHashMap<String, Long>()
        repeat(1005) { huge["2026-00-00|$it"] = now - day }
        // two beyond the window: they can never be written out and must not occupy the cache forever
        huge["2025-01-01|1"] = now - 400 * day
        huge["2025-01-02|2"] = now - 500 * day
        settings.setSyncDeletedCache(huge)
        settings.setLastPushedBackupVersion(0)
        cloudBody = ""

        assertTrue(manager.pushNow(force = true))

        val cache = settings.syncDeletedCache.first()
        assertTrue("the cache must not exceed its limit, actual ${cache.size}", cache.size <= 1000)
        assertFalse("a deletion beyond the window should not stay in the cache", cache.containsKey("2025-01-01|1"))
        // the written JSON comes from the same source as the cache
        assertEquals(cache.keys, BackupCodec.parse(lastPutBody).deleted.map { it.key }.toSet())
    }

    /** After taking the cloud as authoritative, the local tombstones are void (otherwise they never take effect and just occupy the window) */
    @Test
    fun `taking the cloud as authoritative clears the void local tombstones`() = runBlocking {
        dao.insert(entity("2026-11-19", 1180.0))
        val row = dao.getRange("1970-01-01", "2999-12-31").single()
        store.delete(row)
        assertTrue(settings.syncDeletedKeys.first().isNotEmpty())

        cloudBody = BackupCodec.buildBackup(listOf(entity("2026-11-20", 1190.0)), "test")
        val preview = (manager.probeReconcile() as CloudSyncManager.ReconcileProbe.Ready).preview
        assertTrue(manager.applyReconcile(preview, com.llpop.koil.data.sync.SyncReconcile.Mode.CLOUD_WINS))

        assertTrue(
            "after the cloud becomes authoritative the local tombstone has no target, so keeping it only occupies the window",
            settings.syncDeletedKeys.first().isEmpty(),
        )
    }

    /** P2: restoring also means "reading someone else's file", so an unreadable one must not touch the local library */
    @Test
    fun `a restore preview restores nothing when the snapshot is unreadable`() = runBlocking {
        dao.insert(entity("2026-11-21", 1200.0))
        // the typical shape of a v3 that only adds fields: records read fine, deleted reads not at all
        cloudBody = """{"version":3,"records":[{"date":"2026-11-22","mileage":1210,
            "oilAmount":40,"payableAmount":320}],"deleted":[]}"""

        val result = manager.restorePreview()

        assertTrue("unreadable must be stated outright, not treated as \"the cloud is empty\"", result!!.broken)
        assertEquals(0, result.valid.size)
        assertEquals(1, dao.getRange("1970-01-01", "2999-12-31").size)
    }

    /** The decision body behind the P1 exit: probe only when it should, and never hang an empty panel when the probe reads nothing */
    @Test
    fun `it re-probes only after a previous corrupt and returns only unreadable results to the UI`() = runBlocking {
        // 1) no corrupt state: no GET this time (saves a network round trip, and no panel should pop for no reason)
        calls.clear()
        assertEquals(null, manager.reprobeCorruptIfNeeded())
        assertEquals(0, calls.count { it == "GET" })

        // 2) previously corrupt and the cloud is still an unreadable v3 → returns Corrupt, and the UI hangs the panel on that
        settings.setSyncLastStatus(CloudSyncManager.STATUS_FAIL_CORRUPT)
        cloudBody = """{"version":3,"records":[]}"""
        val probe = manager.reprobeCorruptIfNeeded()
        // the re-probe is pure read: not one write-class method may appear (today probeReconcile only sends GET,
        // and this assertion is for whoever adds logic later — one casual write and the cloud is no longer "just probed")
        assertTrue(
            "a re-probe must issue no write-class request",
            calls.none { it in setOf("PUT", "DELETE", "MKCOL", "MOVE", "PROPPATCH") },
        )
        assertEquals("a probe must not change the state itself; the caller decides the copy from the returned result",
            CloudSyncManager.STATUS_FAIL_CORRUPT, settings.syncLastStatus.first())
        assertTrue("only an unreadable result should be returned, or the panel is empty", probe is CloudSyncManager.ReconcileProbe.Corrupt)

        // 3) previously corrupt but the cloud was made readable again by another device → returns null and the caller continues a normal push
        cloudBody = BackupCodec.buildBackup(listOf(entity("2026-11-23", 1220.0)), "test")
        assertEquals(null, manager.reprobeCorruptIfNeeded())
    }
}
