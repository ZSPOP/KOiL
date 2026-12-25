package com.llpop.koil.util

import com.llpop.koil.util.TimeFormats
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Global uncaught-exception handler (local crash log).
 *
 * **Accumulated locally + viewable and exportable from the settings page**.
 * - The crashing thread does one thing: **append** this report to crashes.log in the private directory (one small write, milliseconds),
 *   with no cleanup or cross-process work -- any of that can be cut short by process reclamation at the crash site;
 * - the next launch trims the accumulated log to the latest [MAX_ENTRIES] entries on an IO thread (the oldest are pushed out);
 * - nothing is written to the download directory automatically (invisible to the user and it takes up space); the settings page's
 *   "crash log" entry views it / exports it to the download directory in one tap / clears it.
 * - the log stays in the phone's private directory and is uploaded nowhere.
 */
object CrashReporter {
    private const val LOG_FILE_NAME = "crashes.log"
    private const val EXPORT_FILE_NAME = "KOiL-crash.txt"

    /** Maximum number of entries kept locally; the oldest are pushed out beyond it */
    const val MAX_ENTRIES = 10

    private fun logFile(context: Context) = File(context.applicationContext.filesDir, LOG_FILE_NAME)

    /**
     * Install the global handler (as early as possible in Application.onCreate, covering crashes during startup).
     * The crash site permits exactly one appendText: a stack trace is usually tens of KB and completes in milliseconds.
     */
    fun install(context: Context) {
        val file = logFile(context)
        val appDir = context.applicationContext.filesDir.absolutePath
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            bestEffort {
                file.appendText(buildReport(thread, throwable, appDir))
            }
            prev?.uncaughtException(thread, throwable) ?: run {
                throwable.printStackTrace()
            }
        }
    }

    /** Startup maintenance (must run on a background thread / IO coroutine): trim the accumulated log to the latest MAX_ENTRIES entries. */
    fun trim(context: Context) {
        val log = logFile(context)
        bestEffort {
            if (!log.exists()) return
            val entries = splitEntries(log.readText())
            if (entries.size > MAX_ENTRIES) {
                log.writeText(entries.takeLast(MAX_ENTRIES).joinToString(""))
            }
        }
    }

    /** Read the whole log (possibly an empty string). Used by the settings page */
    fun readLogs(context: Context): String =
        runCatching { logFile(context).takeIf { it.exists() }?.readText().orEmpty() }.getOrDefault("")

    /**
     * Read crash entries one by one (newest -> oldest). The settings dialog shows one at a time, and this is what pages through them.
     * The file is appended in time order, so it is reversed here and the dialog opens on the latest crash.
     */
    fun readEntries(context: Context): List<String> =
        splitEntries(readLogs(context)).reversed()

    /** Clear the log. Used by the settings page's "clear" */
    fun clear(context: Context) {
        bestEffort { logFile(context).delete() }
    }

    /**
     * Export the whole log to the public Downloads directory (MediaStore needs no permission from Android 10+), file name KOiL-crash.txt.
     * Returns whether the write succeeded; on failure the local log is left untouched so the user can retry.
     */
    fun exportToDownloads(context: Context): Boolean {
        val text = readLogs(context)
        if (text.isBlank()) return false
        return writeToDownloads(context, text)
    }

    private fun splitEntries(text: String): List<String> =
        // split on the leading "=== " consumes the separator text, so a fragment never carries the prefix -- the prepend branch always applies, no check needed
        text.split(Regex("(?m)^=== ")).filter { it.isNotBlank() }.map { "=== $it" }

    private fun buildReport(thread: Thread, throwable: Throwable, appDir: String): String {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        return buildString {
            appendLine()
            // Timestamps are for cross-device comparison: fixed US digit shapes, so the system locale cannot switch them to another numeral system
            appendLine("=== ${TimeFormats.second()} ===")
            appendLine("thread=${thread.name}")
            append(scrubPaths(sw.toString(), appDir))
        }
    }

    /**
     * Redact absolute paths on this device.
     *
     * The log supports one-tap export to the download directory, and what the user exports usually goes into a group chat asking for help: a stack trace's
     * `/data/user/0/<package>/files/...` also exposes the private directory layout on the device. Paths add nothing to diagnosis
     * (the same crash looks the same on any device), and a placeholder is better for cross-device comparison.
     */
    internal fun scrubPaths(text: String, appDir: String): String {
        var out = text
        if (appDir.isNotBlank()) out = out.replace(appDir, "<app-data>")
        // /data/data/<pkg> is a symlink to /data/user/0/<pkg>, so both spellings must be normalised
        out = out.replace(Regex("""/data/(?:user/\d+|data)/[A-Za-z0-9_.]+"""), "/data/<pkg>")
        out = out.replace(Regex("""/storage/emulated/\d+"""), "/storage/emulated/<user>")
        return out
    }

    /** Write the public Downloads directory (MediaStore needs no permission from Android 10+). Returns whether the write succeeded */
    private fun writeToDownloads(context: Context, text: String): Boolean {
        val resolver = context.contentResolver
        val downloadsUri = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        // Clear any existing export with the same name first (the system turns a duplicate insert into (1)(2)... and they pile up), keeping only the latest
        bestEffort {
            resolver.query(
                downloadsUri,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
                arrayOf(EXPORT_FILE_NAME),
                null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    resolver.delete(ContentUris.withAppendedId(downloadsUri, id), null, null)
                }
            }
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, EXPORT_FILE_NAME)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            // As in ExportHelper: set IS_PENDING during the write so other apps and the media library never see a half-written file
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = runCatching { resolver.insert(downloadsUri, values) }.getOrNull() ?: return false
        val written = runCatching {
            resolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } != null
        }.getOrDefault(false)
        if (written) {
            bestEffort {
                resolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                    null,
                    null,
                )
            }
        }
        // A row was inserted but the write failed: delete that row so the download directory does not accumulate 0-byte placeholders
        if (!written) bestEffort { resolver.delete(uri, null, null) }
        return written
    }
}
