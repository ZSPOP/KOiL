package com.llpop.koil.data.sync

import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.ui.screen.settings.CSV_RECORD_HEADER
import com.llpop.koil.ui.screen.settings.csvEscape
import com.llpop.koil.ui.screen.settings.parseCsvLine
import com.llpop.koil.ui.screen.settings.parseFullTankColumn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Format contract regression (M-05/M-06/M-21):
 * - CSV export escaping and parsing are strictly inverse (export → re-import is equivalent);
 * - the backup JSON's version can be parsed back after being written;
 * - buildBackup sorts shuffled input by reoilDate, so derived fields are not distorted by the caller's order.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class FormatContractTest {

    // ===== M-06: CSV escaping round-trip =====

    private fun roundTrip(vararg fields: String): List<String> =
        parseCsvLine(fields.joinToString(",") { csvEscape(it) })

    @Test
    fun `ordinary fields round-trip unchanged`() {
        val row = listOf("1998-01-15", "92", "89050", "normal", "GD")
        assertEquals(row, roundTrip(*row.toTypedArray()))
    }

    @Test
    fun `fields containing commas are quoted and round-trip equivalent`() {
        val row = listOf("\u542B,\u9017\u53F7", "\u542B,\u4E24\u4E2A,\u9017\u53F7", "\u666E\u901A")
        assertEquals(row, roundTrip(*row.toTypedArray()))
    }

    @Test
    fun `fields containing quotes are quoted with doubled inner quotes and round-trip equivalent`() {
        val row = listOf("he said \"hi\"", "\u666E\u901A")
        assertEquals(row, roundTrip(*row.toTypedArray()))
    }

    @Test
    fun `fields containing newlines are quoted and round-trip equivalent`() {
        val row = listOf("\u7B2C\u4E00\u884C\n\u7B2C\u4E8C\u884C", "\u666E\u901A")
        assertEquals(row, roundTrip(*row.toTypedArray()))
    }

    @Test
    fun `empty and all-special fields round-trip`() {
        val row = listOf("", ",", "\"", "\n")
        assertEquals(row, roundTrip(*row.toTypedArray()))
    }

    // ===== M-05: the version written can be read back =====

    @Test
    fun `the cloud snapshot version can be parsed back`() {
        val records = listOf(entity("1998-01-10", 100.0), entity("1998-02-01", 500.0))
        val json = BackupCodec.buildBackup(records, "test")
        val parsed = BackupCodec.parse(json)
        assertEquals(BackupCodec.BACKUP_VERSION, parsed.version)
        assertEquals(records.size, parsed.total)
        assertEquals(records.size, parsed.records.size)
    }

    @Test
    fun `an old format without version is parsed leniently as null`() {
        val records = listOf(entity("1998-01-10", 100.0))
        val json = BackupCodec.buildBackup(records, "test")
        // remove the "version" key to simulate an old format lacking the field (the version is a constant reference, avoiding hardcoding and drift from the implementation)
        val withoutVersion = json.replace("\"version\":${BackupCodec.BACKUP_VERSION},", "")
        assertNull(BackupCodec.parse(withoutVersion).version)
    }

    @Test
    fun `the version allowlist covers every compatible format`() {
        // the compatible set 1..3: earlier snapshots lack isFullTank and are parsed as the default true
        assertTrue(BackupCodec.isKnownBackupVersion(BackupCodec.BACKUP_VERSION))
        assertTrue(BackupCodec.isKnownBackupVersion(BackupCodec.MANUAL_BACKUP_VERSION))
        assertTrue("an earlier snapshot must still parse (a missing isFullTank takes the default)", BackupCodec.isKnownBackupVersion(1))
        assertTrue(BackupCodec.isKnownBackupVersion(2))
        assertTrue(!BackupCodec.isKnownBackupVersion(0))
        assertTrue(!BackupCodec.isKnownBackupVersion(4))
    }

    // ===== Full-tank flag: travels with the backup, and an old format missing the field takes true =====

    @Test
    fun `the full-tank flag round-trips through the backup`() {
        val records = listOf(
            entity("1998-01-10", 100.0),
            entity("1998-02-01", 500.0).copy(isFullTank = false),
        )
        val parsed = BackupCodec.parse(BackupCodec.buildBackup(records, "test"))
        assertEquals(2, parsed.records.size)
        assertTrue(parsed.records[0].isFullTank)
        assertFalse("isFullTank=false must round-trip as-is", parsed.records[1].isFullTank)
    }

    @Test
    fun `an old format missing isFullTank is parsed as the default true`() {
        // earlier snapshots have no such field
        val json = """
            {"records":[{
              "date":"1998-03-01","mileage":1000,"oilAmount":40,
              "payableAmount":300,"actualAmount":300
            }]}
        """.trimIndent()
        val parsed = BackupCodec.parse(json)
        assertEquals(1, parsed.records.size)
        assertTrue("a missing field takes true (historical basis = treat all as full)", parsed.records.single().isFullTank)
    }

    // ===== Full-tank flag: the CSV trailing column "\u672C\u6B21\u52A0\u6EE1" 21-column contract (Issue #11 finalised item 9) =====

    @Test
    fun `the CSV header has 21 columns with the trailing column being this-tank-full`() {
        val cols = CSV_RECORD_HEADER.split(",")
        assertEquals("the exported record must have 21 columns", 21, cols.size)
        assertEquals("the trailing column must be isFullTank", "isFullTank", cols.last())
        // no duplicate column names (columns are located by name, and a duplicate would make the import side ambiguous)
        assertEquals("header column names must not repeat", 21, cols.toSet().size)
    }

    @Test
    fun `the CSV full-tank trailing column round-trips yes and no through export and import`() {
        // one data row is assembled on the export side's row structure (one-to-one with exportCsv's 21 fields, full-tank being yes/no),
        // through the real round-trip chain csvEscape → parseCsvLine → parseFullTankColumn
        val base = listOf(
            "1998-01-01", "-", "92", "40", "7.5", "300", "290",
            "10000", "-", "-", "-", "-", "-", "-", "-", "-", "-",
            "-", "GD", "entry_page",
        )
        val fullTankIdx = CSV_RECORD_HEADER.split(",").indexOf("isFullTank")
        assertEquals(20, fullTankIdx)

        for (flag in listOf("\u662F", "\u5426")) {
            val cells = base + flag
            val line = cells.joinToString(",") { csvEscape(it) }
            val parsed = parseCsvLine(line)
            assertEquals("the round-trip must not change the column count", 21, parsed.size)
            assertEquals("the other 20 columns round-trip unchanged", base, parsed.dropLast(1))
            assertEquals(
                "the full-tank trailing column semantics must round-trip consistently ($flag)",
                flag == "\u662F",
                parseFullTankColumn(parsed[fullTankIdx]),
            )
        }
    }

    @Test
    fun `an old 20-column CSV missing the full-tank column defaults to full`() {
        // the old 20-column format: a missing column → true (historical basis = treat all as full, so derived numbers match pre-upgrade)
        assertTrue("a missing column takes true", parseFullTankColumn(null))
        assertTrue("a null value takes true", parseFullTankColumn(""))
        assertTrue("blank takes true", parseFullTankColumn("  "))
        // an explicit negative → false; any other value counts as full (consistent with the lenient basis on the import side)
        assertFalse(parseFullTankColumn("\u5426"))
        assertFalse(parseFullTankColumn("no"))
        assertFalse(parseFullTankColumn("false"))
        assertFalse(parseFullTankColumn("0"))
        assertTrue(parseFullTankColumn("\u662F"))
        assertTrue(parseFullTankColumn("yes"))
    }

    // ===== M-21: buildBackup's internal sorting =====

    @Test
    fun `shuffled input does not break the derived fields`() {
        // deliberately passed shuffled: the parsed result must still be ascending by date and fully valid
        val records = listOf(
            entity("1998-03-01", 900.0),
            entity("1998-01-01", 100.0),
            entity("1998-02-01", 500.0),
        )
        val parsed = BackupCodec.parse(BackupCodec.buildBackup(records, "test"))
        val dates = parsed.records.map { it.reoilDate }
        assertEquals(listOf("1998-01-01", "1998-02-01", "1998-03-01"), dates)
        assertEquals(3, parsed.total)
    }

    private fun entity(date: String, mileage: Double) = KOiLRecordEntity(
        reoilDate = date,
        mileage = mileage,
        oilAmount = 40.0,
        payableAmount = 300.0,
        actualAmount = 300.0,
        oilPrice = null,
        oilGrade = null,
        province = null,
        source = "test",
    )
}
