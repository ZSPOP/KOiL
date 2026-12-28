package com.llpop.koil.data.ocr

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class OcrReceiptDatePolicyTest {

    private val today = LocalDate.of(2026, 12, 27)

    @Test
    fun classifiesSamePastFutureAndUnreadableDates() {
        assertEquals(
            OcrReceiptDateKind.TODAY,
            classifyReceiptDate("2026-12-27", today),
        )
        assertEquals(
            OcrReceiptDateKind.PAST,
            classifyReceiptDate("2026-12-26", today),
        )
        assertEquals(
            OcrReceiptDateKind.FUTURE,
            classifyReceiptDate("2026-12-28", today),
        )
        assertEquals(
            OcrReceiptDateKind.UNKNOWN,
            classifyReceiptDate(null, today),
        )
        assertEquals(
            OcrReceiptDateKind.UNKNOWN,
            classifyReceiptDate("2026-13-40", today),
        )
    }
}
