package com.llpop.koil.domain.logic

import com.llpop.koil.data.local.entity.KOiLRecordEntity

/**
 * Mileage-chain neighbours for several records on the same day.
 *
 * The sort policy is `inChronologicalOrder()` = `compareBy(reoilDate).thenBy(id)`,
 * so records of the same day must enter the chain in id order, never in mileage order:
 * - backfill: the new record has the largest id, so it always comes after all same-day records and its previous neighbour is the last one of that day;
 * - edit: the id is fixed, so the previous neighbour is the largest smaller same-day id and the next neighbour is the smallest larger one.
 *
 * [sameDayById] must be the same-day records in ascending id order (the DAO query already guarantees that).
 */
object MileageChain {

    data class Neighbors(
        val prev: KOiLRecordEntity?,
        val next: KOiLRecordEntity?,
    )

    /** Mileage-chain conflict: the previous record requires `mileage > prev.mileage`, the next one requires `mileage < next.mileage`. */
    data class Conflict(
        val type: String,
        val date: String,
        val value: Double,
    )

    fun conflict(mileage: Double, neighbors: Neighbors): Conflict? {
        val prev = neighbors.prev
        val next = neighbors.next
        return when {
            prev != null && mileage <= prev.mileage ->
                Conflict("prev", prev.reoilDate, prev.mileage)
            next != null && mileage >= next.mileage ->
                Conflict("next", next.reoilDate, next.mileage)
            else -> null
        }
    }

    /**
     * Whether the date is earlier than the first record. It must be skipped when editing the earliest record: that record is the first one itself,
     * and the "second record" obtained after excluding it cannot serve as its previous record, otherwise editing the earliest record is always blocked.
     */
    fun isBeforeFirst(
        date: String,
        mileage: Double?,
        earliest: KOiLRecordEntity?,
        editingId: Long? = null,
    ): Boolean {
        if (earliest == null) return false
        if (editingId != null && earliest.id == editingId) return false
        return date < earliest.reoilDate ||
            (date == earliest.reoilDate && mileage != null && mileage < earliest.mileage)
    }

    fun forBackfill(
        sameDayById: List<KOiLRecordEntity>,
        beforeDate: KOiLRecordEntity?,
        afterDate: KOiLRecordEntity?,
    ): Neighbors = Neighbors(
        prev = sameDayById.lastOrNull() ?: beforeDate,
        next = afterDate,
    )

    fun forEdit(
        sameDayById: List<KOiLRecordEntity>,
        editingId: Long,
        beforeDate: KOiLRecordEntity?,
        afterDate: KOiLRecordEntity?,
    ): Neighbors {
        val prevSameDay = sameDayById.lastOrNull { it.id < editingId }
        val nextSameDay = sameDayById.firstOrNull { it.id > editingId }
        return Neighbors(
            prev = prevSameDay ?: beforeDate,
            next = nextSameDay ?: afterDate,
        )
    }
}
