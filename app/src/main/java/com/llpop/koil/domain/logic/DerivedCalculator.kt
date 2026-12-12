package com.llpop.koil.domain.logic

import com.llpop.koil.data.local.entity.KOiLRecordEntity
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Derived fuel-consumption state (not persisted, computed at query time).
 * - HIGH/NORMAL/LOW: a closed full-tank interval, judged by how far the interval average swings up or down;
 * - PENDING: a full-tank anchor exists and settlement waits for the next fill-up (half-tank records / full-tank records with a non-positive interval distance);
 * - NO_BASE: no full-tank anchor yet (half-tank records before the anchor / the first full-tank record itself).
 */
enum class ConsumptionStatus { HIGH, NORMAL, LOW, PENDING, NO_BASE }

/** Derived fields of a single record (not persisted, computed at query time) */
data class RecordWithDerived(
    val record: KOiLRecordEntity,
    val distance: Double? = null,
    val oilDays: Long? = null,
    val unitPricePayable: Double? = null,
    val unitPriceActual: Double? = null,
    val oilConsumption: Double? = null,
    val costPerKm: Double? = null,
    val consumptionStatus: ConsumptionStatus = ConsumptionStatus.NORMAL,
    val deviationPct: Double = 0.0,
    /** The mileage segment is negative (odometer rollback / typo) — this is a data anomaly, not "short trip, no consumption" */
    val distanceAnomaly: Boolean = false,
    /** Mileage of the full-tank interval settled by this record (anchor mileage → this record's mileage); always paired with [spanOil]/[spanActual] */
    val spanDistance: Double? = null,
    /** Fuel added across the full-tank interval (including this record, L); feeds the ledger weighting and the expanded detail */
    val spanOil: Double? = null,
    /** Amount actually paid across the full-tank interval (including this record, CNY); feeds the ledger weighting */
    val spanActual: Double? = null,
    /** The full-tank interval is < [MIN_DISTANCE] (short trip): a single figure is easy to distort, so it is marked "short-trip reference" and hidden from trends; the ledger still counts it */
    val shortInterval: Boolean = false,
    /** Pending totals: number of records since the anchor (including this one); paired with [pendingOil]/[pendingActual] (0/null when there is no anchor) */
    val pendingCount: Int = 0,
    /** Pending accumulated fuel (L); a half-tank record without an anchor does not accumulate (the last full-up time is unknown), so it stays null */
    val pendingOil: Double? = null,
    /** Pending accumulated amount paid (CNY) */
    val pendingActual: Double? = null,
    /**
     * Which full-tank settlement finally absorbs this pending record (that settlement's date, ISO); null = no full tank afterwards yet,
     * still waiting. It is paired with [settledConsumption] and serves one purpose: to say "where it went" —
     * the fuel and mileage of that interval are not this record's alone, so this record never produces a consumption figure of its own.
     */
    val settledByDate: String? = null,
    /** Consumption of the full-tank interval that absorbs it (L/100km), i.e. the figure that full-tank record settled */
    val settledConsumption: Double? = null,
    /**
     * The absorbing interval is a short trip (< [MIN_DISTANCE]): the figure still holds but a single record distorts easily, and the full-tank
     * card carries the "short-trip reference" label — it must be labelled here too, otherwise the merged copy makes it look like a trustworthy interval value.
     */
    val settledShortInterval: Boolean = false,
)

/**
 * Unified derived-data calculator for fuel records: the overview page / CSV export / backup derivation share one policy so the three never drift.
 * Input may arrive in any order; internally everything is normalized to ascending (reoilDate, id) (otherwise several records on the same day
 * are computed as negative mileage, see [inChronologicalOrder]).
 *
 * Full-tank anchor algorithm: consumption is settled only over "full tank → full tank" intervals. The anchor is the latest fill-up (nozzle click-off, independent of the amount);
 * the anchor's own fuel belongs to the previous interval and is not accumulated. Filling up closes the interval: mileage = this record − anchor, fuel = the sum of
 * all records after the anchor, including this one. Both ends full ⇒ the fuel added inside the interval must have been burned, regardless of the half-tank ratios in between.
 * A half tank only accumulates fuel/amount and produces nothing (PENDING). A full tank with interval > 0 closes and settles — a short trip (< [MIN_DISTANCE])
 * produces and counts toward the ledger as well (so Σfuel/Σmileage strictly equals total fuel/total mileage); it is only flagged
 * [RecordWithDerived.shortInterval] so the UI marks it "short-trip reference" and hides it from trends. A full tank with interval ≤ 0 (refuel at the same point /
 * odometer rollback) produces nothing, keeps the anchor and keeps the pending totals — keeping them is the only option that keeps the ledger exact.
 * Historical data defaults isFullTank to true ⇒ every record is an anchor ⇒ degrades to "segment-by-segment settlement", the same policy as before the upgrade.
 *
 * Implementation notes: a negative mileage segment is flagged separately via [RecordWithDerived.distanceAnomaly] and kept apart from pending/short-trip;
 * date parsing for several records on the same day is memoized so a large table does not re-parse the same date over and over.
 */
