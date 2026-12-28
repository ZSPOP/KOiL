package com.llpop.koil

import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.data.oil.OilPriceDateUtil
import com.llpop.koil.data.oil.OilPriceSyncResult
import com.llpop.koil.data.oil.PriceDbOutcome
import com.llpop.koil.data.sync.BackupCodec
import com.llpop.koil.data.sync.RecordMerger
import com.llpop.koil.domain.logic.ConsumptionStatus
import com.llpop.koil.domain.logic.DerivedCalculator
import com.llpop.koil.domain.logic.MileageChain
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.domain.logic.RecordValidator
import com.llpop.koil.domain.logic.RecordWithDerived
import com.llpop.koil.domain.logic.SummaryMath
import com.llpop.koil.domain.logic.TrendSampler
import com.llpop.koil.domain.logic.inChronologicalOrder
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Strict-basis regression test: pinning the boundary behaviour of "display / derived computation".
 * Every assertion is user-visible correct behaviour, not a restatement of the status quo.
 */
class DomainRobustnessTest {

    // ===== NumberFormat: amounts / metrics / percentages =====

    @Test
    fun `amounts never show a negative zero`() {
        // -0.0001 rounds to 0.00 at cent precision, and showing "-0.00" makes the user think money was taken
        assertEquals("0.00", NumberFormat.money(-0.0001))
        assertEquals("0.00", NumberFormat.money(-0.0))
    }

    @Test
    fun `metrics round in decimal rather than by binary approximation`() {
        // the double 7.855 is actually 7.85499999..., and BigDecimal(double) rounds it wrongly to 7.85
        assertEquals("7.86", NumberFormat.measure(7.855))
        assertEquals("2.68", NumberFormat.measure(2.675))
        assertEquals("1.01", NumberFormat.measure(1.005))
    }

    @Test
    fun `percentages round in decimal`() {
        assertEquals("20.6", NumberFormat.pct(20.55))
        assertEquals("20", NumberFormat.pct(20.0))
        assertEquals("-3.5", NumberFormat.pct(-3.45))
    }

    @Test
    fun `non-finite values must not throw`() {
        // any NaN/Infinity reaching here must not crash: the crash point would be the most inconspicuous text formatting
        NumberFormat.measure(Double.NaN)
        NumberFormat.measure(Double.POSITIVE_INFINITY)
        NumberFormat.money(Double.NEGATIVE_INFINITY)
        NumberFormat.pct(Double.NaN)
    }

    // ===== DerivedCalculator: distance / fuel-economy derivation =====

    private fun rec(
        id: Long,
        date: String,
        mileage: Double,
        oil: Double = 40.0,
        payable: Double = 300.0,
        actual: Double = 300.0,
    ) = KOiLRecordEntity(
        id = id,
        reoilDate = date,
        mileage = mileage,
        oilAmount = oil,
        payableAmount = payable,
        actualAmount = actual,
        oilPrice = 7.5,
        oilGrade = "92",
        province = "\u5E7F\u4E1C",
        source = "entry_page",
    )

    @Test
    fun `the first full-tank record becomes the anchor and produces no fuel economy`() {
        val out = DerivedCalculator.compute(listOf(rec(1, "1998-01-01", 10_000.0)), 20.0)
        assertNull(out[0].distance)
        assertNull(out[0].oilConsumption)
        assertEquals(ConsumptionStatus.NO_BASE, out[0].consumptionStatus)
        assertNull(out[0].spanDistance)
    }

    @Test
    fun `a partial tank before the anchor neither accumulates nor produces fuel economy`() {
        // the first row is not full: the last full-tank time is unknown, so its fuel cannot enter any interval
        val out = DerivedCalculator.compute(
            listOf(
                rec(1, "1998-01-01", 10_000.0).copy(isFullTank = false),
                rec(2, "1998-01-08", 10_500.0),
            ), 20.0
        )
        assertEquals(ConsumptionStatus.NO_BASE, out[0].consumptionStatus)
        assertNull(out[0].pendingOil)
        // the second full tank becomes the new anchor, still with no settled interval
        assertNull(out[1].oilConsumption)
        assertEquals(ConsumptionStatus.NO_BASE, out[1].consumptionStatus)
    }

