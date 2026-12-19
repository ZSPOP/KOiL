package com.llpop.koil

import com.llpop.koil.data.oil.CrudeOilEstimator
import com.llpop.koil.data.oil.KOiLEiaSpotTableParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Parsing and merge contract of the WPSR spot price table JSON.
 *
 * The risk in this code is not "it cannot parse" but **it parses yet is misaligned**: dates and prices off by one cell,
 * and the forecast quietly computes a plausible-looking wrong number with no error at all. So half the cases below verify
 * "rather return empty than return misaligned data".
 *
 * The fixture is the response captured verbatim on 2026-11-10 from
 * `https://www.eia.gov/petroleum/prices/data/12_series/D/PET_PRI_SPT_S1_D.json`
 * (about 2 KB, untrimmed), in which `RWTC` comes before `RBRTE` —
 * exactly what proves the code finds the row by key rather than by array index.
 */
class KOiLEiaSpotTableParserTest {

    private val realResponse = """{"table_name": "Spot Prices for Crude Oil and Petroleum Products", "table_units": "(Crude Oil in Dollars per Barrel, Products in Dollars per Gallon)", "release_date": "11/9/2026", "next_release_date": "11/10/2026", "thead": ["11/06/26", "11/05/26", "11/04/26", "11/03/26", "11/02/26", "10/30/26"], "tbody": [{"section": "Crude Oil", "data": {"RWTC": ["indent_0", "WTI - Cushing, Oklahoma", "1986 - 2026", "94.37", "94.05", "91.73", "99.64", "100.06", "107.56"], "RBRTE": ["indent_0", "Brent - Europe", "1987 - 2026", "97.83", "97.96", "91.84", "107.03", "107.39", "120.15"]}}, {"section": "Conventional Gasoline", "data": {"EER_EPMRU_PF4_Y35NY_DPG": ["indent_0", "New York Harbor, Regular", "1986 - 2026", "2.563", "2.568", "2.534", "2.728", "2.649", "2.968"], "EER_EPMRU_PF4_RGC_DPG": ["indent_0", "U.S. Gulf Coast, Regular", "1986 - 2026", "2.735", "2.713", "2.684", "2.903", "2.857", "3.238"]}}, {"section": "RBOB Regular Gasoline", "data": {"EER_EPMRR_PF4_Y05LA_DPG": ["indent_0", "Los Angeles", "2003 - 2026", "3.073", "3.123", "3.204", "3.433", "3.409", "3.766"]}}, {"section": "No. 2 Heating Oil", "data": {"EER_EPD2F_PF4_Y35NY_DPG": ["indent_0", "New York Harbor", "1986 - 2026", "4.252", "4.276", "4.127", "4.470", "4.322", "4.708"]}}, {"section": "Ultra-Low-Sulfur No. 2 Diesel Fuel", "data": {"EER_EPD2DXL0_PF4_Y35NY_DPG": ["indent_0", "New York Harbor", "2006 - 2026", "4.467", "4.639", "4.484", "4.823", "4.677", "4.876"], "EER_EPD2DXL0_PF4_RGC_DPG": ["indent_0", "U.S. Gulf Coast", "2006 - 2026", "4.305", "4.389", "4.187", "4.525", "4.397", "4.783"], "EER_EPD2DC_PF4_Y05LA_DPG": ["indent_0", "Los Angeles", "1996 - 2026", "4.535", "4.559", "4.494", "4.838", "4.690", "5.076"]}}, {"section": "Kerosene-Type Jet Fuel", "data": {"EER_EPJK_PF4_RGC_DPG": ["indent_0", "U.S. Gulf Coast", "1990 - 2026", "4.186", "4.162", "3.883", "4.198", "4.019", "4.379"]}}, {"section": "Propane", "data": {"EER_EPLLPA_PF4_Y44MB_DPG": ["indent_0", "Mont Belvieu, Texas", "1992 - 2026", "1.155", "1.128", "1.060", "1.195", "1.209", "1.285"]}}], "tfoot": []}"""

    /** The real EIA Brent spot series from 2026-10-01 to 2026-11-03 (everything the v2 API gives for that day) */
    private val v2Points = listOf(
        "2026-10-01" to 114.82, "2026-10-02" to 135.51, "2026-10-05" to 125.51,
        "2026-10-06" to 125.44, "2026-10-07" to 126.00, "2026-10-08" to 130.18,
        "2026-10-09" to 130.03, "2026-10-12" to 129.95, "2026-10-13" to 125.78,
        "2026-10-14" to 126.55, "2026-10-15" to 126.35, "2026-10-16" to 119.33,
        "2026-10-19" to 118.82, "2026-10-20" to 115.22, "2026-10-21" to 117.37,
        "2026-10-22" to 125.39, "2026-10-23" to 128.30, "2026-10-26" to 128.12,
        "2026-10-27" to 123.10, "2026-10-28" to 119.20, "2026-10-29" to 115.28,
        "2026-10-30" to 120.15, "2026-11-02" to 107.39, "2026-11-03" to 107.03,
    )

