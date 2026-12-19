package com.llpop.koil

import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.sync.BackupCodec
import com.llpop.koil.util.AppClock
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/**
 * Test of the "unchanged content is not re-uploaded" criteria.
 *
 * Background: [BackupCodec.buildBackup] writes the current second-level exportTime every time, and two pushes are at least 30s apart,
 * so a byte-by-byte comparison never matches. If the criterion degraded to a string comparison, the branch skipping PUT would be dead code (PR #9 review P1).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class BackupCodecSameContentTest {

    @After
    fun tearDown() {
        AppClock.setTestClock(null)
    }

    private fun freezeAt(epochSecond: Long) {
        AppClock.setTestClock(
            Clock.fixed(
                Instant.parse("2026-12-06T06:00:00Z").plusSeconds(epochSecond),
                ZoneId.of("Asia/Shanghai"),
            )
        )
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

    @Test
    fun `the same data generated two minutes apart — different bytes but judged the same content`() {
        val records = listOf(entity("2026-01-01", 1000.0), entity("2026-01-02", 1100.0))

        freezeAt(0)
        val first = BackupCodec.buildBackup(records, "test")
        freezeAt(120)
        val second = BackupCodec.buildBackup(records, "test")

        // premise: exportTime takes part in serialization and the bytes really differ — otherwise this test proves nothing
        assertNotEquals(first, second)
        assertTrue(BackupCodec.sameContent(first, second))
    }

    @Test
    fun `different records — judged different content`() {
        freezeAt(0)
        val a = BackupCodec.buildBackup(listOf(entity("2026-01-01", 1000.0)), "test")
        val b = BackupCodec.buildBackup(listOf(entity("2026-01-01", 1200.0)), "test")
        assertFalse(BackupCodec.sameContent(a, b))
    }

    @Test
    fun `different counts — judged different content`() {
        freezeAt(0)
        val a = BackupCodec.buildBackup(listOf(entity("2026-01-01", 1000.0)), "test")
        val b = BackupCodec.buildBackup(
            listOf(entity("2026-01-01", 1000.0), entity("2026-01-02", 1100.0)), "test",
        )
        assertFalse(BackupCodec.sameContent(a, b))
    }

    @Test
    fun `different delete history — judged different content`() {
        freezeAt(0)
        val records = listOf(entity("2026-01-01", 1000.0))
        val a = BackupCodec.buildBackup(records, "test")
        val b = BackupCodec.buildBackup(
            records, "test",
            // at is set to "one day ago": tombstones have a retention window, and a time beyond it would be trimmed, making both sides really equal
            deleted = listOf(
                BackupCodec.DeletedEntry("2025-12-01|900.0", AppClock.millis() - 86_400_000L),
            ),
        )
        assertFalse(BackupCodec.sameContent(a, b))
    }

    @Test
    fun `exactly identical — judged the same`() {
        freezeAt(0)
        val a = BackupCodec.buildBackup(listOf(entity("2026-01-01", 1000.0)), "test")
        assertTrue(BackupCodec.sameContent(a, a))
        assertEquals(a, a)
    }

    @Test
    fun `either side not valid JSON — judged different, better to upload once more`() {
        freezeAt(0)
        val a = BackupCodec.buildBackup(listOf(entity("2026-01-01", 1000.0)), "test")
        assertFalse(BackupCodec.sameContent(a, "<html>502 Bad Gateway</html>"))
        assertFalse(BackupCodec.sameContent("{}", a))
    }
}