    @Test
    fun `a mileage rollback is an anomaly, not a short trip`() {
        // the odometer was reset or typed wrong: distance is negative. With a negative full-tank interval the anchor stays and the accumulation is kept,
        // waiting for the next full-tank record with a normal mileage to settle the whole interval
        val out = DerivedCalculator.compute(
            listOf(rec(1, "1998-01-01", 10_000.0), rec(2, "1998-01-05", 9_000.0)), 20.0
        )
        assertEquals(-1_000.0, out[1].distance!!, 1e-9)
        assertNull(out[1].oilConsumption)
        assertTrue("a mileage rollback is a data anomaly", out[1].distanceAnomaly)
        assertEquals(ConsumptionStatus.PENDING, out[1].consumptionStatus)
        assertNull("a negative mileage must not produce a cost per km", out[1].costPerKm)
    }

    @Test
    fun `a short trip of exactly 100 km does not count as a short-trip reference`() {
        val out = DerivedCalculator.compute(
            listOf(rec(1, "1998-01-01", 10_000.0), rec(2, "1998-01-02", 10_100.0)), 20.0
        )
        assertEquals(40.0, out[1].oilConsumption!!, 1e-9) // 40L / 100km * 100
        assertFalse(out[1].shortInterval)
    }

    @Test
    fun `a short closed interval still produces numbers and is marked as a short-trip reference`() {
        // a 50km closed interval: one number is highly likely distorted → marked shortInterval (the UI shows a short-trip reference, the trend hides it),
        // but the ledger must count it (only then does Σoil/Σdistance strictly equal total oil / total distance)
        val out = DerivedCalculator.compute(
            listOf(rec(1, "1998-01-01", 10_000.0), rec(2, "1998-01-02", 10_050.0)), 20.0
        )
        assertEquals(80.0, out[1].oilConsumption!!, 1e-9)
        assertTrue(out[1].shortInterval)
        assertEquals(50.0, out[1].spanDistance!!, 1e-9)
        assertEquals(40.0, out[1].spanOil!!, 1e-9)
    }

    @Test
    fun `zero fuel produces no infinite unit price`() {
        val out = DerivedCalculator.compute(
            listOf(
                rec(1, "1998-01-01", 10_000.0),
                rec(2, "1998-01-02", 10_500.0, oil = 0.0, payable = 0.0, actual = 0.0),
            ), 20.0
        )
        assertNull("with zero fuel the unit price should be empty rather than Infinity", out[1].unitPricePayable)
        assertNull(out[1].unitPriceActual)
        assertTrue(out[1].oilConsumption!!.isFinite())
    }

    @Test
    fun `a half tank accumulates until the next fill-up settles it once`() {
        // F(500km,40L) P(400km,20L,not full) F(500km,40L):
        // interval 2 = (20+40)L / 900km = 6.67 L/100km — independent of the half-tank ratio, the full-tank method is mathematically exact
        val out = DerivedCalculator.compute(
            listOf(
                rec(1, "1998-01-01", 10_000.0),
                rec(2, "1998-01-08", 10_400.0).copy(isFullTank = false, oilAmount = 20.0),
                rec(3, "1998-01-15", 10_900.0),
            ), 20.0
        )
        // the half-tank record itself produces nothing (the interval is not closed); it only shows a pending accumulation
        assertNull(out[1].oilConsumption)
        assertEquals(ConsumptionStatus.PENDING, out[1].consumptionStatus)
        assertEquals(1, out[1].pendingCount)
        assertEquals(20.0, out[1].pendingOil!!, 1e-9)
        assertEquals(300.0, out[1].pendingActual!!, 1e-9)
        // settlement happens at the next fill-up: interval = (20+40)L / 900km = 6.67 — independent of the half-tank ratio, mathematically exact
        assertEquals(6.67, out[2].oilConsumption!!, 0.01)
        assertEquals(900.0, out[2].spanDistance!!, 1e-9)
        assertEquals(60.0, out[2].spanOil!!, 1e-9)
        assertEquals(ConsumptionStatus.NORMAL, out[2].consumptionStatus)
    }

