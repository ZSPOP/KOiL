package com.llpop.koil.data.oil

import com.llpop.koil.data.local.dao.KOiLPriceDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The single price-lookup policy for "today's reference price".
 *
 * The unit price shown on the entry card, the amount due and the deviation check must all read from here, otherwise the same scenario shows two numbers
 * (displayed from one price while the paid amount is empty, then recomputed from another once it is filled in).
 *
 * Rules:
 * - only the latest row already effective "≤ the given date" (a window day does not use the next day's new price early);
 * - the price must be > 0 and finite, dirty rows count as absent;
 * - a missing grade falls back to 92# uniformly, matching the UI default (it used to query the raw grade while the UI used 92#, so the two diverged).
 */
object PriceLookup {

    /** An unknown grade falls back to 92# uniformly, avoiding "the UI computes with 92# while the check cannot find the raw string" */
    const val DEFAULT_GRADE: String = FuelGrades.GAS92

    /** Storage code for a grade: unknown or legacy labels fall back to 92, so a query never uses a display label. */
    fun gradeCode(grade: String): String = FuelGrades.normalize(grade) ?: DEFAULT_GRADE

    /**
     * Returns a label only for a known grade, null for unknown.
     * The write path must use it: falling an unknown grade back to 92# would write another product's price into the database as 92,
     * and it would later be shown as a real price and take part in change comparisons. That path should rather skip the row.
     */
    fun gradeCodeOrNull(grade: String): String? = FuelGrades.normalize(grade)

    private fun Double.validPrice(): Double? = takeIf { it > 0 && it.isFinite() }

    /** One-shot lookup (validation / fallback paths); null when no row or an invalid price */
    suspend fun referencePrice(
        dao: KOiLPriceDao,
        province: String,
        grade: String,
        date: String,
    ): Double? {
        if (province.isBlank() || date.isBlank()) return null
        return dao.getLatestPrice(province, gradeCode(grade), date)?.price?.validPrice()
    }

    /** Reactive lookup (UI display path): refreshes automatically after database writes (seeding / adjustment updates) */
    fun observeReferencePrice(
        dao: KOiLPriceDao,
        province: String,
        grade: String,
        date: String,
    ): Flow<Double?> =
        dao.observeNewestUpTo(province, gradeCode(grade), date)
            .map { it?.price?.validPrice() }
}
