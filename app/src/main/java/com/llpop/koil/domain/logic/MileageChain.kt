package com.llpop.koil.domain.logic

import com.llpop.koil.data.local.entity.KOiLRecordEntity

/**
 * Mileage-chain neighbours for records on the same day.
 *
 * The chronological policy is date first and mileage within a date. Neighbours are therefore selected by the
 * candidate mileage, not by insertion id: a backfilled lower reading can be inserted before an existing larger one.
 *
 * [sameDayByMileage] must be the same-day records in ascending mileage order (the DAO query guarantees that).
 * New backfill rows have no established position, so their gap is selected from the entered mileage. Existing
 * edits keep the position implied by their stored mileage: changing a reading must not silently swap two fills'
 * full-tank and consumption order.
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

    fun forCandidate(
        candidateMileage: Double?,
        sameDayByMileage: List<KOiLRecordEntity>,
        beforeDate: KOiLRecordEntity?,
        afterDate: KOiLRecordEntity?,
    ): Neighbors {
        val validMileage = candidateMileage?.takeIf { it > 0 }
        val prevSameDay = validMileage?.let { mileage ->
            sameDayByMileage.lastOrNull { it.mileage < mileage }
        }
        val nextSameDay = validMileage?.let { mileage ->
            sameDayByMileage.firstOrNull { it.mileage > mileage }
        }
        return Neighbors(
            prev = prevSameDay ?: beforeDate,
            next = nextSameDay ?: afterDate,
        )
    }

    fun forBackfill(
        candidateMileage: Double?,
        sameDayByMileage: List<KOiLRecordEntity>,
        beforeDate: KOiLRecordEntity?,
        afterDate: KOiLRecordEntity?,
    ): Neighbors = forCandidate(candidateMileage, sameDayByMileage, beforeDate, afterDate)

    fun forEdit(
        existingMileage: Double,
        sameDayExcludingEdited: List<KOiLRecordEntity>,
        beforeDate: KOiLRecordEntity?,
        afterDate: KOiLRecordEntity?,
    ): Neighbors {
        val prevSameDay = sameDayExcludingEdited.lastOrNull { it.mileage < existingMileage }
        val nextSameDay = sameDayExcludingEdited.firstOrNull { it.mileage > existingMileage }
        return Neighbors(
            prev = prevSameDay ?: beforeDate,
            next = nextSameDay ?: afterDate,
        )
    }
}