    @Test
    fun `a half tank absorbed by a later full tank back-fills the merged date and segment economy`() {
        // the same three segments as "half-tank accumulation": the half tank r2's fuel merges into r3's settled interval ((20+40)/900 = 6.67)
        val out = DerivedCalculator.compute(
            listOf(
                rec(1, "1998-01-01", 10_000.0),
                rec(2, "1998-01-08", 10_400.0).copy(isFullTank = false, oilAmount = 20.0),
                rec(3, "1998-01-15", 10_900.0),
            ), 20.0
        )
        // the half tank itself still produces no number: the settled value hangs only on the full tank that absorbed it, not once on each of the two records
        assertNull(out[1].oilConsumption)
        assertEquals(ConsumptionStatus.PENDING, out[1].consumptionStatus)
        assertEquals("1998-01-15", out[1].settledByDate)
        assertEquals(6.67, out[1].settledConsumption!!, 0.01)
        // 900km is not a short trip, so the merged text needs no "short-trip reference"
        assertFalse(out[1].settledShortInterval)
        // the settling row itself needs no "merged" pointer
        assertNull(out[2].settledByDate)
    }

    @Test
    fun `a merged short segment is marked as a short-trip reference`() {
        // F(10000) P(10030, 10L) F(10060): the interval is only 60km, and a short trip still closes and settles as usual
        val out = DerivedCalculator.compute(
            listOf(
                rec(1, "1998-01-01", 10_000.0),
                rec(2, "1998-01-05", 10_030.0).copy(isFullTank = false, oilAmount = 10.0),
                rec(3, "1998-01-09", 10_060.0),
            ), 20.0
        )
        assertEquals("1998-01-09", out[1].settledByDate)
        assertTrue(out[1].settledShortInterval)
        assertTrue(out[2].shortInterval)
    }

    @Test
    fun `same-point refuelling back-fills the merge destination too`() {
        // a same-point full tank (span=0) does not close and the anchor stays, but once r3 closes and settles, r2 is an absorbed party too
        val out = DerivedCalculator.compute(
            listOf(
                rec(1, "1998-01-01", 10_000.0),
                rec(2, "1998-01-05", 10_000.0),
                rec(3, "1998-01-10", 10_500.0),
            ), 20.0
        )
        assertEquals(ConsumptionStatus.PENDING, out[1].consumptionStatus)
        assertTrue(out[1].record.isFullTank)
        assertEquals("1998-01-10", out[1].settledByDate)
        assertEquals(16.0, out[1].settledConsumption!!, 1e-9)
    }

    @Test
    fun `a trailing half tank with no later full tank gets no merge destination`() {
        // the last row is still a half tank: it really is still waiting, and must not falsely claim "merged"
        val out = DerivedCalculator.compute(
            listOf(
                rec(1, "1998-01-01", 10_000.0),
                rec(2, "1998-01-08", 10_500.0).copy(isFullTank = false, oilAmount = 30.0),
            ), 20.0
        )
        assertEquals(ConsumptionStatus.PENDING, out[1].consumptionStatus)
        assertNull(out[1].settledByDate)
        assertNull(out[1].settledConsumption)
    }

    @Test
    fun `a same-point full tank does not close and the accumulation is kept for the next interval`() {
        // F(10000) F(10000 same point) F(10500): span=0 produces nothing (division by zero), the anchor stays,
        // and the r2 40L accumulated after the anchor merges into the next interval: interval fuel = 40+40 = 80L / 500km = 16 L/100km
        // (the anchor r1's own 40L belongs to the previous interval and takes no part in the accumulation; the ledger loses no fuel)
        val out = DerivedCalculator.compute(
            listOf(
                rec(1, "1998-01-01", 10_000.0),
                rec(2, "1998-01-05", 10_000.0),
                rec(3, "1998-01-10", 10_500.0),
            ), 20.0
        )
        assertEquals(ConsumptionStatus.PENDING, out[1].consumptionStatus)
        assertNull(out[1].oilConsumption)
        assertEquals(1, out[1].pendingCount)
        assertEquals(40.0, out[1].pendingOil!!, 1e-9)
        assertEquals(16.0, out[2].oilConsumption!!, 1e-9)
        assertEquals(500.0, out[2].spanDistance!!, 1e-9)
        assertEquals(80.0, out[2].spanOil!!, 1e-9)
    }

