package com.llpop.koil.data.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrRetryPolicyTest {

    private fun receipt(
        amountCandidates: List<ReceiptAmountCandidate> = emptyList(),
        fuelAmount: OcrField<Double>? = null,
        fuelCost: OcrField<Double>? = null,
        grade: OcrField<String>? = null,
        receiptDate: OcrField<String>? = null,
    ) = ReceiptOcrResult(
        fuelAmount = fuelAmount,
        amountCandidates = amountCandidates,
        grade = grade,
        receiptDate = receiptDate,
        rawText = "",
        fuelCost = fuelCost,
    )

    private fun amount(kind: ReceiptAmountKind = ReceiptAmountKind.FINAL_PAID) = ReceiptAmountCandidate(
        amount = 285.12,
        kind = kind,
        label = null,
        confidence = 0.9f,
        sourceLine = "",
    )

    private fun field(value: Double) = OcrField(value = value, confidence = 0.9f, sourceLine = "")

    @Test
    fun `receipt without any amount asks for a retry`() {
        val result = receipt(fuelAmount = field(38.5))
        assertTrue(OcrRetryPolicy.receiptNeedsRetry(result))
    }

    @Test
    fun `receipt without a volume asks for a retry`() {
        val result = receipt(amountCandidates = listOf(amount()))
        assertTrue(OcrRetryPolicy.receiptNeedsRetry(result))
    }

    @Test
    fun `receipt with both prefilled values does not spend a second pass`() {
        val result = receipt(amountCandidates = listOf(amount()), fuelAmount = field(38.5))
        assertFalse(OcrRetryPolicy.receiptNeedsRetry(result))
    }

    @Test
    fun `a named amount outranks an anonymous one`() {
        val named = receipt(amountCandidates = listOf(amount(ReceiptAmountKind.FINAL_PAID)))
        val anonymous = receipt(amountCandidates = listOf(amount(ReceiptAmountKind.UNKNOWN)))
        assertTrue(OcrRetryPolicy.receiptScore(named) > OcrRetryPolicy.receiptScore(anonymous))
    }

    @Test
    fun `a retry that reads less never replaces the first pass`() {
        val complete = receipt(amountCandidates = listOf(amount()), fuelAmount = field(38.5))
        val sparse = receipt(amountCandidates = listOf(amount(ReceiptAmountKind.UNKNOWN)))
        assertTrue(OcrRetryPolicy.receiptScore(complete) > OcrRetryPolicy.receiptScore(sparse))
    }

    @Test
    fun `odometer without a reading asks for a retry`() {
        assertTrue(OcrRetryPolicy.odometerNeedsRetry(OdometerOcrResult(emptyList(), "")))
    }

    @Test
    fun `a total reading beats a trip reading at the same confidence`() {
        val total = OdometerOcrResult(
            listOf(OdometerCandidate(68_214.0, OdometerKind.TOTAL, 0.7f, "")),
            "",
        )
        val trip = OdometerOcrResult(
            listOf(OdometerCandidate(682.0, OdometerKind.TRIP, 0.7f, "")),
            "",
        )
        assertTrue(OcrRetryPolicy.odometerScore(total) > OcrRetryPolicy.odometerScore(trip))
    }

    @Test
    fun `an excluded line scores nothing`() {
        val excluded = OdometerOcrResult(
            listOf(OdometerCandidate(1_500.0, OdometerKind.EXCLUDED, 0.9f, "")),
            "",
        )
        assertEquals(0, OcrRetryPolicy.odometerScore(excluded))
        assertTrue(OcrRetryPolicy.odometerNeedsRetry(excluded))
    }
}
