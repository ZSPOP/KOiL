package com.llpop.koil.data.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The diagnostic report is the one artefact meant to leave the device, so its redaction rules are checked here
 * rather than by reading the text off a phone.
 *
 * Each test names a rule: records contribute aggregates only, a credential contributes one of three states but never a
 * value, and a crash contributes its class and frames but never its message -- a CSV parse failure puts the whole
 * record line into that message.
 *
 * Assertions read the rendered line rather than looking for a substring of it: `"not set"` contains `"set"`, so a
 * `contains` check for the set state passes on the exact output it is meant to reject.
 */
class DiagnosticReportTest {

    private fun input(
        recordCount: Int = 412,
        earliest: String? = "1996-03-02",
        latest: String? = "1998-12-19",
        months: Int = 34,
        webdavUrl: DiagnosticReport.CredentialState = DiagnosticReport.CredentialState.Custom,
        webdavAccount: DiagnosticReport.CredentialState = DiagnosticReport.CredentialState.Custom,
        webdavPassword: DiagnosticReport.CredentialState = DiagnosticReport.CredentialState.Cleared,
        eiaKey: DiagnosticReport.CredentialState = DiagnosticReport.CredentialState.BuiltIn,
        syncEnabled: Boolean = true,
        lastPushAt: String? = "1998-12-20 21:14",
        crashes: List<DiagnosticReport.CrashHead> = emptyList(),
        crashTotal: Int = 0,
    ) = DiagnosticReport.Input(
        generatedAt = "1998-12-22 14:03:11",
        versionName = "9.0.0",
        versionCode = 3,
        buildType = "release",
        model = "22021211RC",
        androidRelease = "15",
        sdkInt = 35,
        widthPx = 1080,
        heightPx = 2400,
        widthDp = 393,
        heightDp = 873,
        densityDpi = 440,
        languageTag = "zh-TW",
        recordCount = recordCount,
        earliestDate = earliest,
        latestDate = latest,
        monthCount = months,
        webdavUrl = webdavUrl,
        webdavAccount = webdavAccount,
        webdavPassword = webdavPassword,
        eiaKey = eiaKey,
        syncEnabled = syncEnabled,
        lastPushAt = lastPushAt,
        oilCalendarCount = 0,
        oilCalendarFirst = null,
        oilCalendarLast = null,
        oilPrevArchive = null,
        oilNextArchive = null,
        oilAnchorSource = null,
        oilProbeStatus = null,
        oilProbeDataDate = null,
        oilProbeSampleDays = null,
        oilBaseDate = null,
        oilLatestSettled = null,
        oilStoredEffDates = emptyList(),
        oilStrandedCount = 0,
        oilGradeCounts = emptyList(),
        oilProvinceCoverage = emptyList(),
        oilYearCounts = emptyList(),
        oilHomeProvince = "GD",
        oilHomeGradeEffDates = emptyList(),
        oilAdjustWindow = null,
        oilAdjustEff = null,
        oilW1Row = "n/a",
        crashes = crashes,
        crashTotal = crashTotal,
    )

    @Test
    fun `sync state is spelled out both ways`() {
        assertEquals("yes", field(input(syncEnabled = true).render(), "enabled"))
        assertEquals("no", field(input(syncEnabled = false).render(), "enabled"))
    }

    @Test
    fun `a message continuation that starts with at is counted, not mistaken for a frame`() {
        // The leak this guards against: the whole record line sitting in a multi-line message, one line of which begins
        // with "at ". Only an indented line carrying a source location counts as a frame.
        val entry = "=== 1998-12-22 13:58:01 ===\n" +
            "thread=main\n" +
            "java.lang.IllegalStateException: row 3 failed\n" +
            "at 1996-03-01,95# 7.69,300,42000\n" +
            "\tat com.llpop.koil.data.csv.CsvImport.parse(CsvImport.kt:118)\n"

        val heads = DiagnosticReport.crashHeads(listOf(entry))

        assertEquals(1, heads.size)
        assertEquals(
            "the message counts both of its lines",
            "row 3 failed".length + 1 + "at 1996-03-01,95# 7.69,300,42000".length,
            heads[0].messageLength,
        )
        assertEquals(listOf("at com.llpop.koil.data.csv.CsvImport.parse(CsvImport.kt:118)"), heads[0].frames)

        val text = input(crashes = heads, crashTotal = 1).render()
        assertFalse(text.contains("1996-03-01"))
        assertFalse(text.contains("95#"))
    }

