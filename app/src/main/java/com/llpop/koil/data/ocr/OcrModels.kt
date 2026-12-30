package com.llpop.koil.data.ocr

/**
 * A value extracted from OCR text. The source line is retained for candidate confirmation UI only
 * and is never persisted by the OCR feature.
 */
data class OcrField<T>(
    val value: T?,
    val confidence: Float,
    val sourceLine: String?,
)

enum class ReceiptAmountKind {
    FINAL_PAID,
    DISCOUNTED_RECEIVABLE,
    GROSS_ORDER,
    UNKNOWN,
}

data class ReceiptAmountCandidate(
    val amount: Double,
    val kind: ReceiptAmountKind,
    val label: String?,
    val confidence: Float,
    val sourceLine: String,
)

data class ReceiptOcrResult(
    val fuelAmount: OcrField<Double>?,
    val amountCandidates: List<ReceiptAmountCandidate>,
    val grade: OcrField<String>?,
    val receiptDate: OcrField<String>?,
    val rawText: String,
    /**
     * What the fuel itself cost, taken from the fuel row instead of a paid amount that also covers
     * shop goods. Null when the ticket prints no fuel row.
     */
    val fuelCost: OcrField<Double>? = null,
) {
    val bestAmount: ReceiptAmountCandidate?
        get() = amountCandidates
            .sortedWith(compareByDescending<ReceiptAmountCandidate> { it.kind.priority }
                .thenByDescending { it.confidence })
            .firstOrNull()

    val recognized: Boolean
        get() = fuelAmount?.value != null || amountCandidates.isNotEmpty() || grade?.value != null
}

enum class OdometerKind {
    TOTAL,
    UNKNOWN,
    TRIP,
    EXCLUDED,
}

data class OdometerCandidate(
    val mileage: Double,
    val kind: OdometerKind,
    val confidence: Float,
    val sourceLine: String,
)

data class OdometerOcrResult(
    val candidates: List<OdometerCandidate>,
    val rawText: String,
) {
    val best: OdometerCandidate?
        get() = candidates
            .filter { it.kind != OdometerKind.EXCLUDED }
            .maxByOrNull { it.confidence }
}

internal val ReceiptAmountKind.priority: Int
    get() = when (this) {
        ReceiptAmountKind.FINAL_PAID -> 3
        ReceiptAmountKind.DISCOUNTED_RECEIVABLE -> 2
        ReceiptAmountKind.GROSS_ORDER -> 1
        ReceiptAmountKind.UNKNOWN -> 0
    }

/**
 * Confirmed OCR values for a receipt whose date belongs to a historical record.
 * The backfill sheet remains the only writer and validator; OCR only prefills its fields.
 */
data class OcrBackfillDraft(
    val date: String,
    val volume: String,
    val amount: String,
    val grade: String?,
    val mileage: String,
)
