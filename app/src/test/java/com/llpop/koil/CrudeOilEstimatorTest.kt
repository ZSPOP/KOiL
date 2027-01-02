package com.llpop.koil

import com.llpop.koil.data.oil.CrudeOilEstimator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Forecast magnitude regression: pinning three bases — "this window takes only trading days inside the window", "the baseline uses the previous period's span", "the amount converts by unit".
 *
 * Background one: the old implementation took "the 10 trading days back along the whole series", so in the first days after an adjustment it mixed the previous window's trend
 * into this window and diluted the magnitude towards zero. Measured on the 1998-11 window, which had only 2 trading days inside it,
 * mixing in 8 days of old data produced -91.5 yuan/tonne, while window-internal data alone gave -647.8 yuan/tonne (old coefficient basis).
 *
 * Background two: the amount no longer uses "change rate × 56.5" but `ΔP(USD/bbl) × 7.33(barrels/tonne) × rate(CNY/USD)`.
 * The rate is now fetched at runtime from the ECB (see `KOiLUsdCnyRateRepository`), the static monthly table is gone, so `fxRate`
 * is now a **required argument** of `calcFromEiaSeries`: every case below passes it explicitly and the expected values use the monthly average of the time
 * (1998-10 = 6.6850, 1998-11 = 6.6676). Passing it explicitly also makes the acceptance numbers for this basis easier to pin.
 *
 * The data is real EIA Brent spot (RBRTE) daily values, not a constructed smooth curve —
 * smooth data cannot expose the "mixing in the previous window" defect.
 */
class CrudeOilEstimatorTest {

    /** The real EIA Brent spot daily series from 1998-10-01 to 1998-11-03 (24 entries, meeting MIN_EIA_POINTS=20) */
    private val eia = listOf(
        "1998-10-01" to 114.82,
        "1998-10-02" to 135.51,
        "1998-10-05" to 125.51,
        "1998-10-06" to 125.44,
        "1998-10-07" to 126.00,
        "1998-10-08" to 130.18,
        "1998-10-09" to 130.03,
        "1998-10-12" to 129.95,
        "1998-10-13" to 125.78,
        "1998-10-14" to 126.55,
        "1998-10-15" to 126.35,
        "1998-10-16" to 119.33,
        "1998-10-19" to 118.82,
        "1998-10-20" to 115.22,
        "1998-10-21" to 117.37,
        "1998-10-22" to 125.39,
        "1998-10-23" to 128.30,
        "1998-10-26" to 128.12,
        "1998-10-27" to 123.10,
        "1998-10-28" to 119.20,
        "1998-10-29" to 115.28,
        "1998-10-30" to 120.15,
        "1998-11-02" to 107.39,
        "1998-11-03" to 107.03,
    )

    /** Window days: 10-16 and 10-30; 10-31 is the effective day of the 10-30 window */
    private val adjustDates = listOf("1998-10-16", "1998-10-30")

    // ---------- Core regression: no back-fill across windows ----------

    @Test
    fun `with only two trading days in the window, only window-internal data is used`() {
        val r = CrudeOilEstimator.calcFromEiaSeries(
            points = eia,
            adjustDates = adjustDates,
            baseDate = "1998-10-31",
            today = "1998-11-10",
            fxRate = 6.6676,
        )
        assertNotNull(r)
        r!!
        // this window = (10-30, 11-10] = the two days 11-02 and 11-03
        assertEquals("the sample day count must be the real trading days inside the window", 2, r.sampleDays)
        // window average 107.21 vs the 10-19~10-30 baseline average 121.095 → ΔP -13.885 × 7.33 × 6.6676
        assertEquals(-678.6, r.amountPerTon, 1.0)
    }

    @Test
    fun `back-filling across windows distorts the magnitude towards zero`() {
        val r = CrudeOilEstimator.calcFromEiaSeries(eia, adjustDates, "1998-10-31", "1998-11-10", 6.6676)!!
        // the old implementation (taking a full 10 trading days back, mixing in 8 days of the previous window) gave -91.5;
        // that value dilutes a real 10.8% drop to 1.6%, and must be held away from -600
        assertTrue(
            "magnitude ${r.amountPerTon} must not approach the old implementation's -91.5",
            r.amountPerTon < -600.0,
        )
    }

    @Test
    fun `the sample day count grows as the window advances and never exceeds ten`() {
        val days = listOf("1998-11-02", "1998-11-03").map { today ->
            CrudeOilEstimator.calcFromEiaSeries(eia, adjustDates, "1998-10-31", today, 6.6676)!!.sampleDays
        }
        assertEquals(listOf(1, 2), days)
        assertTrue(days.all { it <= 10 })
    }

