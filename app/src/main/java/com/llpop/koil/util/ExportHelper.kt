package com.llpop.koil.util

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore

/**
 * Export file storage helper: saves exported content to a public location **the user can browse** (never the app-private files directory).
 * minSdk 33: everything goes through MediaStore into public Download/KOiL/ (no permission needed, visible to the system file manager).
 * Returns a user-browsable path description (e.g. Download/KOiL/xxx.csv); null on failure.
 *
 * Implementation notes:
 * 1) Mark the write with IS_PENDING so the file manager never sees a 0-byte or half-written file;
 * 2) delete the MediaStore row just inserted when the write fails, so no empty file is left behind (otherwise every failure adds a 0-byte entry).
 */
object ExportHelper {

    fun saveToDownloads(context: Context, fileName: String, content: String): String? {
        val resolver = context.contentResolver
        var inserted: Uri? = null
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType(fileName))
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/KOiL")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            inserted = uri
            val stream = resolver.openOutputStream(uri)
            if (stream == null) {
                resolver.delete(uri, null, null)
                return null
            }
            stream.use { it.write(content.toByteArray(Charsets.UTF_8)) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            // MediaStore renames a duplicate to "xxx(1).csv", so the reported path must use the real DISPLAY_NAME
            val actualName = runCatching {
                resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }
            }.getOrNull() ?: fileName
            "Download/KOiL/$actualName"
        } catch (e: Exception) {
            // Do not swallow the failure reason: callers only see null and show "export failed", and without this log diagnosis is guesswork
            android.util.Log.w("KOiL", "export failed: ${e.javaClass.simpleName} ${e.message}")
            inserted?.let { bestEffort { resolver.delete(it, null, null) } }
            null
        }
    }

    private fun mimeType(fileName: String): String = when {
        fileName.endsWith(".csv", ignoreCase = true) -> "text/csv"
        fileName.endsWith(".json", ignoreCase = true) -> "application/json"
        else -> "application/octet-stream"
    }
}
