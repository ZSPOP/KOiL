package com.llpop.koil.data.ocr

/**
 * Decides whether a recognition pass delivered what the confirm screen needs, and how much a pass is
 * worth when two passes are compared.
 *
 * The recognizer is run a second time on a contrast-normalised copy only when the first pass leaves a
 * field the sheet would show empty. Keeping the decision here rather than in the dialog means the
 * extra pass stays off the common path: a ticket whose amount and volume are already read is never
 * processed twice, and the rule can be unit tested without a camera.
 */
object OcrRetryPolicy {

    /**
     * A receipt pass deserves a second try while either value the sheet prefills is still missing.
     *
     * The grade and the date are deliberately not part of this test: they are printed far more
     * reliably than the amount, so requiring them would fire the extra pass on tickets that are
     * already complete enough to fill in.
     */
    fun receiptNeedsRetry(result: ReceiptOcrResult): Boolean =
        result.amountCandidates.isEmpty() || result.fuelAmount?.value == null

    /** A dashboard pass deserves a second try while no reading survived the line filters. */
    fun odometerNeedsRetry(result: OdometerOcrResult): Boolean = result.best == null

    /**
     * Ranks a receipt pass by what it actually delivered, so a retry that reads more replaces the
     * first pass and a retry that reads less never does.
     */
    fun receiptScore(result: ReceiptOcrResult): Int {
        var score = 0
        if (result.amountCandidates.isNotEmpty()) score += 8
        // An amount the ticket names is worth more than an anonymous one that may be a shop total.
        if (result.amountCandidates.any { it.kind != ReceiptAmountKind.UNKNOWN }) score += 4
        if (result.fuelCost?.value != null) score += 3
        if (result.fuelAmount?.value != null) score += 3
        if (result.grade?.value != null) score += 1
        if (result.receiptDate?.value != null) score += 1
        return score
    }

    /**
     * Ranks a dashboard pass: a total beats a trip reading, confidence breaks the tie, and the number
     * of surviving candidates only nudges the result.
     */
    fun odometerScore(result: OdometerOcrResult): Int {
        val best = result.best ?: return 0
        val confidence = (best.confidence.coerceIn(0f, 1f) * 10).toInt()
        val total = if (best.kind == OdometerKind.TOTAL) 5 else 0
        return total + confidence + result.candidates.count { it.kind != OdometerKind.EXCLUDED }
    }
}
