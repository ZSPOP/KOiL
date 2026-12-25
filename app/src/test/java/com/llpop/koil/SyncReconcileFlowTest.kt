package com.llpop.koil

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.data.sync.BackupCodec
import com.llpop.koil.data.sync.CloudSyncManager
import com.llpop.koil.data.sync.RecordMerger
import com.llpop.koil.data.sync.SyncConfig
import com.llpop.koil.data.sync.SyncReconcile
import com.llpop.koil.data.sync.WebDavClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * End-to-end behaviour of reconciliation (review items 3/4/5/6 of PR 2):
 * compute only without writing, reuse the ETag of that reconcile GET, keep a copy before a destructive overwrite (only 3 kept),
 * and "cloud wins" clears the undo marks.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class SyncReconcileFlowTest {

    private lateinit var context: Context
    private lateinit var settings: AppSettings
    private lateinit var db: AppDatabase
    private lateinit var dao: KOiLRecordDao
    private lateinit var manager: CloudSyncManager

    /** Records (method, path) one by one, to prove "no extra GET was sent" */
    private val calls = mutableListOf<Pair<String, String>>()
    private var putIfMatch: String? = null
    private var cloudBody = ""
    private val etag = "\"sync-etag-1\""

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        settings = AppSettings(context)
        // the credentials DataStore is a process-level singleton: not clearing it leaks the previous case's password
        settings.clearSyncSecretForTest()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.KOiLRecordDao()

        val engine = MockEngine { request ->
            calls.add(request.method.value to request.url.encodedPath)
            when (request.method.value) {
                "GET" -> respond(
                    cloudBody,
                    HttpStatusCode.OK,
                    headersOf(
                        HttpHeaders.ETag to listOf(etag),
                        HttpHeaders.ContentType to listOf("application/json"),
                    ),
                )
                "PUT" -> {
                    putIfMatch = request.headers[HttpHeaders.IfMatch]
                    respond("", HttpStatusCode.NoContent)
                }
                // 405 = the collection already exists (ensureCollection uploads directly on that)
                "MKCOL" -> respond("", HttpStatusCode.MethodNotAllowed)
                else -> respond("", HttpStatusCode.OK)
            }
        }
        manager = CloudSyncManager(settings, dao, WebDavClient(engine), db, context).apply {
            retryDelaysMs = longArrayOf(0L, 0L)
        }

        settings.setSyncEnabled(true)
        settings.setSyncUrl(SyncConfig.DEFAULT_URL)
        settings.setSyncUsername(SyncConfig.DEFAULT_USERNAME)
        settings.setSyncAppPassword(SyncConfig.DEFAULT_APP_PASSWORD)
        settings.setSyncPasswordEverSet(true)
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

    private fun cloudJson(vararg records: KOiLRecordEntity): String =
        BackupCodec.buildBackup(records.toList(), "test")

    @Test
    fun `the reconcile preview only computes without writing — zero change locally or in the cloud`() = runBlocking {
        dao.insert(entity("1998-01-01", 1000.0))
        dao.insert(entity("1998-01-02", 1100.0))
        cloudBody = cloudJson(
            entity("1998-01-03", 1200.0),
            entity("1998-01-04", 1300.0),
        )
        val before = dao.getRange("1970-01-01", "2999-12-31").map { it.reoilDate }
        calls.clear()

        val probe = manager.probeReconcile()

        assertTrue(probe is CloudSyncManager.ReconcileProbe.Ready)
        // exactly one GET was sent, no PUT at all
        assertEquals(1, calls.count { it.first == "GET" })
        assertEquals(0, calls.count { it.first == "PUT" })
        // no local record moved
        assertEquals(before, dao.getRange("1970-01-01", "2999-12-31").map { it.reoilDate })
        // 2 cloud-only / 2 local-only
        val stats = (probe as CloudSyncManager.ReconcileProbe.Ready).preview.stats
        assertEquals(2, stats.cloudOnlyCount)
        assertEquals(2, stats.localOnlyCount)
    }

    @Test
    fun `the merge reuses the reconcile GET's ETag and sends no extra GET`() = runBlocking {
        dao.insert(entity("1998-02-01", 1000.0))
        cloudBody = cloudJson(entity("1998-02-02", 1100.0))

        val preview = (manager.probeReconcile() as CloudSyncManager.ReconcileProbe.Ready).preview
        calls.clear()
        val ok = manager.applyReconcile(preview, SyncReconcile.Mode.MERGE)

        assertTrue(ok)
        // during the merge there is only MKCOL + PUT, no second GET
        assertEquals(0, calls.count { it.first == "GET" })
        assertEquals(1, calls.count { it.first == "PUT" })
        // the PUT's precondition is the ETag obtained by that GET
        assertEquals(etag, putIfMatch)
        // the cloud-only entry has reached the local side
        assertTrue(
            dao.getRange("1970-01-01", "2999-12-31").any { it.reoilDate == "1998-02-02" },
        )
    }

    @Test
    fun `cloud wins — local-only rows are deleted, conflicts overwritten by the cloud, undo marks cleared`() = runBlocking {
        dao.insert(entity("1998-03-01", 1000.0, amount = 30.0))   // conflict: the cloud has 40L for the same key
        dao.insert(entity("1998-03-02", 1100.0))                  // local only
        cloudBody = cloudJson(
            entity("1998-03-01", 1000.0, amount = 40.0),
            entity("1998-03-03", 1200.0),                         // cloud only
        )
        settings.setSyncRevivedKeys(setOf(RecordMerger.keyOf("1998-01-01", 500.0)))

        val preview = (manager.probeReconcile() as CloudSyncManager.ReconcileProbe.Ready).preview
        val ok = manager.applyReconcile(preview, SyncReconcile.Mode.CLOUD_WINS)

        assertTrue(ok)
        val rows = dao.getRange("1970-01-01", "2999-12-31")
        // the local-only row is deleted
        assertTrue(rows.none { it.reoilDate == "1998-03-02" })
        // the conflicting entry becomes the cloud version
        assertEquals(40.0, rows.first { it.reoilDate == "1998-03-01" }.oilAmount, 0.001)
        // the cloud-only entry is filled in
        assertTrue(rows.any { it.reoilDate == "1998-03-03" })
        // the user just agreed to obey the cloud: undo marks must be cleared, or the next push would delete the cloud rows and pull them back
        assertEquals(emptySet<String>(), settings.syncRevivedKeys.first())
        // cloud wins does not push: there should be no PUT
        assertEquals(0, calls.count { it.first == "PUT" })
    }

    @Test
    fun `only the latest three cloud copies are kept before an overwrite`() = runBlocking {
        repeat(4) { i ->
            manager.backupBeforeOverwrite("""{"marker":$i}""")
            Thread.sleep(6)
        }
        val dir = File(context.filesDir, "sync-backups")
        val kept = dir.listFiles { f: File -> f.name.startsWith("koil_backup.before-") }
            ?.sortedBy { it.name }
            .orEmpty()
        assertEquals(3, kept.size)
        // the newest three remain (the earliest has been deleted)
        assertTrue(kept.none { it.readText() == """{"marker":0}""" })
        assertEquals("""{"marker":3}""", kept.last().readText())
    }

    @Test
    fun `with no cloud snapshot the probe returns NoCloud, handled by the caller as a first upload`() = runBlocking {
        dao.insert(entity("1998-04-01", 1000.0))
        // GET 404 = the cloud has no backup: MockEngine with an empty body + 200 is still treated as "empty content"
        cloudBody = ""
        val probe = manager.probeReconcile()
        assertTrue(probe is CloudSyncManager.ReconcileProbe.NoCloud)
    }

    @Test
    fun `an unreadable cloud snapshot must not be PUT over`() = runBlocking {
        dao.insert(entity("1998-05-01", 1000.0))
        // genuinely unreadable: a gateway error page (common with jianguoyun 502), which lenient parsing degrades to 0 entries
        cloudBody = "<html><body>502 Bad Gateway</body></html>"
        calls.clear()

        val probe = manager.probeReconcile()

        assertTrue(probe is CloudSyncManager.ReconcileProbe.Corrupt)
        // not a single byte may be written: an unreadable cloud file must not be casually overwritten by the "the cloud has no backup" logic
        assertEquals(0, calls.count { it.first == "PUT" })
        // local data is untouched too
        assertEquals(1, dao.getRange("1970-01-01", "2999-12-31").size)
    }

    @Test
    fun `a snapshot ahead of this version counts as unreadable — no passing just because records parse`() = runBlocking {
        dao.insert(entity("1998-10-01", 1000.0))
        // the structure is perfectly legal and records parse, but version=3 (newer than this build):
        // "I can read the records" is not "I can round-trip losslessly" — passing would silently write a newer version back as an older one.
        // This guards "a future version must be blocked", not "v2 must be blocked": after PR 3 raises to v2,
        // v2 becomes a round-trippable version and the guard automatically becomes v3.
        cloudBody = """{"version":3,"records":[{"date":"1998-10-02","mileage":1100,"oilAmount":40,"payableAmount":300}],"deleted":[{"key":"1998-09-01|900","at":123}]}"""
        calls.clear()

        val probe = manager.probeReconcile()

        assertTrue(probe is CloudSyncManager.ReconcileProbe.Corrupt)
        assertEquals(0, calls.count { it.first == "PUT" })
    }

    @Test
    fun `truncated JSON counts as unreadable too`() = runBlocking {
        dao.insert(entity("1998-05-10", 1000.0))
        cloudBody = """{"records":[{"date":"1998-05-11","mileage":1200,"_cut""""
        val probe = manager.probeReconcile()
        assertTrue(probe is CloudSyncManager.ReconcileProbe.Corrupt)
    }

    @Test
    fun `a user insisting on overwriting an unreadable snapshot gets a copy taken before the PUT`() = runBlocking {
        dao.insert(entity("1998-06-01", 1000.0))
        cloudBody = "<html><body>login page</body></html>"
        calls.clear()

        val corrupt = manager.probeReconcile() as CloudSyncManager.ReconcileProbe.Corrupt
        val ok = manager.forceOverwriteCorrupt(corrupt.raw)

        assertTrue(ok)
        // the copy is taken first
        val dir = File(context.filesDir, "sync-backups")
        assertTrue(dir.listFiles().orEmpty().isNotEmpty())
        // and only then the PUT
        assertEquals(1, calls.count { it.first == "PUT" })
    }

    @Test
    fun `on 412 applyReconcile throws a conflict exception rather than swallowing it as an ordinary failure`() = runBlocking {
        dao.insert(entity("1998-07-01", 1000.0))
        cloudBody = cloudJson(entity("1998-07-02", 1100.0))
        val preview = (manager.probeReconcile() as CloudSyncManager.ReconcileProbe.Ready).preview

        // switch to an engine that returns 412, simulating "another device pushed while the panel was open"
        val conflictEngine = MockEngine { request ->
            when (request.method.value) {
                "PUT" -> respond("", HttpStatusCode.PreconditionFailed)
                "MKCOL" -> respond("", HttpStatusCode.MethodNotAllowed)
                else -> respond("", HttpStatusCode.OK)
            }
        }
        val conflictManager = CloudSyncManager(settings, dao, WebDavClient(conflictEngine), db, context)

        var conflict = false
        try {
            conflictManager.applyReconcile(preview, SyncReconcile.Mode.MERGE)
        } catch (_: com.llpop.koil.data.sync.WebDavConflictException) {
            conflict = true
        }
        assertTrue("412 must propagate so the caller reconciles again", conflict)
    }

    @Test
    fun `copy restore only inserts without deleting local rows, and skips tombstones`() = runBlocking {
        dao.insert(entity("1998-08-01", 1000.0))          // local only, must still be there after the restore
        cloudBody = cloudJson(entity("1998-08-02", 1100.0), entity("1998-08-03", 1200.0))
        val backup = manager.backupBeforeOverwrite(cloudBody)!!
        settings.markRecordDeleted("1998-08-03", 1200.0)   // a key already deleted must not come back

        val inserted = manager.restoreFromLocalBackup(
            CloudSyncManager.LocalBackup(backup, "stamp", "08-01 12:00", 2, 1),
        )

        assertEquals(1, inserted)
        val rows = dao.getRange("1970-01-01", "2999-12-31")
        assertTrue(rows.any { it.reoilDate == "1998-08-01" })
        assertTrue(rows.any { it.reoilDate == "1998-08-02" })
        assertTrue(rows.none { it.reoilDate == "1998-08-03" })
    }

    @Test
    fun `the copy list is newest first, and unreadable copies are marked minus one`() = runBlocking {
        manager.backupBeforeOverwrite(cloudJson(entity("1998-09-01", 1000.0)))
        Thread.sleep(6)
        manager.backupBeforeOverwrite("<html>not a backup</html>")

        val list = manager.listLocalBackups()
        assertEquals(2, list.size)
        // newest first
        assertEquals(-1, list.first().recordCount)
        assertEquals(1, list.last().recordCount)
        // the display time is not the raw UTC string
        assertTrue(list.last().displayTime != list.last().stamp)
    }
}
