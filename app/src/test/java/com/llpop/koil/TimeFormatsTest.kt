package com.llpop.koil

import com.llpop.koil.util.AppClock
import com.llpop.koil.util.TimeFormats
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/**
 * The two contracts of the unified time entry:
 * 1) [TimeFormats]'s UTC filename can be parsed back by itself (sync copies rely on filename ordering and display);
 * 2) once [AppClock] is injected, the formatted result follows the injected instant (otherwise "injectable" is decoration).
 */
class TimeFormatsTest {

    @After
    fun tearDown() = AppClock.setTestClock(null)

    @Test
    fun `the UTC filename stamp parses back verbatim`() {
        val instant = Instant.parse("1998-11-17T02:03:04.567Z")
        val stamp = TimeFormats.fileStampUtc(instant)

        assertEquals("19981117-020304-567", stamp)
        assertEquals(instant, TimeFormats.parseFileStampUtc(stamp))
    }

    @Test
    fun `a parse failure returns null rather than throwing`() {
        assertNull(TimeFormats.parseFileStampUtc("not-a-stamp"))
        assertNull(TimeFormats.parseFileStampUtc(""))
    }

    @Test
    fun `display uses the local time zone while the filename uses UTC`() {
        AppClock.setTestClock(Clock.fixed(Instant.parse("1998-11-17T02:03:04Z"), ZoneId.of("Asia/Shanghai")))

        // 10:03 local == 02:03 UTC
        assertEquals("11-17 10:03", TimeFormats.minute())
        assertEquals("1998-11-17 10:03:04", TimeFormats.second())
        assertEquals("19981117-020304", TimeFormats.fileStampUtc().substring(0, 15))
    }

    @Test
    fun `date formatting uses US digits and does not follow the system language`() {
        AppClock.setTestClock(Clock.fixed(Instant.parse("1998-01-05T00:00:00Z"), ZoneId.of("UTC")))
        // under an Arabic or Thai locale, following the system would turn this into another numeral system
        assertEquals("01-05 00:00", TimeFormats.minute())
        assertEquals("1998-01-05 00:00:00", TimeFormats.second())
    }
}
