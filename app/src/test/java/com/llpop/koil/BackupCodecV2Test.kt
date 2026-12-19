package com.llpop.koil

import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.sync.BackupCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Format contract of snapshot v2 (`deleted` delete propagation):
 * - the `deleted` written by v2 reads back verbatim (the cloud sync path requires "lossless round-trip");
 * - a v1 snapshot has no `deleted` → read as an empty set, no error;
 * - multiple deletes of the same key take the latest `at`, otherwise removal drops one or another;
 * - `at` is clamped to now+1d before writing: a device set to the future must not win forever;
 * - window trimming (180 days / 1000 entries), so the file cannot grow unbounded.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class BackupCodecV2Test {

    private val day = 24L * 60 * 60 * 1000

    private fun record(date: String, mileage: Double) = KOiLRecordEntity(
        reoilDate = date,
        mileage = mileage,
        oilAmount = 40.0,
        payableAmount = 300.0,
        actualAmount = 300.0,
        oilPrice = 7.5,
        oilGrade = "92#",
        province = "\u5E7F\u4E1C",
        source = "entry_page",
    )

    @Test
    fun `the deleted written by v2 reads back verbatim`() {
        val now = System.currentTimeMillis()
        val json = BackupCodec.buildBackup(
            records = listOf(record("2026-11-01", 1000.0)),
            appVersion = "test",
            deleted = listOf(
                BackupCodec.DeletedEntry("2026-10-01|900.0", now - 1000),
                BackupCodec.DeletedEntry("2026-10-02|950.0", now - 2000),
            ),
        )
        val parsed = BackupCodec.parse(json)

        assertEquals(2, parsed.version)
        assertEquals(2, parsed.deleted.size)
        assertEquals(
            setOf("2026-10-01|900.0", "2026-10-02|950.0"),
            parsed.deleted.map { it.key }.toSet(),
        )
        // records intact: adding deleted must not affect the existing payload
        assertEquals(1, parsed.records.size)
    }

    @Test
    fun `a v1 snapshot without deleted reads as an empty set`() {
        // hand-written v1: records only, no deleted key
        val legacySnapshotJson = """
            {"version":1,"records":[{"date":"2026-10-01","mileage":900,"oilAmount":40,
            "payableAmount":300,"actualAmount":300}]}
        """.trimIndent()
        val parsed = BackupCodec.parse(legacySnapshotJson)

        assertEquals(1, parsed.version)
        assertTrue(parsed.deleted.isEmpty())
        assertEquals(1, parsed.records.size)
    }

    @Test
    fun `a duplicated key keeps one entry taking the latest at`() {
        val now = System.currentTimeMillis()
        val json = """
            {"version":2,"records":[],"deleted":[
              {"key":"2026-10-01|900.0","at":${now - 5000}},
              {"key":"2026-10-01|900.0","at":${now - 1000}}
            ]}
        """.trimIndent()
        val parsed = BackupCodec.parse(json)

        assertEquals(1, parsed.deleted.size)
        assertEquals(now - 1000, parsed.deleted.single().at)
    }

    @Test
    fun `at later than now plus one day is clamped`() {
        val now = System.currentTimeMillis()
        // a device with its clock set 200 days ahead
        val json = BackupCodec.buildBackup(
            records = emptyList(),
            appVersion = "test",
            deleted = listOf(BackupCodec.DeletedEntry("2026-10-01|900.0", now + 200 * day)),
        )
        val at = BackupCodec.parse(json).deleted.single().at

        // clamped within now+1d rather than 200 days later
        assertTrue("at=$at must be compressed within now+1d", at <= now + day + 2000)
        assertTrue("at=$at must not move back into the past", at >= now)
    }

    @Test
    fun `a delete mark beyond the 180-day window is not written`() {
        val now = System.currentTimeMillis()
        val json = BackupCodec.buildBackup(
            records = emptyList(),
            appVersion = "test",
            deleted = listOf(
                BackupCodec.DeletedEntry("2026-01-01|100.0", now - 200 * day),
                BackupCodec.DeletedEntry("2026-10-01|900.0", now - day),
            ),
        )
        val keys = BackupCodec.parse(json).deleted.map { it.key }

        assertEquals(listOf("2026-10-01|900.0"), keys)
    }

    @Test
    fun `at most 1000 delete marks are written`() {
        val now = System.currentTimeMillis()
        val deleted = (1..1200).map {
            BackupCodec.DeletedEntry("2026-10-01|${it.toDouble()}", now - it)
        }
        val json = BackupCodec.buildBackup(emptyList(), "test", deleted)

        assertEquals(1000, BackupCodec.parse(json).deleted.size)
    }

    @Test
    fun `an empty deleted still writes an array — the structure self-check recognizes it`() {
        val json = BackupCodec.buildBackup(emptyList(), "test")
        assertTrue(json.contains("\"deleted\":[]"))
        assertTrue(BackupCodec.looksLikeBackup(json))
    }

    /** P2-4: a delete mark missing at used to read as 0 → trimmed by the window → the delete silently vanished */
    @Test
    fun `a delete mark without at is kept at the current time`() {
        val now = System.currentTimeMillis()
        val json = """{"version":2,"records":[],"deleted":[{"key":"2026-11-18|1170.0"}]}"""

        val parsed = BackupCodec.parse(json)

        assertEquals(1, parsed.deleted.size)
        assertTrue(
            "a missing at must not read as 0 (1970), or the 180-day window trims it the next second",
            abs(parsed.deleted.single().at - now) < 5_000L,
        )
    }
}
