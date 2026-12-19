package com.llpop.koil.domain.logic

/**
 * Overview statistics policy (pure functions, unit-test friendly).
 *
 * "Total mileage" and "consumption / cost per km" are two separate policies:
 * - total mileage = every non-negative valid mileage segment (short trips were really driven and must count);
 * - consumption / cost per km = weighted over closed full-tank intervals (Σfuel/Σmileage, including short-trip intervals — the ledger is unbiased),
 *   interval aggregation lives in OverviewViewModel.computeSummary and the UI marks single short trips as low confidence (see DerivedCalculator).
 */
object SummaryMath {

    /** Mileage segments that count toward total mileage (excluding null, negative and non-finite values) */
    fun distanceSegments(rows: List<RecordWithDerived>): List<Double> =
        rows.mapNotNull { row ->
            row.distance?.takeIf { it.isFinite() && it >= 0 }
        }

    /** Total mileage: includes short-trip segments < 100km */
    fun totalDistance(rows: List<RecordWithDerived>): Double =
        distanceSegments(rows).sum()

    /** Average mileage per refuel: follows the "per refuel" meaning and uses every valid mileage segment */
    fun avgDistancePerReoil(rows: List<RecordWithDerived>): Double? {
        val segments = distanceSegments(rows)
        return if (segments.isEmpty()) null else segments.sum() / segments.size
    }
}
