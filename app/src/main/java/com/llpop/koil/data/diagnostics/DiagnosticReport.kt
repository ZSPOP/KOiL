package com.llpop.koil.data.diagnostics

/**
 * The text of the diagnostic report: a snapshot of the environment plus what the app holds in aggregate,
 * meant to be reviewed on screen and then copied into a chat.
 *
 * The redaction rules are structural, not a matter of careful formatting -- there is simply nothing here that
 * could carry private data:
 * - fuel records contribute a count, a date range and a month count, never a row;
 * - credentials contribute one of three states -- built-in default, custom, cleared -- never a value, not even masked;
 * - a crash contributes its exception class and stack frames, never its message: a CSV parse failure routinely
 *   puts the whole record line into the message, so the message is dropped and only its length is reported.
 *
 * Pure string building with everything device-specific arriving through [Input], so these rules are unit tested
 * off-device instead of being spot-checked by eye on a phone.
 */
object DiagnosticReport {

    /**
     * What a credential slot holds, as a state rather than a boolean.
     *
     * "Is it set" cannot tell "the user cleared this on purpose" from "the user never touched it", and those two read
     * opposite to whoever is debugging: the first means sync is broken by an empty value, the second means the built-in
     * default is in force and is perfectly fine. So the report keeps three states and never collapses them.
     */
    enum class CredentialState {
        /** No value of the user's own; the built-in default is in force */
        BuiltIn,

        /** The user supplied their own value */
        Custom,

        /** The user emptied a slot they had filled before, so nothing is in force and sync cannot connect */
        Cleared,
    }

    /** One crash, reduced to what can be safely shared */
    data class CrashHead(
        /** Throwable class as the stack trace spells it, e.g. `java.lang.IllegalArgumentException` */
        val throwable: String,
        /** Character count of the message; the text itself is deliberately discarded */
        val messageLength: Int,
        val frames: List<String>,
    )

    data class Input(
        val generatedAt: String,
        val versionName: String,
        val versionCode: Int,
        val buildType: String,
        val model: String,
        val androidRelease: String,
        val sdkInt: Int,
        val widthPx: Int,
        val heightPx: Int,
        val widthDp: Int,
        val heightDp: Int,
        val densityDpi: Int,
        val languageTag: String,
        val recordCount: Int,
        val earliestDate: String?,
        val latestDate: String?,
        val monthCount: Int,
        val webdavUrl: CredentialState,
        val webdavAccount: CredentialState,
        val webdavPassword: CredentialState,
        val eiaKey: CredentialState,
        val syncEnabled: Boolean,
        val lastPushAt: String?,
        val oilCalendarCount: Int,
        val oilCalendarFirst: String?,
        val oilCalendarLast: String?,
        val oilPrevArchive: String?,
        val oilNextArchive: String?,
        val oilAnchorSource: String?,
        val oilProbeStatus: String?,
        val oilProbeDataDate: String?,
        val oilProbeSampleDays: Int?,
        val oilProbeIncHttp: Int? = null,
        val oilProbeIncPoints: Int? = null,
        val oilProbeIncReleaseRaw: String? = null,
        val oilProbeIncReleaseValidated: String? = null,
        val oilBaseDate: String?,
        val oilLatestSettled: String?,
        val oilStoredEffDates: List<String>,
        val oilStrandedCount: Int,
        val oilGradeCounts: List<String>,
        val oilProvinceCoverage: List<String>,
        val oilYearCounts: List<String>,
        val oilHomeProvince: String,
        val oilHomeGradeEffDates: List<String>,
        val oilAdjustWindow: String?,
        val oilAdjustEff: String?,
        val oilW1Row: String,
        /** Up to three, newest first */
        val crashes: List<CrashHead>,
        /** How many entries the on-device log holds in total */
        val crashTotal: Int,
    ) {

        fun render(): String = buildString {
            appendLine("KOiL diagnostic report")
            appendLine(generatedAt)
            appendLine()

            appendLine("[app]")
            row("version", "$versionName (versionCode $versionCode)")
            row("build", buildType)
            appendLine()

            appendLine("[device]")
            row("model", model)
            row("android", "$androidRelease (API $sdkInt)")
            row("display", "${widthPx}x$heightPx px, ${widthDp}x$heightDp dp, $densityDpi dpi")
            row("language", languageTag)
            appendLine()

            appendLine("[data]")
            row("fuel records", recordCount.toString())
            row("date range", if (recordCount == 0 || earliestDate == null || latestDate == null) {
                "none"
            } else {
                "$earliestDate .. $latestDate"
            })
            row("months", monthCount.toString())
            appendLine()

            appendLine("[credentials]")
            row("webdav url", credentialLabel(webdavUrl))
            row("webdav account", credentialLabel(webdavAccount))
            row("webdav password", credentialLabel(webdavPassword))
            row("eia api key", credentialLabel(eiaKey))
            appendLine()

            appendLine("[sync]")
            row("enabled", if (syncEnabled) "yes" else "no")
            row("last push", lastPushAt ?: "never")
            appendLine()

            appendLine("[oil-calendar]")
            row("calendar count", oilCalendarCount.toString())
            row("calendar first", oilCalendarFirst ?: "none")
            row("calendar last", oilCalendarLast ?: "none")
            row("prev archive", oilPrevArchive ?: "none")
            row("next archive", oilNextArchive ?: "none")
            row("anchor source", oilAnchorSource ?: "none")
            row("probe", oilProbeText())
            row("eia increment", oilIncText())
            row("base date", oilBaseDate ?: "none")
            row("latest settled", oilLatestSettled ?: "none")
            row("stored eff dates", if (oilStoredEffDates.isEmpty()) "none" else oilStoredEffDates.joinToString(", "))
            row("stranded rows", oilStrandedCount.toString())
            row("grade rows", if (oilGradeCounts.isEmpty()) "none" else oilGradeCounts.joinToString(", "))
            row("province periods", if (oilProvinceCoverage.isEmpty()) "none" else oilProvinceCoverage.joinToString(", "))
            row("rounds by year", if (oilYearCounts.isEmpty()) "none" else oilYearCounts.joinToString(", "))
            row("home province", oilHomeProvince)
            row("home 92 eff dates", if (oilHomeGradeEffDates.isEmpty()) "none" else oilHomeGradeEffDates.joinToString(", "))
            row("adjust window", oilAdjustWindow ?: "none")
            row("adjust eff", oilAdjustEff ?: "none")
            row("w1 row", oilW1Row)
            appendLine()

            appendLine("[crashes]")
            if (crashTotal == 0) {
                appendLine("  none recorded")
            } else {
                row("recorded", "$crashTotal (newest first, messages omitted)")
                crashes.forEachIndexed { index, crash ->
                    appendLine("  ${index + 1}. ${crash.throwable} (message ${crash.messageLength} chars, omitted)")
                    crash.frames.forEach { frame -> appendLine("     $frame") }
                }
            }
        }

        private fun StringBuilder.row(label: String, value: String) {
            appendLine("  " + label.padEnd(16) + value)
        }

        private fun oilProbeText(): String = when {
            oilProbeStatus == null -> "none"
            else -> listOfNotNull(oilProbeStatus, oilProbeDataDate, oilProbeSampleDays?.toString())
                .joinToString(" ")
        }

        private fun oilIncText(): String {
            if (oilProbeIncHttp == null && oilProbeIncPoints == null) return "none"
            return listOfNotNull(
                oilProbeIncHttp?.let { "http=$it" },
                oilProbeIncPoints?.let { "points=$it" },
                oilProbeIncReleaseRaw?.let { "release_raw=$it" },
                oilProbeIncReleaseValidated?.let { "release=$it" },
            ).joinToString(" ")
        }

        private fun credentialLabel(state: CredentialState) = when (state) {
            CredentialState.BuiltIn -> "built-in default"
            CredentialState.Custom -> "custom"
            // Spelled out rather than "not set": the reader has to know a value was wiped, not merely never filled in
            CredentialState.Cleared -> "cleared"
        }
    }