    @Test
    fun `the anomaly judgement uses a band around the mean`() {
        // three 500km segments: 8, 8, 12 L/100km → mean 9.33, threshold 20% → upper bound 11.2, the third is judged high
        val out = DerivedCalculator.compute(
            listOf(
                rec(1, "1998-01-01", 10_000.0, oil = 40.0),
                rec(2, "1998-01-08", 10_500.0, oil = 40.0),
                rec(3, "1998-01-15", 11_000.0, oil = 40.0),
                rec(4, "1998-01-22", 11_500.0, oil = 60.0),
            ), 20.0
        )
        assertEquals(ConsumptionStatus.NORMAL, out[1].consumptionStatus)
        assertEquals(ConsumptionStatus.NORMAL, out[2].consumptionStatus)
        assertEquals(ConsumptionStatus.HIGH, out[3].consumptionStatus)
        assertTrue(out[3].deviationPct > 0)
    }

    @Test
    fun `short intervals stay out of the anomaly mean and remain normal`() {
        // 500km/40L + 500km/40L + 50km/40L: the normal intervals average 8.0;
        // if the short trip's 80.0 entered the mean it would pull it to 32, misjudging the normal 8.0 as low and the short trip as high —
        // the anomaly judgement must exclude short intervals (a review rejection regression); a short trip stays NORMAL with deviation 0, and the ledger still counts it.
        val out = DerivedCalculator.compute(
            listOf(
                rec(1, "1998-01-01", 10_000.0, oil = 40.0),
                rec(2, "1998-01-08", 10_500.0, oil = 40.0),
                rec(3, "1998-01-15", 11_000.0, oil = 40.0),
                rec(4, "1998-01-22", 11_050.0, oil = 40.0),
            ), 20.0
        )
        // normal closed interval: 8.0, takes part in the mean judgement, NORMAL, deviation 0
        assertEquals(8.0, out[1].oilConsumption!!, 1e-9)
        assertEquals(ConsumptionStatus.NORMAL, out[1].consumptionStatus)
        assertEquals(0.0, out[1].deviationPct, 1e-9)
        assertEquals(8.0, out[2].oilConsumption!!, 1e-9)
        assertEquals(ConsumptionStatus.NORMAL, out[2].consumptionStatus)
        assertEquals(0.0, out[2].deviationPct, 1e-9)
        // short trip: 80.0 does not enter the mean, stays NORMAL / deviationPct=0 / shortInterval=true (not judged HIGH)
        assertTrue(out[3].shortInterval)
        assertEquals(80.0, out[3].oilConsumption!!, 1e-9)
        assertEquals(ConsumptionStatus.NORMAL, out[3].consumptionStatus)
        assertEquals(0.0, out[3].deviationPct, 1e-9)
    }

    @Test
    fun `time ordering sorts by date then same-day mileage`() {
        val raw = listOf(
            rec(9, "1998-03-23", 11_000.0),
            rec(5, "1998-03-22", 10_500.0),
            rec(3, "1998-03-22", 10_000.0),
        )
        assertEquals(listOf(3L, 5L, 9L), raw.inChronologicalOrder().map { it.id })
    }

    @Test
    fun `same-day mileage ordering does not follow backfill insertion id`() {
        val raw = listOf(
            rec(9, "1998-03-22", 52_000.0, oil = 40.0),
            rec(12, "1998-03-22", 48_000.0, oil = 30.0),
        )

        val ordered = raw.inChronologicalOrder()
        assertEquals(listOf(12L, 9L), ordered.map { it.id })

        val derived = DerivedCalculator.compute(raw, 20.0)
        assertEquals(listOf(12L, 9L), derived.map { it.record.id })
        assertEquals(4_000.0, derived[1].distance!!, 1e-9)
        assertEquals(1.0, derived[1].oilConsumption!!, 1e-9)
    }

