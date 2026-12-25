package com.llpop.koil

import com.llpop.koil.data.update.formatReleaseDate
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The display format of the about page's "release date".
 *
 * The input comes from the compile-time `BuildConfig.KOIL_RELEASE_DATE`, and the output goes straight into a user-visible information row.
 * A parse failure must return the input verbatim: that row may show a raw ISO string, but must never go blank.
 */
class ReleaseDateTest {

    @Test
    fun `a standard ISO date stays ISO`() {
        assertEquals("1998-11-15", formatReleaseDate("1998-11-15"))
    }

    @Test
    fun `month and day stay zero padded so the column does not jitter`() {
        assertEquals("1998-01-01", formatReleaseDate("1998-01-01"))
        assertEquals("1998-12-31", formatReleaseDate("1998-12-31"))
    }

    @Test
    fun `a parse failure returns the input verbatim without throwing`() {
        listOf(
            "",
            "1998-11",
            "1998-11-15-extra",
            "not-a-date",
            "1998-13-15", // month out of range
            "1998-11-32", // day out of range
            "1998-11-xx", // not numeric
            "1998/11/15", // wrong separator
        ).forEach { raw ->
            assertEquals(raw, formatReleaseDate(raw))
        }
    }

    @Test
    fun `a Chinese locale reads the date in year-month-day order`() {
        assertEquals("1998\u5E7411\u670815\u65E5", formatReleaseDate("1998-11-15", chinese = true))
        assertEquals("1998\u5E7412\u670813\u65E5", formatReleaseDate("1998-12-13", chinese = true))
    }

    @Test
    fun `a Chinese locale never pads month or day`() {
        assertEquals("1998\u5E741\u67081\u65E5", formatReleaseDate("1998-01-01", chinese = true))
        assertEquals("1998\u5E749\u67089\u65E5", formatReleaseDate("1998-09-09", chinese = true))
    }

    @Test
    fun `a Chinese locale still returns unparseable input verbatim`() {
        assertEquals("not-a-date", formatReleaseDate("not-a-date", chinese = true))
        assertEquals("1998-13-15", formatReleaseDate("1998-13-15", chinese = true))
    }

    @Test
    fun `a two-digit year is rendered as-is — no padding, no century inference`() {
        // the implementation does not validate the year length: `26` is rendered as-is. The point is "26 is not padded to 1998" —
        // (in the output `26\u5E74` literally reads like AD 26, but that is just an unpadded two-digit year)
        assertEquals("26-11-15", formatReleaseDate("26-11-15"))
    }
}
