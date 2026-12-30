package com.llpop.koil.data.ocr

import org.junit.Assert.assertEquals
import org.junit.Test

class OcrTextLayoutTest {

    @Test
    fun linesOnTheSamePrintedRowBecomeOneRow() {
        // A label column and a value column: the recognizer returns two lines that a human reads
        // as one row.
        val text = OcrTextLayout.rowsText(
            listOf(
                OcrLineBox("\u8ba2\u5355\u91d1\u989d", left = 40, top = 300, right = 240, bottom = 340),
                OcrLineBox("299.00", left = 900, top = 305, right = 1080, bottom = 345),
            )
        )

        assertEquals("\u8ba2\u5355\u91d1\u989d 299.00", text)
    }

    @Test
    fun rowsKeepTheirVerticalOrderAndStaySeparate() {
        val text = OcrTextLayout.rowsText(
            listOf(
                OcrLineBox("299.00", left = 900, top = 400, right = 1080, bottom = 440),
                OcrLineBox("\u8ba2\u5355\u91d1\u989d", left = 40, top = 300, right = 240, bottom = 340),
                OcrLineBox("\u5b9e\u4ed8", left = 40, top = 400, right = 200, bottom = 440),
            )
        )

        assertEquals("\u8ba2\u5355\u91d1\u989d\n\u5b9e\u4ed8 299.00", text)
    }

    @Test
    fun multiColumnRowIsOrderedLeftToRight() {
        val text = OcrTextLayout.rowsText(
            listOf(
                OcrLineBox("7.31", left = 700, top = 500, right = 800, bottom = 540),
                OcrLineBox("92#", left = 40, top = 500, right = 140, bottom = 540),
                OcrLineBox("39.76L", left = 400, top = 502, right = 560, bottom = 542),
            )
        )

        assertEquals("92# 39.76L 7.31", text)
    }

    @Test
    fun overlappingRowsAreRebuiltThenParsedAsLabelAndAmount() {
        val text = OcrTextLayout.rowsText(
            listOf(
                OcrLineBox("\u6298\u540e\u5e94\u6536", left = 40, top = 300, right = 240, bottom = 340),
                OcrLineBox("279.00", left = 900, top = 302, right = 1080, bottom = 342),
                OcrLineBox("\u8ba2\u5355\u91d1\u989d", left = 40, top = 360, right = 240, bottom = 400),
                OcrLineBox("299.00", left = 900, top = 361, right = 1080, bottom = 401),
            )
        )

        val result = ReceiptParser.parse(text)

        assertEquals(279.00, result.bestAmount?.amount ?: 0.0, 0.001)
        assertEquals(
            ReceiptAmountKind.DISCOUNTED_RECEIVABLE,
            result.bestAmount?.kind,
        )
        assertEquals(
            ReceiptAmountKind.GROSS_ORDER,
            result.amountCandidates.first { it.amount == 299.00 }.kind,
        )
    }
}