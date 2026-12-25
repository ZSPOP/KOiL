package com.llpop.koil.ui.screen.add

import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.domain.logic.RecordValidator
import java.util.Locale

/** The precheck's whole answer: what the page shows in the banner, plus the payable text it should display */
internal data class PrecheckOutcome(
    val precheck: PrecheckResult,
    val payableAmount: String,
)

/**
 * The entry form's live precheck, lifted out of [AddViewModel] so the validation rules can be read in one place
 * instead of interleaved with state plumbing.
 *
 * It is stateless: the caller hands it the current form snapshot and today's date, and it returns both the banner
 * result and the payable text, which is on the same basis as the check that produced it. No flows, no scope, no writes.
 */
internal class AddPrecheckEngine(
    private val recordDao: KOiLRecordDao,
    private val syncer: OilPriceDbSyncer,
) {

    /** Live precheck: duplicate / decreasing mileage / trip distance / price deviation / amount validation / date validation / readiness */
    suspend fun evaluate(state: AddUiState, today: String): PrecheckOutcome {
        val mileage = state.mileage.toDoubleOrNull()
        val amount = state.oilAmount.toDoubleOrNull()
        val actual = state.actualAmount.toDoubleOrNull()

        var isDuplicate = false
        var mileageDecreased = false
        var distanceKm: Double? = null
        var priceDeviationPct: Double? = null
        var priceDeviationExceeded = false
        var amountOverPayable = false
        var oilOverTank = false
        var effectivePayable: Double? = null
        var messageKey = "default"
        // The day's historical reference price (the same basis as the deviation check). It is also needed for payable when paid is empty:
        // otherwise payable first shows the current price and recomputes by the reference price once paid is filled, making the same number jump.
        val lookupDate = state.date.ifBlank { today }
        val dbReferencePrice = runCatching {
            syncer.referencePrice(state.province, state.oilGrade, lookupDate)
        }.getOrNull()
        var messageArgs: List<Any> = emptyList()

        // The date is fixed to today (the entry page is not editable): same day + same mileage duplicates are blocked
        if (state.date.isNotBlank() && mileage != null) {
            val count = recordDao.countSameDayMileage(state.date, mileage)
            isDuplicate = count > 0
        }

        // Mileage check: this mileage must be > the previous one (equal or lower are both blocked)
        val last = state.lastRecord
        if (last != null && mileage != null) {
            if (mileage <= last.mileage) {
                mileageDecreased = true
            } else {
                distanceKm = mileage - last.mileage
            }
        }

        // Deviation check (A first + B as fallback, threshold = the settings page's price deviation):
        // A: with the day's historical reference price → paid unit price vs today's reference price, above the threshold blocks
        // B: without a reference price → fall back to paid vs payable (|paid − payable| ÷ payable), above the threshold blocks
        // Hard rule: paid > payable always blocks, paid = payable is allowed
        if (amount != null && amount.isFinite() && amount > 0 &&
            actual != null && actual.isFinite() && actual > 0
        ) {
            val result = syncer.checkDeviation(state.province, state.oilGrade, lookupDate, amount, actual)
            val threshold = result.thresholdPercent
            // Payable may only derive from "reference price × volume": the stale payable in state must not be trusted,
            // otherwise after switching grade / province the precheck judges with the old payable and may let through paid > new payable.
            val referencePrice = result.referencePrice
                ?.takeIf { it.isFinite() && it > 0 }
                ?: dbReferencePrice
                ?: state.currentPrice?.takeIf { it.isFinite() && it > 0 }
            effectivePayable = referencePrice
                ?.let { amount * it }
                ?.takeIf { it.isFinite() && it >= 0 }
            if (result.referencePrice != null && result.referencePrice > 0) {
                // A: with a reference price, the reference-price deviation is used directly
                priceDeviationPct = result.deviationPercent
                priceDeviationExceeded = result.hasDeviation
            } else {
                // B: without one, fall back to paid vs payable
                val pct = if (effectivePayable != null && effectivePayable > 0)
                    kotlin.math.abs(actual - effectivePayable) / effectivePayable * 100 else 0.0
                priceDeviationPct = pct
                priceDeviationExceeded = pct > threshold
            }
        }

        // paid > payable always blocks, compared at the cent precision displayed in both amount fields.
        if (actual != null && effectivePayable != null && effectivePayable > 0 &&
            NumberFormat.isPaidOverPayableAtDisplay(actual, effectivePayable)
        ) {
            amountOverPayable = true
        }

        // Tank capacity check: volume > capacity → error
        if (amount != null && amount > state.tankCapacity && state.tankCapacity > 0) {
            oilOverTank = true
        }

        val fieldsValid = mileage != null && amount != null && actual != null &&
            RecordValidator.isValidRecord(
                state.date,
                mileage,
                amount,
                effectivePayable ?: actual,
                actual,
            )

        val isReady = fieldsValid &&
            !isDuplicate && !mileageDecreased &&
            !amountOverPayable && !oilOverTank &&
            !priceDeviationExceeded

        when {
            isDuplicate -> messageKey = "duplicate"
            mileageDecreased -> {
                messageKey = "mileage_decreased"
                messageArgs = listOf(last?.mileage?.toInt() ?: 0)
            }
            amountOverPayable -> messageKey = "over_payable"
            oilOverTank -> {
                messageKey = "over_tank"
                messageArgs = listOf(state.tankCapacity.toInt())
            }
            priceDeviationExceeded -> {
                messageKey = "deviation"
                messageArgs = listOf(priceDeviationPct ?: 0.0)
            }
            isReady -> {
                // Discount amount = displayed payable − displayed paid; paid ≥ payable means no discount.
                // No need to test actual != null: isReady = fieldsValid && …, and fieldsValid already contains
                // actual != null, so within this branch actual is smart-cast to a non-null Double.
                val discount = effectivePayable?.let {
                    NumberFormat.discountAtDisplay(it, actual)
                } ?: 0.0
                messageKey = "ready"
                messageArgs = listOf(distanceKm ?: 0.0, discount)
            }
            else -> messageKey = "default"
        }

        // Payable derives from "volume × reference price", regardless of whether paid is filled:
        // previously effectivePayable was computed only in the deviation branch above when paid had a value,
        // and with paid empty it fell through to be cleared to an empty string — showing "to be computed" even after the volume was entered,
        // until paid was filled. A fallback independent of paid is added here.
        if (effectivePayable == null) {
            // The same basis as the validation branch above: prefer the day's historical reference price, use the current price only without one
            val fallbackPrice = dbReferencePrice ?: state.currentPrice?.takeIf { it.isFinite() && it > 0 }
            if (amount != null && amount.isFinite() && amount > 0 && fallbackPrice != null) {
                effectivePayable = amount * fallbackPrice
            }
        }

        // The payable display is synced to the reference-price basis this precheck really used; cleared when price / volume is invalid
        val payableText = effectivePayable
            ?.takeIf { it.isFinite() && it >= 0 }
            ?.let { String.format(Locale.ROOT, "%.2f", it) }
            ?: ""

        return PrecheckOutcome(
            precheck = PrecheckResult(
                isDuplicate = isDuplicate,
                mileageDecreased = mileageDecreased,
                distanceKm = distanceKm,
                priceDeviationPct = priceDeviationPct,
                priceDeviationExceeded = priceDeviationExceeded,
                amountOverPayable = amountOverPayable,
                oilOverTank = oilOverTank,
                isReady = isReady,
                messageKey = messageKey,
                messageArgs = messageArgs,
            ),
            payableAmount = payableText,
        )
    }
}
