package com.llpop.koil

import android.app.Application
import android.util.Log
import com.llpop.koil.util.bestEffort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * Pins the "no silent failure" rule of [bestEffort] (audit item B1).
 *
 * The helper used to swallow failures without a trace, which was deliberate: it is called on paths taken every launch,
 * so a log line there could become noise. The cost only showed up when something actually broke -- a shortcut that was
 * never published, an export row that was never deleted -- and nothing anywhere recorded it. The contract now is
 * "swallowed, but exactly one WARN line", and both halves are asserted here: a test that only checked "does not throw"
 * would pass just as well with the log line quietly deleted again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class BestEffortLoggingTest {

    @Test
    fun `a failing block does not throw and leaves exactly one warning`() {
        ShadowLog.clear()
        bestEffort { error("side effect failed") }
        val warnings = ShadowLog.getLogs().filter { it.type == Log.WARN && it.tag == "BestEffort" }
        assertEquals(1, warnings.size)
        // The message has to carry the cause: a bare "failed" would still leave the next reader guessing
        assertTrue(warnings.single().msg.contains("IllegalStateException"))
    }

    @Test
    fun `a successful block logs nothing`() {
        ShadowLog.clear()
        bestEffort { /* nothing to do */ }
        assertEquals(emptyList<ShadowLog.LogItem>(), ShadowLog.getLogs().filter { it.tag == "BestEffort" })
    }
}
