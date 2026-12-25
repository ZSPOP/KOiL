package com.llpop.koil

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.util.ExportHelper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.annotation.Config
import java.io.File

/**
 * Export into the public Downloads directory (Robolectric + a fake MediaStore provider).
 *
 * Neither of this path's two real failures is "the file was not created":
 * 1) a 0-byte entry left behind after a failed write (one more piece of junk per failure);
 * 2) once the system renames a same-named file to `xxx(1).csv`, the hint still shows the user's original name,
 *    so the user follows the hint into Downloads and cannot find it.
 * So this verifies the written content, the "roll back on failure" behaviour and "getting the real filename back".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class ExportHelperRobolectricTest {

    /** Implements only the handful of methods the export uses; the content lands in a real file under a temp directory */
    private class FakeMediaProvider(private val root: File) : ContentProvider() {
        val names = mutableMapOf<Uri, String>()
        var failOpen = false
        private var seq = 0

        override fun onCreate() = true

        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            seq++
            val u = Uri.withAppendedPath(uri, seq.toString())
            names[u] = values?.getAsString(MediaStore.Downloads.DISPLAY_NAME).orEmpty()
            pending[u] = values?.getAsInteger(MediaStore.Downloads.IS_PENDING) ?: 0
            return u
        }

        val pending = mutableMapOf<Uri, Int>()

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            if (failOpen) throw java.io.FileNotFoundException("boom")
            val f = File(root, "f${uri.lastPathSegment}")
            return ParcelFileDescriptor.open(
                f,
                ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or
                    ParcelFileDescriptor.MODE_TRUNCATE,
            ).also { files[uri] = f }
        }

        val files = mutableMapOf<Uri, File>()

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            val cursor = MatrixCursor(arrayOf(MediaStore.Downloads.DISPLAY_NAME))
            cursor.addRow(arrayOf(names[uri]))
            return cursor
        }

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            values?.getAsInteger(MediaStore.Downloads.IS_PENDING)?.let { pending[uri] = it }
            return 1
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            names.remove(uri)
            files.remove(uri)?.delete()
            return 1
        }

        override fun getType(uri: Uri): String? = null
    }

    private lateinit var provider: FakeMediaProvider
    private lateinit var context: Context
    private lateinit var root: File

    /**
     * Register the fake provider.
     *
     * attachInfo must be called **before** registering: when handling a request a ContentProvider verifies that "the request uri's authority
     * matches its own authority", and the authority is copied in from ProviderInfo only during attachInfo.
     * With only registerProviderInternal the provider's authority is null,
     * and openOutputStream throws a SecurityException at that check (the symptom is an export that always returns null).
     */
    private fun register(provider: ContentProvider) {
        provider.attachInfo(
            context,
            ProviderInfo().apply {
                authority = MediaStore.AUTHORITY
                exported = true
            },
        )
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, provider)
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        root = File(context.cacheDir, "media").apply { mkdirs() }
        provider = FakeMediaProvider(root)
        register(provider)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `a successful write returns a browsable path and the content lands on disk`() {
        val path = ExportHelper.saveToDownloads(context, "KOiL-records-1.csv", "\u65E5\u671F,\u91CC\u7A0B\n")

        assertEquals("Download/KOiL/KOiL-records-1.csv", path)
        val written = provider.files.values.single().readText()
        assertEquals("\u65E5\u671F,\u91CC\u7A0B\n", written)
        // IS_PENDING must be reset, otherwise the file manager cannot see it (the system hides pending files)
        assertTrue(provider.pending.values.all { it == 0 })
    }

    @Test
    fun `after a system rename the hint uses the real filename`() {
        // simulating MediaStore's automatic rename on a duplicate name: DISPLAY_NAME is swapped for xxx(1).csv on insert
        val renamed = object : ContentProvider() {
            override fun onCreate() = true
            override fun insert(uri: Uri, values: ContentValues?): Uri {
                val u = Uri.withAppendedPath(uri, "99")
                provider.names[u] = "KOiL-records-1(1).csv"
                return u
            }
            override fun openFile(uri: Uri, mode: String) = provider.openFile(uri, mode)
            override fun query(
                uri: Uri, projection: Array<out String>?,
                selection: String?, selectionArgs: Array<out String>?, sortOrder: String?,
            ): Cursor = MatrixCursor(arrayOf(MediaStore.Downloads.DISPLAY_NAME)).apply {
                addRow(arrayOf("KOiL-records-1(1).csv"))
            }
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 1
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 1
            override fun getType(uri: Uri) = null
        }
        register(renamed)

        val path = ExportHelper.saveToDownloads(context, "KOiL-records-1.csv", "x")

        assertEquals("Download/KOiL/KOiL-records-1(1).csv", path)
    }

    @Test
    fun `a failed output-stream open rolls back the row just inserted`() {
        provider.failOpen = true

        assertNull(ExportHelper.saveToDownloads(context, "KOiL-records-1.csv", "x"))
        // a 0-byte row must not be left behind: that is exactly where "one extra empty file per failure" comes from
        assertTrue(provider.names.isEmpty())
    }

    @Test
    fun `an outright insert failure returns null without throwing`() {
        val empty = object : ContentProvider() {
            override fun onCreate() = true
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?) = null
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
            override fun getType(uri: Uri) = null
            override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = throw java.io.FileNotFoundException()
        }
        register(empty)

        assertNull(ExportHelper.saveToDownloads(context, "x.json", "{}"))
    }
}