    @Test
    fun `a caused-by block never contributes frames`() {
        val entry = "=== 1998-12-22 13:58:01 ===\n" +
            "thread=main\n" +
            "java.lang.RuntimeException: outer\n" +
            "\tat com.llpop.koil.App.onCreate(App.kt:42)\n" +
            "Caused by: java.lang.IllegalStateException: inner detail\n" +
            "\tat com.llpop.koil.data.Records.save(Records.kt:77)\n"

        val heads = DiagnosticReport.crashHeads(listOf(entry))

        assertEquals(1, heads.size)
        assertEquals("java.lang.RuntimeException", heads[0].throwable)
        // Only the top-level frame: the nested one points at a different place and would mislead a reader
        assertEquals(listOf("at com.llpop.koil.App.onCreate(App.kt:42)"), heads[0].frames)

        val text = input(crashes = heads, crashTotal = 1).render()
        assertFalse(text.contains("Records.kt:77"))
        assertFalse(text.contains("inner detail"))
    }

    @Test
    fun `the frame run stops at an elision marker`() {
        val entry = "=== 1998-12-22 13:58:01 ===\n" +
            "thread=main\n" +
            "java.lang.RuntimeException: x\n" +
            "\tat com.llpop.koil.App.onCreate(App.kt:42)\n" +
            "\t... 12 more\n" +
            "\tat com.llpop.koil.Other.run(Other.kt:9)\n"

        val heads = DiagnosticReport.crashHeads(listOf(entry))

        assertEquals(listOf("at com.llpop.koil.App.onCreate(App.kt:42)"), heads[0].frames)
    }

    @Test
    fun `an entry with no throwable line yields no head and still renders`() {
        val entry = "=== 1998-12-22 13:58:01 ===\n" +
            "thread=main\n" +
            "\tat com.llpop.koil.App.onCreate(App.kt:42)\n"

        assertTrue(DiagnosticReport.crashHeads(listOf(entry)).isEmpty())

        // The count comes from the entries, the heads from the parse: an unparseable entry must not break the render
        val text = input(crashes = emptyList(), crashTotal = 1).render()
        assertEquals("1 (newest first, messages omitted)", field(text, "recorded"))
    }

    @Test
    fun `a throwable without a message is reported with a zero length`() {
        // Frames after a bare exception line, as an NPE with no message prints it
        val entry = "=== 1998-12-22 13:58:01 ===\n" +
            "thread=main\n" +
            "java.lang.NullPointerException\n" +
            "\tat com.llpop.koil.App.onCreate(App.kt:42)\n"

        val heads = DiagnosticReport.crashHeads(listOf(entry))

        assertEquals(1, heads.size)
        assertEquals("java.lang.NullPointerException", heads[0].throwable)
        assertEquals(0, heads[0].messageLength)
        assertEquals(listOf("at com.llpop.koil.App.onCreate(App.kt:42)"), heads[0].frames)
    }

    @Test
    fun `a message that starts on the next line is joined without a leading separator`() {
        // Blank line between throwable and continuation, then the continuation itself: both are skipped or joined, none
        // of them may end up counted twice or prefixed by a stray newline
        val entry = "=== 1998-12-22 13:58:01 ===\n" +
            "thread=main\n" +
            "java.lang.RuntimeException\n" +
            "\n" +
            "  row 3 has 7 columns\n"

        val heads = DiagnosticReport.crashHeads(listOf(entry))

        assertEquals("row 3 has 7 columns".length, heads[0].messageLength)
        assertEquals("java.lang.RuntimeException", heads[0].throwable)
        assertTrue(heads[0].frames.isEmpty())
    }

    @Test
    fun `a suppressed block after a frame never adds frames`() {
        val entry = "=== 1998-12-22 13:58:01 ===\n" +
            "thread=main\n" +
            "java.lang.RuntimeException: outer\n" +
            "\tat com.llpop.koil.App.onCreate(App.kt:42)\n" +
            "Suppressed: java.lang.IllegalStateException: inner\n" +
            "\tat com.llpop.koil.data.Records.save(Records.kt:77)\n"

        val heads = DiagnosticReport.crashHeads(listOf(entry))

        assertEquals(listOf("at com.llpop.koil.App.onCreate(App.kt:42)"), heads[0].frames)
    }