    // ---------- Parsing ----------

    @Test
    fun `the real response takes the RBRTE row by key and sorts by date ascending`() {
        val points = KOiLEiaSpotTableParser.parse(realResponse)
        assertEquals(
            listOf(
                "2026-10-30" to 120.15,
                "2026-11-02" to 107.39,
                "2026-11-03" to 107.03,
                "2026-11-04" to 91.84,
                "2026-11-05" to 97.96,
                "2026-11-06" to 97.83,
            ),
            points,
        )
    }

    @Test
    fun `the WTI row that comes first is not picked up`() {
        val points = KOiLEiaSpotTableParser.parse(realResponse)
        // the WTI values in the same columns are 94.37 / 99.64, and taking the row by index would mix them in
        assertTrue(points.none { it.second == 94.37 || it.second == 99.64 })
    }

    @Test
    fun `a row with fewer price columns than the header is dropped entirely`() {
        // 3 description columns + 2 prices = 5 against 6 dates, the column count does not match
        val body = """{"thead":["11/06/26","11/05/26","11/04/26","11/03/26","11/02/26","10/30/26"],""" +
            """"tbody":[{"data":{"RBRTE":["indent_0","Brent - Europe","1987 - 2026","97.83","97.96"]}}]}"""
        assertTrue(KOiLEiaSpotTableParser.parse(body).isEmpty())
    }

    @Test
    fun `a row with more price columns than the header is dropped entirely`() {
        // 3 + 4 = 7 against 6 dates: the extra cell shifts dates and prices as a whole,
        // and such a shift throws nothing and only computes wrong, so the row must be dropped rather than "tail-aligned and used anyway"
        val body = """{"thead":["11/06/26","11/05/26","11/04/26","11/03/26","11/02/26","10/30/26"],""" +
            """"tbody":[{"data":{"RBRTE":["indent_0","Brent - Europe","1987 - 2026","97.83","97.96","91.84","107.03"]}}]}"""
        assertTrue(KOiLEiaSpotTableParser.parse(body).isEmpty())
    }

    @Test
    fun `a row with a number in a description column is dropped entirely`() {
        // the first 3 columns should be indent class name / display name / year range; once they are numbers,
        // the column order has changed and the "price" taken by position is really something else
        val body = """{"thead":["11/06/26","11/05/26"],""" +
            """"tbody":[{"data":{"RBRTE":["1","2","3","97.83","97.96"]}}]}"""
        assertTrue(KOiLEiaSpotTableParser.parse(body).isEmpty())
    }

    @Test
    fun `an empty string for one day skips only that day, not the whole row`() {
        // the element is still there, only its value is empty: this is "a missing day", not "a structure mismatch", and the whole increment must not be dropped
        val body = realResponse.replace("\"91.84\"", "\"\"")
        val points = KOiLEiaSpotTableParser.parse(body)
        assertEquals(5, points.size)
        assertNull(points.firstOrNull { it.first == "2026-11-04" })
        assertEquals("2026-11-03" to 107.03, points.firstOrNull { it.first == "2026-11-03" })
    }

    @Test
    fun `a non-positive or non-numeric value for one day skips only that day`() {
        // the key assertion here is size == 5 with the other dates still present. Asserting only "11-04 is absent" would also pass
        // when the whole row is dropped (an empty table) — the previous version was falsely green exactly like that
        listOf("0", "-3.2", "n/a", "null").forEach { bad ->
            val points = KOiLEiaSpotTableParser.parse(realResponse.replace("\"91.84\"", "\"$bad\""))
            assertEquals("the value $bad should skip 11-04 only, not drop the whole row", 5, points.size)
            assertNull(points.firstOrNull { it.first == "2026-11-04" })
            assertEquals("2026-11-03" to 107.03, points.firstOrNull { it.first == "2026-11-03" })
            assertEquals("2026-11-06" to 97.83, points.firstOrNull { it.first == "2026-11-06" })
        }
    }

    @Test
    fun `a header with a single day returns one entry`() {
        val body = """{"thead":["11/06/26"],"tbody":[{"data":{"RBRTE":["indent_0","Brent","1987 - 2026","97.83"]}}]}"""
        assertEquals(listOf("2026-11-06" to 97.83), KOiLEiaSpotTableParser.parse(body))
    }