    @Test
    fun `several records on one day are not a mileage rollback even when the DAO returns ids descending`() {
        // DAO observeAll is ORDER BY reoilDate DESC, id DESC: with two refuels on one day,
        // a stable date-only sort puts the larger id first, making the mileage segment negative → a false "odometer rolled back" plus lost fuel economy.
        val daoOrder = listOf(
            rec(5, "1998-03-22", 10_500.0),
            rec(3, "1998-03-22", 10_000.0),
        )
        val out = DerivedCalculator.compute(daoOrder, 20.0)
        assertEquals(listOf(3L, 5L), out.map { it.record.id })
        assertNull(out[0].distance)
        assertEquals(500.0, out[1].distance!!, 1e-9)
        assertFalse("two same-day rows must not be reported as a mileage anomaly", out[1].distanceAnomaly)
        assertEquals(8.0, out[1].oilConsumption!!, 1e-9) // 40L / 500km * 100
    }

    @Test
    fun `editing the earliest record is not blocked by beforeFirst`() {
        val earliest = rec(1, "1998-03-01", 30_000.0)
        // editing the earliest record itself: even if its mileage/date looks earlier than "the second row", it must not be judged beforeFirst
        assertFalse(MileageChain.isBeforeFirst("1998-03-01", 29_000.0, earliest, editingId = 1))
        // editing another record is still blocked normally
        assertTrue(MileageChain.isBeforeFirst("1998-03-01", 29_000.0, earliest, editingId = 2))
    }

    @Test
    fun `a lower same-day backfill can be inserted before an existing larger reading`() {
        // The larger reading was saved first and therefore has the smaller id. Backfilling 45000 is still a valid
        // earlier physical fill and must use the cross-day lower bound and the same-day upper bound.
        val sameDay = listOf(rec(2, "1998-03-05", 50_000.0))
        val chain = MileageChain.forBackfill(
            candidateMileage = 45_000.0,
            sameDayByMileage = sameDay,
            beforeDate = rec(1, "1998-03-01", 30_000.0),
            afterDate = rec(4, "1998-03-10", 60_000.0),
        )
        assertEquals(30_000.0, chain.prev!!.mileage, 0.0)
        assertEquals(50_000.0, chain.next!!.mileage, 0.0)
        assertNull(MileageChain.conflict(45_000.0, chain))

        val belowLower = MileageChain.forBackfill(29_000.0, sameDay, rec(1, "1998-03-01", 30_000.0), null)
        assertEquals("prev", MileageChain.conflict(29_000.0, belowLower)!!.type)

        val aboveUpper = MileageChain.forBackfill(61_000.0, sameDay, null, rec(4, "1998-03-10", 60_000.0))
        assertEquals("next", MileageChain.conflict(61_000.0, aboveUpper)!!.type)
    }

    @Test
    fun `same-day backfill selects the gap around the entered mileage`() {
        val sameDay = listOf(
            rec(2, "1998-03-05", 48_000.0),
            rec(4, "1998-03-05", 52_000.0),
        )
        val before = rec(1, "1998-03-01", 30_000.0)
        val after = rec(5, "1998-03-10", 60_000.0)

        val middle = MileageChain.forBackfill(50_000.0, sameDay, before, after)
        assertEquals(48_000.0, middle.prev!!.mileage, 0.0)
        assertEquals(52_000.0, middle.next!!.mileage, 0.0)
        assertNull(MileageChain.conflict(50_000.0, middle))

        val firstGap = MileageChain.forBackfill(47_000.0, sameDay, before, after)
        assertEquals(30_000.0, firstGap.prev!!.mileage, 0.0)
        assertEquals(48_000.0, firstGap.next!!.mileage, 0.0)
        assertNull(MileageChain.conflict(47_000.0, firstGap))

        val lastGap = MileageChain.forBackfill(53_000.0, sameDay, before, after)
        assertEquals(52_000.0, lastGap.prev!!.mileage, 0.0)
        assertEquals(60_000.0, lastGap.next!!.mileage, 0.0)
        assertNull(MileageChain.conflict(53_000.0, lastGap))
    }

