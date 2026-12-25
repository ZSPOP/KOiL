package com.llpop.koil.ui.screen.records

import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.oil.FuelGrades
import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.domain.logic.MileageChain
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.domain.logic.RecordValidator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import java.util.Locale

/**
 * The two dialogs' validation: the edit card and the back-entry card.
 *
 * Both follow the same rules - date boundary, same-day duplicate, the two-way mileage chain, the deviation
 * A+B basis, paid over payable, and tank capacity - and differ only in which neighbour set they look at
 * and which block of [DialogUiState] they write. They were two ~135 line functions inside
 * [RecordsViewModel] doing the same thing twice; keeping them side by side here is what makes the
 * shared rules visible, and the view model is left with the dialogs' state transitions and saving.
 */
internal class RecordsPrecheckEngine(
    private val recordDao: KOiLRecordDao,
    private val priceDao: KOiLPriceDao,
    private val settings: AppSettings,
    private val syncer: OilPriceDbSyncer,
    private val dialogState: MutableStateFlow<DialogUiState>,
) {

    /** The edit card's payable computed automatically (aligned with the back-entry card's [updateBackfillPayable]), refreshed instantly when volume / grade / reference price change; cleared to "to be computed" when not computable */
    fun updateEditPayable() {
        val s = dialogState.value
        val amount = s.editOilAmount.toDoubleOrNull()
        val price = s.editReferencePrice
        val payable = if (amount != null && amount.isFinite() && amount > 0 &&
            price != null && price.isFinite() && price > 0
        ) {
            (amount * price).takeIf { it.isFinite() && it >= 0 }
                ?.let { String.format(Locale.ROOT, "%.2f", it) }
        } else null
        dialogState.update { it.copy(editPayableAmount = payable ?: "") }
    }

    /** Back-entry card payable computed automatically, cleared to "to be computed" when not computable */
    fun updateBackfillPayable() {
        val s = dialogState.value
        val amount = s.backfillOilAmount.toDoubleOrNull()
        val price = s.backfillReferencePrice
        val payable = if (amount != null && amount.isFinite() && amount > 0 &&
            price != null && price.isFinite() && price > 0
        ) {
            (amount * price).takeIf { it.isFinite() && it >= 0 }
                ?.let { String.format(Locale.ROOT, "%.2f", it) }
        } else null
        dialogState.update { it.copy(backfillPayableAmount = payable ?: "") }
    }

    /** Edit validation (replicating the back-entry card: date boundary / same-day duplicate / two-way mileage chain + deviation A+B / paid > payable / tank capacity; the only differences: the date is read-only and the record's own id is excluded) */
    suspend fun runEditPrecheck() {
        val s = dialogState.value
        val r = s.editingRecord ?: return
        val grade = s.editGrade
        val date = s.editDate
        val mileage = s.editMileage.toDoubleOrNull()
        val amount = s.editOilAmount.toDoubleOrNull()
        val actual = s.editActualAmount.toDoubleOrNull()
        val province = s.editProvince.ifBlank { settings.defaultProvince.first() }
        // Reference unit price (the latest price ≤ the refuel date)
        val label = FuelGrades.normalize(grade) ?: FuelGrades.GAS92
        val refPrice = if (date.isNotBlank()) priceDao.getLatestPrice(province, label, date)?.price else null
        // Tank capacity (home page basis)
        val tankCapacity = settings.tankCapacity.first().toDouble()

        var beforeFirst = false
        var sameDayExists = false
        var mileageConflictType = ""
        var mileageConflictDate = ""
        var mileageConflictValue = 0.0
        var devPct: Double? = null
        var devExceeded = false
        var overPayable = false
        var overTank = false
        var effectivePayable: Double? = null
        var rangeMin: Double? = null
        var rangeMax: Double? = null

        if (date.isNotBlank()) {
            // 1) Not earlier than the first row (skipped when the edit target is the earliest record itself: it has no "previous row",
            //    and after excluding itself the second row cannot serve as the previous row, otherwise editing the earliest record is always beforeFirst)
            val earliest = recordDao.getEarliest()
            beforeFirst = MileageChain.isBeforeFirst(date, mileage, earliest, editingId = r.id)
            // 2) Same-day same-mileage duplicate (excluding itself)
            val sameDay = recordDao.getSameDayRecordsExcluding(date, r.id)
            if (mileage != null) {
                sameDayExists = sameDay.any { it.mileage == mileage }
            }
            // 3) Mileage chain: same-day records participate in id order, not just the cross-day prev/next.
            //    The edit target's id is fixed → the previous neighbour = the largest of the same-day ids that are smaller, the next neighbour = the smallest of those that are larger.
            val chain = MileageChain.forEdit(
                sameDayById = sameDay,
                editingId = r.id,
                beforeDate = recordDao.getBeforeDate(date),
                afterDate = recordDao.getAfterDate(date),
            )
            val prev = chain.prev
            val next = chain.next
            if (mileage != null && mileage > 0) {
                val conflict = MileageChain.conflict(mileage, chain)
                if (conflict != null) {
                    mileageConflictType = conflict.type
                    mileageConflictDate = conflict.date
                    mileageConflictValue = conflict.value
                }
            }
            // 4) The mileage range accepted for that date (prev+1 ~ next-1, null on the unbounded side)
            rangeMin = prev?.let { it.mileage + 1 }
            rangeMax = next?.let { it.mileage - 1 }
            if (rangeMin != null && rangeMax != null && rangeMin > rangeMax) {
                rangeMin = null
                rangeMax = null
            }
        }

        // 4) Price deviation (home page basis A+B: A the reference-price deviation first, B paid vs payable without a reference price, threshold = settings page)
        if (date.isNotBlank() && amount != null && amount.isFinite() && amount > 0 &&
            actual != null && actual.isFinite() && actual > 0
        ) {
            val result = syncer.checkDeviation(province, grade, date, amount, actual)
            val threshold = result.thresholdPercent
            // Payable may only be recomputed as "current reference price × volume"; the possibly lagging payableInput in the dialog must not be used,
            // otherwise after a grade / province switch, paid > the new payable would still be let through by the old payable.
            val referencePrice = result.referencePrice
                ?.takeIf { it.isFinite() && it > 0 }
                ?: refPrice?.takeIf { it.isFinite() && it > 0 }
            effectivePayable = referencePrice
                ?.let { amount * it }
                ?.takeIf { it.isFinite() && it >= 0 }
            if (result.referencePrice != null && result.referencePrice > 0) {
                devPct = result.deviationPercent
                devExceeded = result.hasDeviation
            } else {
                val pct = if (effectivePayable != null && effectivePayable > 0)
                    kotlin.math.abs(actual - effectivePayable) / effectivePayable * 100 else 0.0
                devPct = pct
                devExceeded = pct > threshold
            }
            // 5) paid > payable always blocks, compared at displayed cent precision.
            if (effectivePayable != null && effectivePayable > 0 &&
                NumberFormat.isPaidOverPayableAtDisplay(actual, effectivePayable)
            ) {
                overPayable = true
            }
        }
        // 6) Tank capacity (volume > tank capacity)
        if (amount != null && amount > tankCapacity && tankCapacity > 0) {
            overTank = true
        }

        val fieldsValid = mileage != null && amount != null && actual != null &&
            RecordValidator.isValidRecord(
                date,
                mileage,
                amount,
                effectivePayable ?: actual,
                actual,
            )
        val ready = fieldsValid &&
            !beforeFirst && !sameDayExists &&
            mileageConflictType.isEmpty() &&
            !devExceeded && !overPayable && !overTank

        // Merged with update, writing only the precheck result fields (avoiding a whole write-back with the `s.copy(...)` captured at the start,
        // which would overwrite what the user kept typing during the precheck with a stale snapshot, "swallowing" the input).
        dialogState.update {
            it.copy(
                editReferencePrice = refPrice,
                editDeviationPct = devPct,
                editDeviationExceeded = devExceeded,
                editBeforeFirst = beforeFirst,
                editSameDayExists = sameDayExists,
                editMileageConflictType = mileageConflictType,
                editMileageConflictDate = mileageConflictDate,
                editMileageConflictValue = mileageConflictValue,
                editOverPayable = overPayable,
                editOverTank = overTank,
                editTankCapacity = tankCapacity,
                editRangeMin = rangeMin,
                editRangeMax = rangeMax,
                editReady = ready,
                saveError = false,
            )
        }
        // Refresh the automatic payable as soon as the reference price is ready (so the opened dialog does not stay at "to be computed")
        updateEditPayable()
    }

    /** Back-entry deviation precheck (user-confirmed rules: date boundary / same-day duplicate / two-way mileage chain + home page basis A+B deviation / paid > payable / tank capacity) */
    suspend fun runBackfillPrecheck() {
        val s = dialogState.value
        val grade = s.backfillGrade
        val date = s.backfillDate
        val mileage = s.backfillMileage.toDoubleOrNull()
        val amount = s.backfillOilAmount.toDoubleOrNull()
        val actual = s.backfillActualAmount.toDoubleOrNull()
        val province = s.backfillProvince.ifBlank { settings.defaultProvince.first() }
        // Reference unit price (the latest price ≤ the refuel date)
        val label = FuelGrades.normalize(grade) ?: FuelGrades.GAS92
        val refPrice = if (date.isNotBlank()) priceDao.getLatestPrice(province, label, date)?.price else null
        // Tank capacity (home page basis)
        val tankCapacity = settings.tankCapacity.first().toDouble()

        var beforeFirst = false
        var sameDayExists = false
        var mileageConflictType = ""
        var mileageConflictDate = ""
        var mileageConflictValue = 0.0
        var devPct: Double? = null
        var devExceeded = false
        var overPayable = false
        var overTank = false
        var effectivePayable: Double? = null
        var rangeMin: Double? = null
        var rangeMax: Double? = null

        if (date.isNotBlank()) {
            // 1) Not earlier than the first row (date < firstDate, or same day with a smaller mileage)
            val earliest = recordDao.getEarliest()
            beforeFirst = MileageChain.isBeforeFirst(date, mileage, earliest)
            // 2) Same-day same-mileage duplicate
            val sameDay = recordDao.getSameDayRecords(date)
            if (mileage != null) {
                sameDayExists = sameDay.any { it.mileage == mileage }
            }
            // 3) Mileage chain: a back-entered new record's id is necessarily greater than every existing record, so the same-day chain tail is the last same-day row;
            //    with other same-day records, the new mileage must be greater than the same-day maximum, otherwise a negative-mileage segment is derived.
            val chain = MileageChain.forBackfill(
                sameDayById = sameDay,
                beforeDate = recordDao.getBeforeDate(date),
                afterDate = recordDao.getAfterDate(date),
            )
            val prev = chain.prev
            val next = chain.next
            if (mileage != null && mileage > 0) {
                val conflict = MileageChain.conflict(mileage, chain)
                if (conflict != null) {
                    mileageConflictType = conflict.type
                    mileageConflictDate = conflict.date
                    mileageConflictValue = conflict.value
                }
            }
            // 4) The mileage range accepted for that range after a date is chosen (prev+1 ~ next-1, null on the unbounded side)
            rangeMin = prev?.let { it.mileage + 1 }
            rangeMax = next?.let { it.mileage - 1 }
            if (rangeMin != null && rangeMax != null && rangeMin > rangeMax) {
                // Range anomaly (the previous row is greater than the next) → no range hint; only a mileage chain conflict blocks
                rangeMin = null
                rangeMax = null
            }
        }

        // 4) Price deviation (home page basis A+B: A the reference-price deviation first, B paid vs payable without a reference price, threshold = settings page)
        if (date.isNotBlank() && amount != null && amount.isFinite() && amount > 0 &&
            actual != null && actual.isFinite() && actual > 0
        ) {
            val result = syncer.checkDeviation(province, grade, date, amount, actual)
            val threshold = result.thresholdPercent
            // Payable may only be recomputed as "current reference price × volume"; the possibly lagging payableInput in the dialog must not be used,
            // otherwise after a grade / province switch, paid > the new payable would still be let through by the old payable.
            val referencePrice = result.referencePrice
                ?.takeIf { it.isFinite() && it > 0 }
                ?: refPrice?.takeIf { it.isFinite() && it > 0 }
            effectivePayable = referencePrice
                ?.let { amount * it }
                ?.takeIf { it.isFinite() && it >= 0 }
            if (result.referencePrice != null && result.referencePrice > 0) {
                devPct = result.deviationPercent
                devExceeded = result.hasDeviation
            } else {
                val pct = if (effectivePayable != null && effectivePayable > 0)
                    kotlin.math.abs(actual - effectivePayable) / effectivePayable * 100 else 0.0
                devPct = pct
                devExceeded = pct > threshold
            }
            // 5) paid > payable always blocks, compared at displayed cent precision.
            if (effectivePayable != null && effectivePayable > 0 &&
                NumberFormat.isPaidOverPayableAtDisplay(actual, effectivePayable)
            ) {
                overPayable = true
            }
        }
        // 6) Tank capacity (volume > tank capacity)
        if (amount != null && amount > tankCapacity && tankCapacity > 0) {
            overTank = true
        }

        val fieldsValid = mileage != null && amount != null && actual != null &&
            RecordValidator.isValidRecord(
                date,
                mileage,
                amount,
                effectivePayable ?: actual,
                actual,
            )
        val ready = fieldsValid &&
            !beforeFirst && !sameDayExists &&
            mileageConflictType.isEmpty() &&
            !devExceeded && !overPayable && !overTank

        // Same as the edit card — no whole write-back of a stale snapshot, avoiding overwriting new input during the precheck
        dialogState.update {
            it.copy(
                backfillReferencePrice = refPrice,
                backfillBeforeFirst = beforeFirst,
                backfillSameDayExists = sameDayExists,
                backfillMileageConflictType = mileageConflictType,
                backfillMileageConflictDate = mileageConflictDate,
                backfillMileageConflictValue = mileageConflictValue,
                backfillDeviationPct = devPct,
                backfillDeviationExceeded = devExceeded,
                backfillOverPayable = overPayable,
                backfillOverTank = overTank,
                backfillRangeMin = rangeMin,
                backfillRangeMax = rangeMax,
                backfillTankCapacity = tankCapacity,
                backfillReady = ready,
                saveError = false,
            )
        }
        // Refresh the automatic payable as soon as the reference price is ready (so the opened dialog does not stay at "to be computed")
        updateBackfillPayable()
    }
}