    // ---------- Full window: consistent with the official 10-day basis ----------

    @Test
    fun `a full ten-trading-day window has a sample count of ten`() {
        val r = CrudeOilEstimator.calcFromEiaSeries(
            points = eia,
            adjustDates = adjustDates,
            baseDate = "1998-10-17",   // the effective day of the 10-16 window
            today = "1998-10-30",
            fxRate = 6.6850,
        )
        assertNotNull(r)
        r!!
        assertEquals(10, r.sampleDays)
        // window 10-19~10-30 average 121.095 vs the 10-05~10-16 baseline average 126.512 → ΔP -5.417 × 7.33 × 6.6850
        assertEquals(-265.4, r.amountPerTon, 1.0)
    }

    // ---------- Baseline anchor: the effective day must snap onto the window grid ----------

    @Test
    fun `an effective day one day late snaps the baseline anchor to the window day`() {
        // The library stores the effective day (= window day + 1). Using it as the anchor directly shifts the whole baseline period one day earlier:
        // for 24 of the 30 windows the effective day is itself an EIA trading day, so the baseline average is shifted throughout.
        // Only "window day 10-29 (Thursday) / effective day 10-30 (Friday, a trading day)" exposes the shift:
        // without snapping the baseline becomes 10-19~10-30 (-467.8), with snapping it is 10-19~10-29 (-472.9).
        val thuCalendar = listOf("1998-10-16", "1998-10-29")
        val onWindow = CrudeOilEstimator.calcFromEiaSeries(eia, thuCalendar, "1998-10-29", "1998-11-03", 6.6676)!!
        val onEffective = CrudeOilEstimator.calcFromEiaSeries(eia, thuCalendar, "1998-10-30", "1998-11-03", 6.6676)!!
        assertEquals(
            "effective day 10-30 must snap to window day 10-29, and both results should be identical",
            onWindow.amountPerTon,
            onEffective.amountPerTon,
            1.0,
        )
        assertEquals(-472.9, onEffective.amountPerTon, 1.0)
    }

    @Test
    fun `an effective day three days early snaps to the window day instead of jumping to the previous window`() {
        // The abapi anchor is "effective day − 3 days", so those records sit earlier than the window day; a one-way `<=` jumps to the previous window (14 days off),
        // the baseline becomes the 10-16 period and the magnitude is inflated to -943.4. Snapping within ±3 days is what is correct.
        val r = CrudeOilEstimator.calcFromEiaSeries(eia, adjustDates, "1998-10-27", "1998-11-10", 6.6676)
        assertNotNull(r)
        assertEquals(
            "10-27 must snap to 10-30 (3 days off), not jump to 10-16",
            -678.6,
            r!!.amountPerTon,
            1.0,
        )
    }

    @Test
    fun `a stranded round does not reset the baseline anchor`() {
        // The 10-30 round was stranded (the magnitude did not pass the threshold), so the latest non-stranded adjustment in the library is still the 10-16 window, whose effective day is 10-17.
        // The baseline must anchor at 10-16 rather than the previous window day 10-30 — otherwise the stranded round would have reset the baseline price.
        val r = CrudeOilEstimator.calcFromEiaSeries(eia, adjustDates, "1998-10-17", "1998-11-10", 6.6676)
        assertNotNull(r)
        // baseline period = not a full window before 10-16 → falls back to the 10 trading days before (10-05~10-16 average 126.512)
        // this window 107.21 → ΔP -19.302 × 7.33 × 6.6676 = -943.4
        assertEquals(-943.4, r!!.amountPerTon, 1.5)
        assertNotEquals(
            "mistakenly using the stranded window 10-30 as the baseline gives -678.6",
            -678.6,
            r.amountPerTon,
            5.0,
        )
    }

    // ---------- Baseline span: taken by the previous window's span, not a fixed 10 trading days ----------