    @Test
    fun `same-day editing stays inside the record's current mileage neighbours`() {
        // The edited record currently has 50000; its same-day upper neighbour is 60000. A lower correction is valid,
        // but crossing the upper fill is blocked so an edit cannot silently swap the two fill events.
        val sameDayExcluding = listOf(rec(3, "1998-03-05", 60_000.0))
        val chain = MileageChain.forEdit(
            existingMileage = 50_000.0,
            sameDayExcludingEdited = sameDayExcluding,
            beforeDate = rec(1, "1998-03-01", 30_000.0),
            afterDate = null,
        )
        assertEquals(30_000.0, chain.prev!!.mileage, 0.0)
        assertEquals(60_000.0, chain.next!!.mileage, 0.0)
        assertNull(MileageChain.conflict(45_000.0, chain))
        assertNotNull(MileageChain.conflict(70_000.0, chain))
        assertEquals("next", MileageChain.conflict(70_000.0, chain)!!.type)
    }

    @Test
    fun `editing a middle same-day record prefers its mileage neighbours over cross-day ones`() {
        // The edited record currently has 60000 between same-day 50000 and 70000, not cross-day 30000/80000.
        val sameDayExcluding = listOf(
            rec(2, "1998-03-05", 50_000.0),
            rec(4, "1998-03-05", 70_000.0),
        )
        val chain = MileageChain.forEdit(
            existingMileage = 60_000.0,
            sameDayExcludingEdited = sameDayExcluding,
            beforeDate = rec(1, "1998-03-01", 30_000.0),
            afterDate = rec(5, "1998-03-10", 80_000.0),
        )
        assertEquals(50_000.0, chain.prev!!.mileage, 0.0)
        assertEquals(70_000.0, chain.next!!.mileage, 0.0)
        assertNotNull(MileageChain.conflict(45_000.0, chain))
        assertNull(MileageChain.conflict(65_000.0, chain))
        assertNotNull(MileageChain.conflict(75_000.0, chain))
    }

    // ===== RecordValidator: the storage gate shared by CSV / manual backup / cloud backup =====

    @Test
    fun `storage validation rejects NaN, fake dates and out-of-range values`() {
        assertTrue(RecordValidator.isValidRecord("1998-03-22", 10_000.0, 40.0, 300.0, 290.0))
        // NaN makes every comparison return false, so it must be blocked explicitly
        assertFalse(RecordValidator.isValidRecord("1998-03-22", Double.NaN, 40.0, 300.0, 290.0))
        assertFalse(RecordValidator.isValidRecord("1998-03-22", Double.POSITIVE_INFINITY, 40.0, 300.0, 290.0))
        // the regex \\d{4}-\\d{2}-\\d{2} passes but the date does not really exist
        assertFalse(RecordValidator.isValidRecord("1998-02-30", 10_000.0, 40.0, 300.0, 290.0))
        assertFalse(RecordValidator.isValidRecord("1998-13-45", 10_000.0, 40.0, 300.0, 290.0))
        assertFalse(RecordValidator.isValidRecord("1998-03-22", 10_000_001.0, 40.0, 300.0, 290.0))
        assertFalse(RecordValidator.isValidRecord("1998-03-22", 10_000.0, 40.0, -1.0, 290.0))
        assertFalse(RecordValidator.isValidRecord("1998-03-22", 10_000.0, 40.0, 300.0, Double.NaN))
    }

    @Test
    fun `text sanitizing drops control characters but keeps the content`() {
        assertEquals("\u5E7F\u4E1C \u6DF1\u5733", RecordValidator.sanitizeText("\u5E7F\u4E1C\n\u6DF1\u5733"))
        assertEquals("92", RecordValidator.sanitizeText("9\u00002"))
    }

    @Test
    fun `the import entry rejects future dates`() {
        // today is passed explicitly so the result does not drift with the system clock
        val today = LocalDate.of(1998, 11, 9)
        assertTrue(
            RecordValidator.isValidRecord(
                "1998-11-09", 10_000.0, 40.0, 300.0, 290.0, today = today,
            ),
        )
        assertFalse(
            RecordValidator.isValidRecord(
                "1998-11-10", 10_000.0, 40.0, 300.0, 290.0, today = today,
            ),
        )
        assertFalse(
            RecordValidator.isValidRecord(
                "2099-01-01", 10_000.0, 40.0, 300.0, 290.0, today = today,
            ),
        )
        // a future date is allowed only when explicitly relaxed (kept for a future "schedule a refuel" need, without loosening the global basis)
        assertTrue(
            RecordValidator.isValidRecord(
                "2099-01-01", 10_000.0, 40.0, 300.0, 290.0, allowFuture = true, today = today,
            ),
        )
    }