    // The two cases below reach `isNestedThrowable` itself. With a frame in between, the loop breaks on `isFrame`
    // first and never evaluates the nested check -- which is how the Suppressed branch above stayed uncovered even
    // though the case looked like it tested it. A suppressed exception with no stack of its own, printed directly
    // under the throwable, is the shape that does evaluate it. Delete either side of the `||` in `isNestedThrowable`
    // and one of these turns red.
    @Test
    fun `a suppressed exception printed right under the throwable counts as part of the message`() {
        val entry = "=== 1998-12-22 13:58:01 ===\n" +
            "thread=main\n" +
            "java.lang.RuntimeException: outer\n" +
            "Suppressed: java.lang.IllegalStateException: inner detail\n" +
            "\tat com.llpop.koil.data.Records.save(Records.kt:77)\n"

        val heads = DiagnosticReport.crashHeads(listOf(entry))

        assertEquals(1, heads.size)
        assertEquals("outer".length, heads[0].messageLength)
        assertTrue(heads[0].frames.isEmpty())

        val text = input(crashes = heads, crashTotal = 1).render()
        assertFalse(text.contains("inner detail"))
        assertFalse(text.contains("Records.kt:77"))
    }

    @Test
    fun `a caused-by line printed right under the throwable also ends the message`() {
        val entry = "=== 1998-12-22 13:58:01 ===\n" +
            "thread=main\n" +
            "java.lang.RuntimeException: outer\n" +
            "Caused by: java.lang.IllegalStateException: inner detail\n" +
            "\tat com.llpop.koil.data.Records.save(Records.kt:77)\n"

        val heads = DiagnosticReport.crashHeads(listOf(entry))

        assertEquals("outer".length, heads[0].messageLength)
        assertTrue(heads[0].frames.isEmpty())
    }

    @Test
    fun `a line with nothing before the colon yields no head`() {
        // The defensive branch: a colon-terminated line carries no class name to report
        val entry = "=== 1998-12-22 13:58:01 ===\n" +
            "thread=main\n" +
            ": orphan text\n"

        assertTrue(DiagnosticReport.crashHeads(listOf(entry)).isEmpty())
    }

    /** The value of a `label   value` row, matched on the exact label so `webdav url` cannot pick up another row */
    private fun field(text: String, label: String): String =
        text.lines()
            .map { it.trim() }
            .first { it.startsWith("$label ") && it.length > label.length }
            .removePrefix(label)
            .trim()

    @Test
    fun `records are reported as aggregates, never as rows`() {
        val text = input().render()

        assertEquals("412", field(text, "fuel records"))
        assertEquals("1996-03-02 .. 1998-12-19", field(text, "date range"))
        assertEquals("34", field(text, "months"))
        // There is no field for a record at all: these could only appear if the report gained a row-shaped section
        assertFalse(text.contains("mileage"))
        assertFalse(text.contains("litre"))
        assertFalse(text.contains("actualAmount"))
    }

    @Test
    fun `each credential row carries its own state and no value`() {
        val text = input(
            webdavUrl = DiagnosticReport.CredentialState.Custom,
            webdavAccount = DiagnosticReport.CredentialState.Cleared,
            webdavPassword = DiagnosticReport.CredentialState.Custom,
            eiaKey = DiagnosticReport.CredentialState.BuiltIn,
        ).render()

        assertEquals("custom", field(text, "webdav url"))
        assertEquals("cleared", field(text, "webdav account"))
        assertEquals("custom", field(text, "webdav password"))
        assertEquals("built-in default", field(text, "eia api key"))
    }

    @Test
    fun `a slot that was never filled reads as the built-in default, not as cleared`() {
        val text = input(
            webdavUrl = DiagnosticReport.CredentialState.BuiltIn,
            webdavAccount = DiagnosticReport.CredentialState.BuiltIn,
            webdavPassword = DiagnosticReport.CredentialState.BuiltIn,
            eiaKey = DiagnosticReport.CredentialState.BuiltIn,
        ).render()

        assertEquals("built-in default", field(text, "webdav url"))
        assertEquals("built-in default", field(text, "webdav account"))
        assertEquals("built-in default", field(text, "webdav password"))
        assertEquals("built-in default", field(text, "eia api key"))
    }