    @Test
    fun `a missing RBRTE row returns empty`() {
        val body = """{"thead":["11/06/26"],"tbody":[{"data":{"RWTC":["indent_0","WTI","1986 - 2026","94.37"]}}]}"""
        assertTrue(KOiLEiaSpotTableParser.parse(body).isEmpty())
    }

    @Test
    fun `non-JSON or an empty string returns empty without throwing`() {
        assertTrue(KOiLEiaSpotTableParser.parse("").isEmpty())
        assertTrue(KOiLEiaSpotTableParser.parse("<html>404</html>").isEmpty())
        assertTrue(KOiLEiaSpotTableParser.parse("""{"thead":[]}""").isEmpty())
    }

    // ---------- Release date ----------

    @Test
    fun `the real response parses a source release date without altering the prices`() {
        val table = KOiLEiaSpotTableParser.parseWithMeta(realResponse)
        // the fixture says "release_date": "11/9/2026", month and day unpadded, so it must be parsed as M/d/yyyy
        assertEquals("2026-11-09", table.releaseDate)
        // the release date (11-09) is later than the data's last day (11-06): exactly the "source lags 3 days" the UI shows
        assertEquals("2026-11-06", table.points.last().first)
        assertEquals(KOiLEiaSpotTableParser.parse(realResponse), table.points)
    }

    @Test
    fun `a release date equal to the data's last day is kept`() {
        // data published the same day: a legal boundary, not to be dropped for being "not fresh enough"
        val body = realResponse.replace("\"release_date\": \"11/9/2026\"", "\"release_date\": \"11/6/2026\"")
        assertEquals("2026-11-06", KOiLEiaSpotTableParser.parseWithMeta(body).releaseDate)
    }

    @Test
    fun `a release date earlier than the data's last day becomes null`() {
        // a release cannot precede the data date. Its appearance means the field's meaning changed (e.g. to "period start day"),
        // and showing it as-is would state an unknown as a specific date
        val body = realResponse.replace("\"release_date\": \"11/9/2026\"", "\"release_date\": \"11/5/2026\"")
        val table = KOiLEiaSpotTableParser.parseWithMeta(body)
        assertNull(table.releaseDate)
        assertEquals(6, table.points.size) // only the release date is dropped, never the prices with it
    }

    @Test
    fun `a missing or malformed release date becomes null while the prices stay`() {
        val cases = listOf(
            realResponse.replace("\"release_date\": \"11/9/2026\", ", ""),        // the field deleted
            realResponse.replace("\"11/9/2026\"", "\"\""),                      // empty string
            realResponse.replace("\"11/9/2026\"", "\"n/a\""),                    // dirty value
            realResponse.replace("\"11/9/2026\"", "\"2026-11-09\""),             // format changed to ISO (the parser accepts M/d/yyyy only)
        )
        cases.forEach { body ->
            val table = KOiLEiaSpotTableParser.parseWithMeta(body)
            assertNull("the release date of this response should be null", table.releaseDate)
            assertEquals(6, table.points.size)
        }
    }

    @Test
    fun `no release date when not a single price point parses`() {
        // "this batch of data" does not exist and the release date refers to nothing; giving a date here reads as "the data is new"
        val body = """{"release_date":"11/9/2026","thead":["11/06/26"],""" +
            """"tbody":[{"data":{"RBRTE":["indent_0","Brent - Europe","1987 - 2026",""]}}]}"""
        val table = KOiLEiaSpotTableParser.parseWithMeta(body)
        assertTrue(table.points.isEmpty())
        assertNull(table.releaseDate)
    }

    // ---------- Merge ----------

    @Test
    fun `the same date is overridden by the increment on top of v2`() {
        val base = listOf("2026-11-03" to 107.03, "2026-11-04" to 100.00)
        val merged = KOiLEiaSpotTableParser.merge(base, listOf("2026-11-04" to 91.84))
        assertEquals(listOf("2026-11-03" to 107.03, "2026-11-04" to 91.84), merged)
    }

    @Test
    fun `dates missing from v2 are filled and the result is ascending with no duplicates`() {
        val base = listOf("2026-11-03" to 107.03, "2026-11-02" to 107.39)
        val overrides = KOiLEiaSpotTableParser.parse(realResponse)
        val merged = KOiLEiaSpotTableParser.merge(base, overrides)
        assertEquals(merged.map { it.first }.distinct(), merged.map { it.first })
        assertEquals(merged.sortedBy { it.first }, merged)
        assertEquals(6, merged.size) // 2 base entries + 6 increment entries, with 11-02/11-03 overlapping
        assertEquals("2026-11-06" to 97.83, merged.last())
    }

