package com.llpop.koil.data.diagnostics

import com.llpop.koil.data.local.dao.DiagnosticTotals
import com.llpop.koil.util.AppClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/**
 * The step between reading the device and rendering the report.
 *
 * [DiagnosticCollector] needs a Context, Room, DataStore and the crash log, so nothing that lives there can be checked
 * off-device. Reading and assembling are split for exactly that reason: this covers which stored value becomes which
 * row, which is where a wrongly routed slot would hide. The state rules themselves are covered in
 * [DiagnosticCredentialsTest]; the formatting rules in [DiagnosticReportTest].
 *
 * Routing is covered by three cases whose four slots disagree in every pairwise combination: for each slot, the list of
 * states it takes across the three cases differs from every other slot's list, so swapping any two slots -- or feeding
 * one from the wrong source -- turns at least one assertion red. One case alone could never do that, since four slots
 * share only three states.
 */
class DiagnosticReadingsTest {

    private val defaultUrl = "https://dav.example.com/dav/koil_backup.json"
    private val defaultEiaKey = "BUILT-IN-KEY"

    private fun report(
        generatedAtMillis: Long = 1_766_400_000_000,
        totals: DiagnosticTotals = DiagnosticTotals(
            count = 412,
            earliest = "1996-03-02",
            latest = "1998-12-19",
            months = 34,
        ),
        urlOrDefault: String = defaultUrl,
        username: String = "",
        usernameEverSet: Boolean = true,
        usernameIsBuiltIn: Boolean = false,
        passwordStored: String = "",
        passwordEverSet: Boolean = false,
        eiaKeyOrDefault: String = defaultEiaKey,
        syncEnabled: Boolean = true,
        lastPushAt: Long = 1_766_000_000_000,
        crashEntries: List<String> = emptyList(),
    ) = assembleReport(
        DiagnosticReadings(
            generatedAtMillis = generatedAtMillis,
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
            totals = totals,
            urlOrDefault = urlOrDefault,
            defaultUrl = defaultUrl,
            username = username,
            usernameEverSet = usernameEverSet,
            usernameIsBuiltIn = usernameIsBuiltIn,
            passwordStored = passwordStored,
            passwordEverSet = passwordEverSet,
            eiaKeyOrDefault = eiaKeyOrDefault,
            defaultEiaKey = defaultEiaKey,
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
            crashEntries = crashEntries,
        ),
    )

    // State vectors across the three routing cases: url (custom, built-in, built-in), account (cleared, custom, built-in),
    // password (built-in, cleared, built-in), eia (custom, cleared, built-in). All four differ, so no slot can be swapped
    // for another and still satisfy every case. The closest pairs are url-eia (only case 2 differs) and password-eia
    // (only case 1); account-eia differs twice, in case 1 (cleared against custom) and case 2 (custom against cleared).

    @Test
    fun `routing case one, only the account slot is emptied`() {
        val text = report(
            urlOrDefault = "https://my.dav/x.json",
            // Blank but marked as set: the account was cleared, which is what breaks sync
            username = "",
            usernameEverSet = true,
            passwordStored = "",
            passwordEverSet = false,
            eiaKeyOrDefault = "USER-KEY",
        ).render()

        assertEquals("custom", field(text, "webdav url"))
        assertEquals("cleared", field(text, "webdav account"))
        assertEquals("built-in default", field(text, "webdav password"))
        assertEquals("custom", field(text, "eia api key"))
    }

    @Test
    fun `routing case two, only the password slot is emptied`() {
        val text = report(
            urlOrDefault = defaultUrl,
            username = "someone@example.com",
            usernameEverSet = true,
            usernameIsBuiltIn = false,
            // Blank but marked as set: cleared
            passwordStored = "",
            passwordEverSet = true,
            eiaKeyOrDefault = "",
        ).render()

        assertEquals("built-in default", field(text, "webdav url"))
        assertEquals("custom", field(text, "webdav account"))
        assertEquals("cleared", field(text, "webdav password"))
        assertEquals("cleared", field(text, "eia api key"))
    }

    @Test
    fun `routing case three, every slot holds the built-in value`() {
        val text = report(
            urlOrDefault = defaultUrl,
            // The built-in account stored explicitly, rather than never touched
            username = "kay",
            usernameEverSet = true,
            usernameIsBuiltIn = true,
            passwordStored = "",
            passwordEverSet = false,
            eiaKeyOrDefault = defaultEiaKey,
        ).render()

        assertEquals("built-in default", field(text, "webdav url"))
        assertEquals("built-in default", field(text, "webdav account"))
        assertEquals("built-in default", field(text, "webdav password"))
        assertEquals("built-in default", field(text, "eia api key"))
    }

    @Test
    fun `the aggregate query result reaches the data rows`() {
        // Non-zero on purpose: a hard-coded zero in the assembly would satisfy an empty-database fixture
        val text = report().render()

        assertEquals("412", field(text, "fuel records"))
        assertEquals("1996-03-02 .. 1998-12-19", field(text, "date range"))
        assertEquals("34", field(text, "months"))
    }

    @Test
    fun `an empty aggregate reads as no data rather than as an empty range`() {
        val text = report(
            totals = DiagnosticTotals(count = 0, earliest = null, latest = null, months = 0),
        ).render()

        assertEquals("0", field(text, "fuel records"))
        assertEquals("none", field(text, "date range"))
        assertEquals("0", field(text, "months"))
    }

    @Test
    fun `crash entries are reduced to heads, keeping class and frames and dropping the message`() {
        val entry = "=== 1998-12-22 13:58:01 ===\n" +
            "thread=main\n" +
            "java.lang.IllegalStateException: record line 1996-03-01,95# 7.69\n" +
            "\tat com.llpop.koil.App.onCreate(App.kt:42)\n"

        val text = report(crashEntries = listOf(entry, entry, entry, entry)).render()

        assertEquals("4 (newest first, messages omitted)", field(text, "recorded"))
        // Class and frame are asserted so an empty crash list cannot pass this case
        assertTrue(text.contains("java.lang.IllegalStateException"))
        assertTrue(text.contains("at com.llpop.koil.App.onCreate(App.kt:42)"))
        assertFalse(text.contains("95#"))
        assertFalse(text.contains("1996-03-01"))
    }

    @Test
    fun `an empty crash log prints no count, only the note`() {
        val text = report(crashEntries = emptyList()).render()

        assertEquals("none recorded", text.substringAfter("[crashes]").trim())
    }

    @Test
    fun `sync disabled is reported as no`() {
        val text = report(syncEnabled = false).render()

        assertEquals("no", field(text, "enabled"))
    }

    @Test
    fun `a last push time of zero reads as never`() {
        val text = report(lastPushAt = 0).render()

        assertEquals("never", field(text, "last push"))
    }

    @Test
    fun `timestamps use the app clock zone and the documented patterns`() {
        // Pinned to the epoch in UTC, so the expected strings follow from the pattern alone rather than from the machine
        AppClock.setTestClock(Clock.fixed(Instant.ofEpochMilli(1_000), ZoneId.of("UTC")))
        try {
            val text = report(generatedAtMillis = 0, lastPushAt = 1_000).render()

            assertEquals("1970-01-01 00:00:00", text.lines()[1])
            assertEquals("1970-01-01 00:00", field(text, "last push"))
        } finally {
            AppClock.setTestClock(null)
        }
    }

    /** The value of a `label   value` row, matched on the exact label */
    private fun field(text: String, label: String): String =
        text.lines()
            .map { it.trim() }
            .first { it.startsWith("$label ") && it.length > label.length }
            .removePrefix(label)
            .trim()
}