    @Test
    fun `a slot the user emptied reads as cleared, because that is why sync stops working`() {
        val text = input(
            webdavUrl = DiagnosticReport.CredentialState.Custom,
            webdavAccount = DiagnosticReport.CredentialState.Cleared,
            webdavPassword = DiagnosticReport.CredentialState.Cleared,
            eiaKey = DiagnosticReport.CredentialState.Cleared,
        ).render()

        assertEquals("cleared", field(text, "webdav account"))
        assertEquals("cleared", field(text, "webdav password"))
        assertEquals("cleared", field(text, "eia api key"))
    }

    @Test
    fun `an empty database says none instead of an empty date range`() {
        val text = input(recordCount = 0, earliest = null, latest = null, months = 0).render()

        assertEquals("0", field(text, "fuel records"))
        assertEquals("none", field(text, "date range"))
        assertFalse(text.contains("null"))
    }

    @Test
    fun `a crash keeps its class and frames but never its message`() {
        val message = "Row 3 has 7 columns: 1996-03-01,95# 7.69,300,42000"
        val entry = "=== 1998-12-22 13:58:01 ===\n" +
            "thread=main\n" +
            "java.lang.IllegalArgumentException: $message\n" +
            "\tat com.llpop.koil.data.csv.CsvImport.parse(CsvImport.kt:118)\n" +
            "\tat com.llpop.koil.data.csv.CsvImport.import(CsvImport.kt:64)\n" +
            "\tat com.llpop.koil.ui.screen.SettingsScreenKt.importLambda(SettingsScreen.kt:410)\n" +
            "\tat androidx.compose.runtime.Recomposer.applyChanges(Recomposer.kt:1234)\n"

        val heads = DiagnosticReport.crashHeads(listOf(entry))

        assertEquals(1, heads.size)
        assertEquals("java.lang.IllegalArgumentException", heads[0].throwable)
        assertEquals(message.length, heads[0].messageLength)
        assertEquals("at most the configured frame count", 3, heads[0].frames.size)

        val text = input(crashes = heads, crashTotal = 1).render()
        assertTrue(text.contains("java.lang.IllegalArgumentException (message ${message.length} chars, omitted)"))
        assertTrue(text.contains("at com.llpop.koil.data.csv.CsvImport.parse(CsvImport.kt:118)"))
        // The whole point: nothing from the message body reaches the report, not even its first CSV field
        assertFalse(text.contains("95#"))
        assertFalse(text.contains("1996-03-01"))
        assertFalse(text.contains("42000"))
    }

    @Test
    fun `at most three crashes are kept`() {
        val entries = (1..5).map { index ->
            "=== 1998-12-2$index ===\nthread=main\njava.lang.RuntimeException: failure $index"
        }

        val heads = DiagnosticReport.crashHeads(entries)

        assertEquals(3, heads.size)
        assertTrue(heads.all { it.throwable == "java.lang.RuntimeException" })
        assertTrue(heads.all { it.frames.isEmpty() })

        val text = input(crashes = heads, crashTotal = 5).render()
        assertEquals("5 (newest first, messages omitted)", field(text, "recorded"))
    }

    @Test
    fun `no crash log reads as none recorded`() {
        val text = input(crashes = emptyList(), crashTotal = 0).render()

        assertTrue(text.contains("none recorded"))
    }

    @Test
    fun `device and app identity are reported without anything unique to the install`() {
        val text = input().render()

        assertEquals("9.0.0 (versionCode 3)", field(text, "version"))
        assertEquals("22021211RC", field(text, "model"))
        assertEquals("15 (API 35)", field(text, "android"))
        assertEquals("1080x2400 px, 393x873 dp, 440 dpi", field(text, "display"))
        assertEquals("zh-TW", field(text, "language"))
        // The input has no field for a hardware identifier, so this is a schema guarantee rather than a formatting one
        assertFalse(text.contains("IMEI"))
    }
}
