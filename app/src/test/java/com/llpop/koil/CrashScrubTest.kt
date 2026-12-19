package com.llpop.koil

import com.llpop.koil.util.CrashReporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Crash log path scrubbing ([CrashReporter.scrubPaths]).
 *
 * Covered: the local private directory, the `/data/data` symlink spelling, the external-storage user id, other apps' paths not being harmed, idempotence.
 * These are the only surfaces that leak when "the user sends crashes.txt out for help".
 */
class CrashScrubTest {

    private val appDir = "/data/user/0/com.llpop.koil/files"

    @Test
    fun `the local private directory is replaced with a placeholder`() {
        val raw = "java.io.FileNotFoundException: $appDir/crashes.log (No such file or directory)"
        val out = CrashReporter.scrubPaths(raw, appDir)
        assertFalse(out.contains(appDir))
        assertTrue(out.contains("<app-data>/crashes.log"))
    }

    @Test
    fun `the data data form of a package path is normalized too`() {
        val out = CrashReporter.scrubPaths(
            "at a.b(Foo.kt:1) open /data/data/com.llpop.koil/databases/KOiL.db",
            appDir,
        )
        assertFalse(out.contains("com.llpop.koil/databases"))
        assertTrue(out.contains("/data/<pkg>/databases/KOiL.db"))
    }

    @Test
    fun `the external-storage user id is normalized`() {
        val out = CrashReporter.scrubPaths("/storage/emulated/0/Download/KOiL-crash.txt", appDir)
        assertEquals("/storage/emulated/<user>/Download/KOiL-crash.txt", out)
    }

    @Test
    fun `an empty appDir neither crashes nor changes the content`() {
        val raw = "java.lang.IllegalStateException: boom"
        assertEquals(raw, CrashReporter.scrubPaths(raw, ""))
    }

    @Test
    fun `text without a path is returned verbatim`() {
        val raw = "java.lang.NullPointerException\n\tat com.llpop.koil.Foo.bar(Foo.kt:42)"
        assertEquals(raw, CrashReporter.scrubPaths(raw, appDir))
    }

    @Test
    fun `data paths outside the app sandbox are not harmed`() {
        // /data/local/tmp is a shell-writable directory belonging to no app sandbox, kept as-is
        val raw = "open failed: EACCES /data/local/tmp/x"
        assertTrue(CrashReporter.scrubPaths(raw, appDir).contains("/data/local/tmp/x"))
    }

    @Test
    fun `repeated scrubbing leaves the result unchanged`() {
        val raw = "at x $appDir/a.txt"
        val once = CrashReporter.scrubPaths(raw, appDir)
        assertEquals(once, CrashReporter.scrubPaths(once, appDir))
    }
}
