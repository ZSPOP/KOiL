package com.llpop.koil

import com.llpop.koil.ui.screen.settings.csvEscape
import com.llpop.koil.ui.screen.settings.decodeTextSmart
import com.llpop.koil.ui.screen.settings.splitCsvRecords
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two boundaries of CSV import: encoding detection and whole-file splitting.
 *
 * Both are pitfalls on the main path "export → edit in Excel → import back":
 * a wrong encoding detection reports "missing required column" (pointing the wrong way, so the user cannot find the cause);
 * a wrong split cuts one record into two rows (the first half has too few columns).
 */
class CsvImportTest {

    // ===== Encoding detection =====

    @Test
    fun `UTF-8 with a BOM decodes normally and leaves no BOM character`() {
        val text = "\u52A0\u6CB9\u65E5\u671F,\u672C\u6B21\u91CC\u7A0B\n2026-01-01,10000"
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray(Charsets.UTF_8)
        val out = decodeTextSmart(bytes)
        assertEquals(text, out)
        assertTrue("the BOM must not remain", out.first() != '\uFEFF')
    }

    @Test
    fun `UTF-8 without a BOM decodes normally`() {
        val text = "\u52A0\u6CB9\u65E5\u671F,\u672C\u6B21\u91CC\u7A0B\n2026-01-01,10000"
        assertEquals(text, decodeTextSmart(text.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun `a GBK file is not decoded as UTF-8 into mojibake`() {
        // the default encoding Windows Excel writes on "save as CSV", and the most typical user file
        val text = "\u52A0\u6CB9\u65E5\u671F,\u672C\u6B21\u91CC\u7A0B,\u5B9E\u4ED8\u91D1\u989D\n2026-01-01,10000,300"
        val gbk = text.toByteArray(charset("GBK"))
        val out = decodeTextSmart(gbk)
        assertEquals(text, out)
        assertTrue("no replacement character should appear", !out.contains('\uFFFD'))
    }

    @Test
    fun `an empty file returns an empty string without throwing`() {
        assertEquals("", decodeTextSmart(ByteArray(0)))
    }

    @Test
    fun `UTF-16LE with a BOM decodes too`() {
        val text = "\u52A0\u6CB9\u65E5\u671F"
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)
        assertEquals(text, decodeTextSmart(bytes))
    }

    @Test
    fun `plain ASCII goes through the UTF-8 branch`() {
        assertEquals("date,mileage", decodeTextSmart("date,mileage".toByteArray(Charsets.UTF_8)))
    }

    // ===== Whole-file splitting =====

    @Test
    fun `ordinary records split by line`() {
        val recs = splitCsvRecords("a,b,c\n1,2,3\n")
        assertEquals(2, recs.size)
        assertArrayEquals(arrayOf("a", "b", "c"), recs[0].toTypedArray())
        assertArrayEquals(arrayOf("1", "2", "3"), recs[1].toTypedArray())
    }

    @Test
    fun `a newline inside quotes does not split the line`() {
        // key regression: the old code called lines() first and parsed row by row, so this record was cut into two rows,
        // the first half had too few columns and landed in format_error — even though csvEscape had quoted the field
        val recs = splitCsvRecords("a,\"x\ny\",c\n1,2,3\n")
        assertEquals("there should be only two records", 2, recs.size)
        assertArrayEquals(arrayOf("a", "x\ny", "c"), recs[0].toTypedArray())
    }

    @Test
    fun `a comma inside quotes does not split the column`() {
        val recs = splitCsvRecords("a,\"x,y\",c")
        assertArrayEquals(arrayOf("a", "x,y", "c"), recs[0].toTypedArray())
    }

    @Test
    fun `a doubled quote unescapes to a single quote`() {
        val recs = splitCsvRecords("a,\"he said \"\"hi\"\"\",c")
        assertArrayEquals(arrayOf("a", "he said \"hi\"", "c"), recs[0].toTypedArray())
    }

    @Test
    fun `CRLF counts as a single line ending`() {
        val recs = splitCsvRecords("a,b\r\n1,2\r\n")
        assertEquals(2, recs.size)
        assertArrayEquals(arrayOf("a", "b"), recs[0].toTypedArray())
        assertArrayEquals(arrayOf("1", "2"), recs[1].toTypedArray())
    }

    @Test
    fun `without a trailing newline the last record is still accepted`() {
        val recs = splitCsvRecords("a,b\n1,2")
        assertEquals(2, recs.size)
        assertArrayEquals(arrayOf("1", "2"), recs[1].toTypedArray())
    }

    @Test
    fun `blank lines are dropped entirely`() {
        val recs = splitCsvRecords("a,b\n\n\n1,2\n")
        assertEquals(2, recs.size)
    }

    @Test
    fun `empty fields keep their position`() {
        val recs = splitCsvRecords("a,,c")
        assertArrayEquals(arrayOf("a", "", "c"), recs[0].toTypedArray())
    }

    @Test
    fun `escaping and splitting are strictly inverse — with newlines and commas`() {
        val record = listOf("2026-01-01", "\u5907\u6CE8\uFF1Aa,b", "\u542B\n\u6362\u884C", "\u666E\u901A")
        val line = record.joinToString(",") { csvEscape(it) }
        val recs = splitCsvRecords(line)
        assertEquals(1, recs.size)
        assertEquals("export then import must be equivalent", record, recs[0])
    }
}