    @Test
    fun `adjustment date normalization rejects fake dates`() {
        // with only string concatenation in the year branch, "1998-02-30" would enter settings and the price library verbatim
        assertNull(OilPriceDateUtil.normalize("1998-02-30"))
        assertNull(OilPriceDateUtil.normalize("1998-13-01"))
        assertNull(OilPriceDateUtil.normalize("1998-00-10"))
        assertNull(OilPriceDateUtil.normalize("1998\u5E742\u670830\u65E5"))
        // a legal date keeps the existing output format (zero-padded)
        assertEquals("1998-10-29", OilPriceDateUtil.normalize("1998-10-29"))
        assertEquals("1998-10-29", OilPriceDateUtil.normalize("1998\u5E7410\u670829\u65E5"))
        assertEquals("1998-02-03", OilPriceDateUtil.normalize("1998/2/3"))
    }

    // ===== Pre-push cloud merge: lose no new record from other devices, and pull back no local delete =====

    private fun cloudRec(date: String, mileage: Double) = BackupCodec.RecordData(
        reoilDate = date,
        mileage = mileage,
        oilAmount = 40.0,
        payableAmount = 300.0,
        actualAmount = 300.0,
    )

    @Test
    fun `sync merging only adds cloud-only records and de-duplicates`() {
        val local = listOf(rec(1, "1998-03-01", 1000.0))
        val cloud = listOf(
            cloudRec("1998-03-01", 1000.0),  // already local
            cloudRec("1998-03-05", 1200.0),  // added by another device
            cloudRec("1998-03-05", 1200.0),  // duplicated inside the cloud snapshot
        )
        val missing = RecordMerger.missing(cloud, local)
        assertEquals(1, missing.size)
        assertEquals("1998-03-05", missing[0].reoilDate)
        assertEquals(1200.0, missing[0].mileage, 0.0)
    }

    @Test
    fun `sync merging skips local delete tombstones`() {
        val cloud = listOf(
            cloudRec("1998-03-01", 1000.0),  // just deleted locally, the old cloud snapshot still has it
            cloudRec("1998-03-05", 1200.0),
        )
        val tombstones = setOf(RecordMerger.keyOf("1998-03-01", 1000.0))
        val missing = RecordMerger.missing(cloud, emptyList(), tombstones)
        assertEquals(1, missing.size)
        assertEquals(1200.0, missing[0].mileage, 0.0)
    }

    @Test
    fun `restore preview filters tombstones and keeps restorable records`() {
        val cloud = listOf(
            cloudRec("1998-03-01", 1000.0),  // already deleted locally, must be skipped
            cloudRec("1998-03-05", 1200.0),  // still restorable
        )
        val tombstones = setOf(RecordMerger.keyOf("1998-03-01", 1000.0))
        val candidates = RecordMerger.withoutTombstones(cloud, tombstones)
        assertEquals(1, candidates.size)
        assertEquals("1998-03-05", candidates[0].reoilDate)
        assertEquals(1200.0, candidates[0].mileage, 0.0)
    }

    @Test
    fun `a failed price check does not write the 8-hour throttle timestamp`() {
        assertFalse(
            OilPriceDbSyncer.shouldWriteLastCheckAt(
                OilPriceSyncResult(success = false, outcome = PriceDbOutcome.FetchFailed("\u53CC\u6E90\u5931\u8D25")),
            ),
        )
        assertTrue(
            OilPriceDbSyncer.shouldWriteLastCheckAt(
                OilPriceSyncResult(success = true, outcome = PriceDbOutcome.NoNewRecords),
            ),
        )
    }

    @Test
    fun `sync merging an empty cloud produces no writes`() {
        assertTrue(
            RecordMerger.missing(emptyList(), listOf(rec(1, "1998-03-01", 1000.0))).isEmpty()
        )
    }

    // ===== Backup codec: dirty values / null must not stall sync =====

    // Note: org.json in plain JVM unit tests is the Android stub, so the real serialization test lives in
    // BackupCodecRobolectricTest (Robolectric provides the Android org.json implementation).

    // ===== Province whitelist (the legality gate for location / import) =====