    @Test
    fun `an empty increment returns the input verbatim and keeps it ascending`() {
        val base = listOf("2026-11-03" to 107.03, "2026-11-02" to 107.39)
        assertEquals(
            listOf("2026-11-02" to 107.39, "2026-11-03" to 107.03),
            KOiLEiaSpotTableParser.merge(base, emptyList()),
        )
    }

    // ---------- Release-date validation after the merge (the invariant belongs to the final result) ----------

    @Test
    fun `when v2 is newer the release date is dropped while the v2 data stays`() {
        // the reverse case raised in review: the increment runs to 11-06 with release_date 11-09, and the increment self-check passes (11-09 >= 11-06);
        // but v2 is already at 11-10, so if 11-09 were attached as-is after the merge the UI would show
        // "as of 11-10 · source released 11-09" — a release date earlier than the data date, conflicting with this change's third invariant.
        val base = listOf(
            "2026-11-06" to 100.00,
            "2026-11-09" to 99.00,
            "2026-11-10" to 98.00, // v2 is newer than the increment
        )
        val table = KOiLEiaSpotTableParser.parseWithMeta(realResponse)
        assertEquals("2026-11-09", table.releaseDate) // the increment table's own check passes
        assertEquals("2026-11-06", table.points.last().first)

        val merged = KOiLEiaSpotTableParser.merge(base, table.points)
        val release = KOiLEiaSpotTableParser.resolveReleaseDate(table.releaseDate, merged)

        assertNull("after the merge the last day 11-10 is later than the release date 11-09, so the release date must be null", release)
        // only the field is dropped, not the data: the v2 11-10 must still be there with its value not overridden by the increment
        assertEquals("2026-11-10" to 98.00, merged.last())
        assertEquals(99.00, merged.first { it.first == "2026-11-09" }.second, 0.0)
    }

    @Test
    fun `when v2 lags behind the release date the release date is kept`() {
        // the normal case: v2 stops at 11-03, the increment fills to 11-06, release date 11-09 → legal, must not be harmed
        val merged = KOiLEiaSpotTableParser.merge(
            v2Points,
            KOiLEiaSpotTableParser.parse(realResponse),
        )
        assertEquals("2026-11-06", merged.last().first)
        assertEquals("2026-11-09", KOiLEiaSpotTableParser.resolveReleaseDate("2026-11-09", merged))
    }

    @Test
    fun `the boundaries of post-merge release-date validation`() {
        val points = listOf("2026-11-06" to 97.83)
        assertNull(KOiLEiaSpotTableParser.resolveReleaseDate(null, points)) // no release date
        assertNull(KOiLEiaSpotTableParser.resolveReleaseDate("", points)) // empty string
        assertNull(KOiLEiaSpotTableParser.resolveReleaseDate("n/a", points)) // dirty value
        assertNull(KOiLEiaSpotTableParser.resolveReleaseDate("11/9/2026", points)) // accepts normalized ISO only
        assertNull(KOiLEiaSpotTableParser.resolveReleaseDate("2026-11-09", emptyList())) // no data, nothing to refer to
        // equality is a legal boundary: data published the same day must not be dropped for being "not fresh enough"
        assertEquals("2026-11-06", KOiLEiaSpotTableParser.resolveReleaseDate("2026-11-06", points))
        assertEquals("2026-11-09", KOiLEiaSpotTableParser.resolveReleaseDate("2026-11-09", points))
    }

    // ---------- End to end ----------

    @Test
    fun `after the increment is filled this window's magnitude corrects from -464 to -846`() {
        val adjustDates = listOf("2026-10-15", "2026-10-29")
        val today = "2026-11-06"

        // fxRate is now required (the static monthly table is gone): use the 2026-11 monthly average 6.6676, consistent with PR #2's acceptance basis
        val before = CrudeOilEstimator.calcFromEiaSeries(v2Points, adjustDates, null, today, 6.6676)
        assertNotNull(before)
        assertEquals("2026-11-03", before!!.dataDate)
        assertEquals(3, before.sampleDays)
        assertEquals(-463.7, before.amountPerTon, 1.0)

        val after = CrudeOilEstimator.calcFromEiaSeries(
            KOiLEiaSpotTableParser.merge(v2Points, KOiLEiaSpotTableParser.parse(realResponse)),
            adjustDates,
            null,
            today,
            6.6676,
        )
        assertNotNull(after)
        // after filling 11-04 (107.03 → 91.84, -15.19 USD in one day) the conclusion moves from "small drop" to "big drop"
        assertEquals("2026-11-06", after!!.dataDate)
        assertEquals(6, after.sampleDays)
        assertEquals(-846.1, after.amountPerTon, 2.0)
    }
}