    @Test
    fun `the baseline period uses the previous window's span and includes trading days inside domestic holidays`() {
        // The previous window 09-30 → 10-16 spanned National Day: there were 12 EIA trading days inside the period, more than "10 working days".
        // The official figure is the period average, so all 12 count; a fixed 10 days would drop the head of the period and shift the baseline towards the tail.
        val calendar = listOf("1998-09-30", "1998-10-16")
        val r = CrudeOilEstimator.calcFromEiaSeries(eia, calendar, "1998-10-17", "1998-10-30", 6.6850)
        assertNotNull(r)
        // baseline (09-30, 10-16] 12-day average 126.2875, this window (10-16, 10-30] 121.095
        // → ΔP -5.1925 × 7.33 × 6.6850 = -254.4
        assertEquals(-254.4, r!!.amountPerTon, 1.0)
        assertNotEquals(
            "a fixed 10 trading days back gives -265.4, not the span basis",
            -265.4,
            r.amountPerTon,
            2.0,
        )
    }

    // ---------- Boundaries: rather no value than a wrong one when data is short ----------

    @Test
    fun `returns null when the baseline day is close to the head of the series`() {
        // the baseline anchors at 10-02, with fewer than 10 trading days before it → not comparable to a full window, must not be emitted
        val r = CrudeOilEstimator.calcFromEiaSeries(eia, adjustDates, "1998-10-02", "1998-11-10", 6.6676)
        assertNull(r)
    }

    @Test
    fun `returns null when there is no trading day inside the window`() {
        // 10-31 is the day after the window day and 11-01 is a Sunday, so EIA has no data → no trading day in this window yet
        val r = CrudeOilEstimator.calcFromEiaSeries(eia, adjustDates, "1998-10-31", "1998-10-31", 6.6850)
        assertNull(r)
    }

    @Test
    fun `returns null when the EIA series has fewer than twenty entries`() {
        val short = eia.take(10)
        val r = CrudeOilEstimator.calcFromEiaSeries(short, adjustDates, "1998-10-31", "1998-11-10", 6.6676)
        assertNull(r)
    }

    // ---------- Fallback: without a window calendar, fall back to the latest 10 vs the preceding 10 ----------

    @Test
    fun `without a window calendar it falls back to the latest ten versus the preceding ten`() {
        val r = CrudeOilEstimator.calcFromEiaSeries(
            points = eia,
            adjustDates = emptyList(),
            baseDate = null,
            today = "1998-11-10",
            fxRate = 6.6676,
        )
        assertNotNull(r)
        r!!
        assertEquals(10, r.sampleDays)
        // the latest 10 days = 10-21~11-03 average 119.133; the preceding 10 = 10-07~10-20 average 124.821
        // ΔP -5.688 × 7.33 × 6.6676 = -278.0
        assertEquals(-278.0, r.amountPerTon, 1.5)
    }

    @Test
    fun `a stale anchor that cannot snap onto the grid returns null instead of an off-grid base span`() {
        // A previous-year anchor (1998-09-01) lies outside the current window grid and outside the snap tolerance; snapping falls
        // back to the raw date, which is not a grid day. Guard B must reject it rather than aligning the base span off the calendar.
        val r = CrudeOilEstimator.calcFromEiaSeries(
            points = eia,
            adjustDates = adjustDates,
            baseDate = "1998-09-01",
            today = "1998-11-10",
            fxRate = 6.6676,
        )
        assertNull(r)
    }

    @Test
    fun `calendar ready but only future windows returns null instead of a 10v10 split`() {
        // Year boundary / first round: the calendar has projected windows but none is past today, and the library has no
        // adjustment record. There is no real previous round on the grid; a 10v10 fallback would compare unrelated segments.
        val futureCalendar = listOf("1998-11-15")
        val r = CrudeOilEstimator.calcFromEiaSeries(
            points = eia,
            adjustDates = futureCalendar,
            baseDate = null,
            today = "1998-11-10",
            fxRate = 6.6676,
        )
        assertNull(r)
    }

    // ---------- Window age: the count that decides "too young to judge" ----------

    @Test
    fun `counts the trading days published inside this window only`() {
        // Window day 10-30, so 11-02 and 11-03 are the two days in the new window
        assertEquals(2, CrudeOilEstimator.windowTradingDays(eia, adjustDates, "1998-11-10"))
    }

    @Test
    fun `counts zero on the day after the window day, when EIA has nothing yet`() {
        // 10-31 is the effective day itself and 11-01 a Sunday: the new window exists but has no published trading day
        assertEquals(0, CrudeOilEstimator.windowTradingDays(eia, adjustDates, "1998-10-31"))
    }

    @Test
    fun `returns null without a window calendar, so the fallback path is not mistaken for a young window`() {
        // No adjustment dates in the database: there is no "window" to be young, and the newest-10-vs-previous-10 fallback must still run
        assertNull(CrudeOilEstimator.windowTradingDays(eia, emptyList(), "1998-11-10"))
    }
}
