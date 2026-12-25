package com.llpop.koil

import com.llpop.koil.data.local.entity.KOiLPriceEntity
import com.llpop.koil.ui.screen.settings.computePriceAdjustItems
import com.llpop.koil.ui.screen.settings.normalizeGradeForImport
import com.llpop.koil.ui.screen.settings.normalizeThresholdPct
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Regression for pure-function normalization and change computation:
 * - computePriceAdjustItems: the cross-year first entry's prev, same-day records excluded, stranded windows not counted
 * - normalizeThresholdPct: rounding + range basis (anomaly 0..50 / deviation 1..50)
 * - normalizeGradeForImport: full names / shorthands / suffix stripping
 */
class NormalizationRegressionTest {

    private fun price(date: String, value: Double, stranded: Boolean = false) =
        KOiLPriceEntity("\u5E7F\u4E1C", "92\u53F7\u6C7D\u6CB9", date, value, "test", false, stranded)

    /** ===== Change computation ===== */
    @Test
    fun `the cross-year first adjustment's prev takes the previous year's last record`() {
        val records = listOf(
            price("1997-12-24", 8.00),
            price("1998-01-23", 8.30),
        )
        val agg = computePriceAdjustItems(records, records.filter { it.effectiveDate.startsWith("1998") })
        val first = agg.items.single()
        // for the record with i==0 after the year filter, prev still comes from a 1997 record (the cross-year change is not lost)
        assertEquals(0.30, first.diff!!, 1e-9)
        assertEquals(0.30, agg.rise, 1e-9)
        assertEquals(1, agg.upCount)
        assertEquals(true, first.isUp)
    }

    @Test
    fun `several same-day records' prev excludes same-day siblings`() {
        val records = listOf(
            price("1998-01-01", 8.00),
            price("1998-01-15", 8.20),
            price("1998-01-15", 8.25), // the second entry of the day (kept as the chain-check basis)
            price("1998-02-01", 8.50),
        )
        val agg = computePriceAdjustItems(records, records)
        // the prev of 1998-02-01 is "the last record with an effective day < 02-01" = 01-15's last record 8.25 → diff 0.25
        val last = agg.items.last()
        assertEquals(0.25, last.diff!!, 1e-9)
        // while both 01-15 entries take 01-01's 8.00 as prev (same-day siblings are excluded by takeWhile / <):
        // 8.20-8.00=0.20, 8.25-8.00=0.25
        assertEquals(0.20, agg.items[1].diff!!, 1e-9)
        assertEquals(0.25, agg.items[2].diff!!, 1e-9)
    }

    @Test
    fun `a stranded row zeroes the diff and is left out of the change statistics`() {
        val records = listOf(
            price("1998-01-23", 8.30),
            price("1998-02-10", 8.30, stranded = true), // a held price
            price("1998-03-05", 8.10),
        )
        val agg = computePriceAdjustItems(records, records)
        val stranded = agg.items[1]
        assertEquals(0.0, stranded.diff!!, 1e-9)
        assertNull(stranded.isUp)
        assertEquals("01-23", stranded.keptFrom)
        assertEquals(0.0, agg.rise, 1e-9)
        // only non-stranded adjustments count: 03-05 down 0.20
        assertEquals(0.20, agg.fall, 1e-9)
        assertEquals(1, agg.downCount)
        assertEquals(0, agg.upCount)
    }

    @Test
    fun `the first entry in the library has null diff and null days`() {
        val agg = computePriceAdjustItems(listOf(price("1998-01-23", 8.30)), listOf(price("1998-01-23", 8.30)))
        val first = agg.items.single()
        assertNull(first.diff)
        assertNull(first.isUp)
        assertNull(first.pctChange)
        assertNull(first.daysSincePrev)
    }

    @Test
    fun `daysSincePrev counts calendar days`() {
        val records = listOf(price("1998-01-31", 8.00), price("1998-02-01", 8.20))
        val agg = computePriceAdjustItems(records, records)
        assertEquals(1, agg.items.last().daysSincePrev)
    }

    /** ===== Threshold normalization ===== */
    @Test
    fun `a fractional threshold rounds to the nearest integer`() {
        assertEquals(21.0, normalizeThresholdPct(20.5, 1.0, 50.0)!!, 1e-9)
        assertEquals(20.0, normalizeThresholdPct(20.4, 1.0, 50.0)!!, 1e-9)
        assertEquals(1.0, normalizeThresholdPct(0.5, 1.0, 50.0)!!, 1e-9) // round(0.5)=1
        assertEquals(0.0, normalizeThresholdPct(0.4, 0.0, 50.0)!!, 1e-9) // the anomaly threshold's lower bound is 0
    }

    @Test
    fun `an out-of-range or non-finite threshold returns null`() {
        assertNull(normalizeThresholdPct(0.4, 1.0, 50.0))   // after rounding 0 < the deviation lower bound
        assertNull(normalizeThresholdPct(50.6, 1.0, 50.0))  // after rounding 51 > the upper bound
        assertEquals(50.0, normalizeThresholdPct(50.4, 1.0, 50.0)!!, 1e-9) // after rounding 50, within range
        assertNull(normalizeThresholdPct(-3.0, 0.0, 50.0))
        assertNull(normalizeThresholdPct(Double.NaN, 0.0, 50.0))
        assertNull(normalizeThresholdPct(Double.POSITIVE_INFINITY, 0.0, 50.0))
        assertEquals(50.0, normalizeThresholdPct(50.0, 1.0, 50.0)!!, 1e-9)
    }

    /** ===== Grade normalization ===== */
    @Test
    fun `CSV full names and shorthands normalize to the grade key`() {
        assertEquals("92", normalizeGradeForImport("92\u53F7\u6C7D\u6CB9"))
        assertEquals("95", normalizeGradeForImport("95\u53F7\u6C7D\u6CB9"))
        assertEquals("98", normalizeGradeForImport("98\u53F7\u6C7D\u6CB9"))
        assertEquals("0", normalizeGradeForImport("0\u53F7\u67F4\u6CB9"))
        assertEquals("0", normalizeGradeForImport("\u67F4\u6CB9"))
        assertEquals("92", normalizeGradeForImport("92\u53F7"))
        assertEquals("92", normalizeGradeForImport("92#"))
        assertEquals("92", normalizeGradeForImport("92"))
        assertEquals("95", normalizeGradeForImport(" 95\u53F7\u6C7D\u6CB9 "))
        // a "\u6C7D\u6CB9" with no number cannot determine the grade → null, handed to the per-row error hint
        assertNull(normalizeGradeForImport("\u6C7D\u6CB9"))
        assertNull(normalizeGradeForImport(""))
        assertNull(normalizeGradeForImport(null))
    }
}