    @Test
    fun `the province whitelist is complete and duplicate-free`() {
        val all = com.llpop.koil.data.oil.Provinces.ALL
        assertEquals("there should be 31 province-level divisions", 31, all.size)
        assertEquals("no duplicates allowed", all.size, all.toSet().size)
        assertTrue(all.all { it.isNotBlank() })
    }

    @Test
    fun `province validation rejects empty and unknown regions`() {
        assertTrue(com.llpop.koil.data.oil.Provinces.isValid("GD"))
        assertTrue(com.llpop.koil.data.oil.Provinces.isValid("NM"))
        assertFalse(com.llpop.koil.data.oil.Provinces.isValid(null))
        assertFalse(com.llpop.koil.data.oil.Provinces.isValid(""))
        // location / the API may return English or a full name with a suffix; before normalization it must be rejected, or the 4-grid finds no price
        assertFalse(com.llpop.koil.data.oil.Provinces.isValid("Guangdong"))
        assertFalse(com.llpop.koil.data.oil.Provinces.isValid("\u5E7F\u4E1C\u7701"))
    }

    // ===== Day difference (used by export / detail) =====

    @Test
    fun `day difference computation is tolerant of invalid dates`() {
        assertEquals(7L, DerivedCalculator.daysBetween("1998-01-01", "1998-01-08"))
        assertEquals(0L, DerivedCalculator.daysBetween("1998-02-28", "1998-02-28"))
        // across a leap-year February
        assertEquals(1L, DerivedCalculator.daysBetween("1996-02-28", "1996-02-29"))
        assertNull(DerivedCalculator.daysBetween("1998-02-30", "1998-03-01"))
        assertNull(DerivedCalculator.daysBetween("bad", "1998-03-01"))
    }

    // ===== Trend sampling: above the cap it must keep the last entry and not duplicate =====

    @Test
    fun `trend sampling keeps the head and tail without dropping the last entry`() {
        val sixtyOne = (0 until 61).toList()
        val sampled = TrendSampler.sample(sixtyOne, 60)
        assertEquals("not above the cap", 60, sampled.size)
        assertEquals("keeps the first", 0, sampled.first())
        assertEquals("must keep the last", 60, sampled.last())
        assertEquals("indices must not repeat", sampled.size, sampled.toSet().size)

        val hundred = (0 until 100).toList()
        val sampledFromHundred = TrendSampler.sample(hundred, 60)
        assertEquals(60, sampledFromHundred.size)
        assertEquals(99, sampledFromHundred.last())
        assertTrue("keeps time ascending", sampledFromHundred == sampledFromHundred.sorted())
    }

    @Test
    fun `trend sampling below the cap returns the input unchanged`() {
        val ten = (0 until 10).toList()
        assertEquals(ten, TrendSampler.sample(ten, 60))
    }

    // ===== Statistics basis: cumulative distance must include short segments, fuel economy still uses long ones only =====

    @Test
    fun `cumulative distance includes short segments while the fuel-economy basis is unaffected`() {
        val rows = listOf(
            row(distance = 50.0),
            row(distance = 120.0),
            row(distance = null),
            row(distance = -8.0), // mileage rollback, a negative segment is not counted
        )
        // a 50km short trip was really driven, so cumulative distance must count it
        assertEquals(170.0, SummaryMath.totalDistance(rows), 1e-9)
        // the average per fill uses "each refuel": the two segments 50 and 120
        val avg = SummaryMath.avgDistancePerReoil(rows)
        assertNotNull(avg)
        assertEquals(85.0, avg!!, 1e-9)
    }

    @Test
    fun `average mileage is empty rather than zero when there is no valid segment`() {
        assertNull(SummaryMath.avgDistancePerReoil(listOf(row(distance = null))))
    }

    private fun row(distance: Double?): RecordWithDerived = RecordWithDerived(
        record = KOiLRecordEntity(
            reoilDate = "1998-03-01",
            mileage = 1000.0,
            oilAmount = 40.0,
            payableAmount = 300.0,
            actualAmount = 300.0,
            oilPrice = 7.5,
            oilGrade = "92",
            province = "\u5E7F\u4E1C",
            source = "entry_page",
        ),
        distance = distance,
    )
}