object DerivedCalculator {
    /** When a full-tank interval is shorter than this (km), the single figure is marked "short-trip reference" (the ledger still counts it, see shortInterval) */
    const val MIN_DISTANCE = 100.0

    // ISO_LOCAL_DATE (strict parsing) — ofPattern defaults to SMART, which silently corrects 2026-02-30 to 02-28;
    // a dirty date should be recognized as an anomaly, not "guessed" into a legal date.
    private val dateFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    fun compute(sorted: List<KOiLRecordEntity>, abnormalPct: Double): List<RecordWithDerived> {
        // Defensive normalization: the DAO's observeAll is DESC, getRange sorts by date only, and import order is arbitrary;
        // the mileage segment depends on neighbouring records, so a wrong order is a wrong consumption figure — this is the last guard for it.
        val ordered = sorted.inChronologicalOrder()
        val result = ArrayList<RecordWithDerived>(ordered.size)
        val epochDays = HashMap<String, Long>(minOf(ordered.size, 1024))
        // Illegal dates are cached behind a sentinel so the same dirty date does not re-enter the exception branch
        fun epochDay(date: String): Long = epochDays.getOrPut(date) {
            runCatching { LocalDate.parse(date, dateFormatter).toEpochDay() }.getOrDefault(Long.MIN_VALUE)
        }

        // Full-tank anchor state: a null anchorMileage means no usable anchor yet (before the first record / never filled up)
        var anchorMileage: Double? = null
        var spanOilAcc = 0.0
        var spanActualAcc = 0.0
        var anchorCount = 0

        var prev: KOiLRecordEntity? = null
        for (r in ordered) {
            val distance = prev?.let { r.mileage - it.mileage }
            val oilDays = prev?.let { p ->
                val currentEpochDay = epochDay(r.reoilDate)
                val previousEpochDay = epochDay(p.reoilDate)
                if (currentEpochDay == Long.MIN_VALUE || previousEpochDay == Long.MIN_VALUE) null
                else currentEpochDay - previousEpochDay
            }
            val unitPricePayable = if (r.oilAmount > 0) r.payableAmount / r.oilAmount else null
            val unitPriceActual = if (r.oilAmount > 0) r.actualAmount / r.oilAmount else null
            val anomaly = distance != null && distance < 0

            var oilConsumption: Double? = null
            var costPerKm: Double? = null
            var spanDistance: Double? = null
            var spanOilOut: Double? = null
            var spanActualOut: Double? = null
            var shortInterval = false
            var status = ConsumptionStatus.NORMAL
            var pendingCount = 0
            var pendingOil: Double? = null
            var pendingActual: Double? = null

            if (anchorMileage == null) {
                // No anchor yet: the first full-tank record becomes the anchor (the UI says "full-tank baseline established");
                // half-tank records do not accumulate — the last full-up time is unknown, so no interval baseline exists (the UI says "no full-tank baseline yet").
                if (r.isFullTank) {
                    anchorMileage = r.mileage
                    spanOilAcc = 0.0
                    spanActualAcc = 0.0
                    anchorCount = 0
                }
                status = ConsumptionStatus.NO_BASE
            } else {
                spanOilAcc += r.oilAmount
                spanActualAcc += r.actualAmount
                anchorCount++
                if (!r.isFullTank) {
                    // Half tank: produces nothing, the anchor stays, fuel/amount keep accumulating until the next full tank
                    status = ConsumptionStatus.PENDING
                    pendingCount = anchorCount
                    pendingOil = spanOilAcc
                    pendingActual = spanActualAcc
                } else {
                    val span = r.mileage - anchorMileage
                    when {
                        // Full tank with a positive interval distance → close and settle (short trips settle as well, flagged shortInterval); this record becomes the new anchor
                        span > 0.0 -> {
                            oilConsumption = spanOilAcc / span * 100
                            costPerKm = spanActualAcc / span
                            spanDistance = span
                            spanOilOut = spanOilAcc
                            spanActualOut = spanActualAcc
                            shortInterval = span < MIN_DISTANCE
                            anchorMileage = r.mileage
                            spanOilAcc = 0.0
                            spanActualAcc = 0.0
                            anchorCount = 0
                        }
                        // Full tank with a zero/negative interval (refuel at the same point / odometer rollback): a data anomaly,
                        // the anchor stays, the pending totals are kept, and settlement waits for the next full-tank record with a normal distance
                        else -> {
                            status = ConsumptionStatus.PENDING
                            pendingCount = anchorCount
                            pendingOil = spanOilAcc
                            pendingActual = spanActualAcc
                        }
                    }
                }
            }

            result.add(
                RecordWithDerived(
                    record = r,
                    distance = distance,
                    oilDays = oilDays,
                    unitPricePayable = unitPricePayable?.let(NumberFormat::roundToHundredth),
                    unitPriceActual = unitPriceActual?.let(NumberFormat::roundToHundredth),
                    oilConsumption = oilConsumption?.let(NumberFormat::roundToHundredth),
                    costPerKm = costPerKm?.let(NumberFormat::roundToHundredth),
                    consumptionStatus = status,
                    spanDistance = spanDistance,
                    spanOil = spanOilOut,
                    spanActual = spanActualOut,
                    shortInterval = shortInterval,
                    pendingCount = pendingCount,
                    pendingOil = pendingOil?.let(NumberFormat::roundToHundredth),
                    pendingActual = pendingActual?.let(NumberFormat::roundToHundredth),
                    distanceAnomaly = anomaly,
                )
            )
            prev = r
        }
        // Anomaly detection only uses normally closed intervals (!shortInterval): a short trip's single figure distorts easily,
        // so it stays out of the average/HIGH/LOW/anomaly counts/colouring and keeps NORMAL + deviationPct=0 ("short-trip reference" is display-only);
        // the ledger is unaffected — it weights the span* fields as Σfuel/Σmileage, and short trips count as usual.
        val validConsumptions = result.filter { !it.shortInterval }.mapNotNull { it.oilConsumption }
        if (validConsumptions.isNotEmpty()) {
            val avg = validConsumptions.average()
            val high = avg * (1 + abnormalPct / 100.0)
            val low = avg * (1 - abnormalPct / 100.0)
            for (i in result.indices) {
                val d = result[i]
                if (d.oilConsumption == null || d.shortInterval) continue // PENDING/NO_BASE/short trip keep the defaults
                val status = when {
                    d.oilConsumption > high -> ConsumptionStatus.HIGH
                    d.oilConsumption < low -> ConsumptionStatus.LOW
                    else -> ConsumptionStatus.NORMAL
                }
                val dev = if (avg > 0) (d.oilConsumption - avg) / avg * 100 else 0.0
                result[i] = d.copy(consumptionStatus = status, deviationPct = dev)
            }
        }
        // Backfill the "destination" of pending records: sweep backwards and, for every PENDING record, find the first full tank
        // after it that actually closed and settled, recording that date and the interval consumption it produced. A half tank's fuel is merged into that
        // settlement, so this record never shows a figure itself — the list should say "merged into which day and interval", not attach the same interval consumption to two rows.
        var settleDate: String? = null
        var settleConsumption: Double? = null
        var settleShort = false
        for (i in result.indices.reversed()) {
            val d = result[i]
            if (d.oilConsumption != null) {
                settleDate = d.record.reoilDate
                settleConsumption = d.oilConsumption
                settleShort = d.shortInterval
            } else if (d.consumptionStatus == ConsumptionStatus.PENDING && settleDate != null) {
                result[i] = d.copy(
                    settledByDate = settleDate,
                    settledConsumption = settleConsumption,
                    settledShortInterval = settleShort,
                )
            }
        }
        return result
    }

    // Derived values round to 2 places through NumberFormat.roundToHundredth (the same HALF_UP policy as display); no local implementation.

    /** Day difference between dates for UI/export reuse; an illegal date returns null */
    fun daysBetween(from: String, to: String): Long? = runCatching {
        ChronoUnit.DAYS.between(LocalDate.parse(from, dateFormatter), LocalDate.parse(to, dateFormatter))
    }.getOrNull()
}