    /**
     * Reduce the newest [limit] crash entries to shareable heads.
     *
     * Entry layout is written by CrashReporter: a `=== <time> ===` header, a `thread=` line, then whatever
     * `printStackTrace` produced -- the throwable's own line, its message, the frames, then any `Caused by:` blocks.
     *
     * Two rules keep the message body out of the report:
     * - a frame is recognised by its indentation *and* a source location in parentheses, not by a bare `at ` prefix, so a
     *   message whose continuation happens to start with `at ` cannot pose as one;
     * - frames are only taken as the consecutive run directly after the throwable, stopping at the first other line, so a
     *   `Caused by:` block can never contribute frames that would point the reader at the wrong place.
     *
     * A multi-line message is counted in full and never kept: [CrashHead.messageLength] covers the throwable line's
     * message plus its continuation lines, which is also why the number is reported rather than the text.
     */
    fun crashHeads(entries: List<String>, limit: Int = 3, maxFrames: Int = 3): List<CrashHead> =
        entries.asSequence().take(limit).mapNotNull { parseEntry(it, maxFrames) }.toList()

    private fun parseEntry(entry: String, maxFrames: Int): CrashHead? {
        val lines = entry.lines()
        val throwableIndex = lines.indexOfFirst(::isThrowableLine)
        if (throwableIndex < 0) return null

        val throwableLine = lines[throwableIndex].trim()
        val throwable = throwableLine.substringBefore(':').trim()
        if (throwable.isEmpty()) return null

        // The message is measured, not kept -- including continuation lines, which printStackTrace prints unindented
        val message = StringBuilder(
            if (throwableLine.contains(':')) throwableLine.substringAfter(':').trim() else "",
        )
        var index = throwableIndex + 1
        while (index < lines.size) {
            val raw = lines[index]
            if (isFrame(raw) || isNestedThrowable(raw) || isElided(raw)) break
            val text = raw.trim()
            if (text.isNotEmpty()) {
                if (message.isNotEmpty()) message.append('\n')
                message.append(text)
            }
            index++
        }

        // The top-level run only: the loop stops at the first non-frame line, so nothing under `Caused by:` gets in
        val frames = ArrayList<String>(maxFrames)
        while (index < lines.size && frames.size < maxFrames) {
            val raw = lines[index]
            if (!isFrame(raw)) break
            frames += raw.trim()
            index++
        }

        return CrashHead(throwable = throwable, messageLength = message.length, frames = frames)
    }

    private fun isThrowableLine(line: String): Boolean {
        val trimmed = line.trim()
        return trimmed.isNotEmpty() &&
            !trimmed.startsWith("===") && !trimmed.startsWith("thread=") &&
            !isFrame(line) && !isNestedThrowable(line) && !isElided(line)
    }

    // Indented, and carrying a source location: the parentheses are what a message line starting with "at " lacks
    private val framePattern = Regex("""^\s+at\s+\S.*\(.*\)$""")

    private fun isFrame(line: String): Boolean = framePattern.matches(line.trimEnd())

    private fun isNestedThrowable(line: String): Boolean {
        val trimmed = line.trim()
        return trimmed.startsWith("Caused by:") || trimmed.startsWith("Suppressed:")
    }

    private fun isElided(line: String): Boolean = line.trim().startsWith("... ")
}
