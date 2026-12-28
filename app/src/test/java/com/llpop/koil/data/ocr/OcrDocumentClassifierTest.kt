package com.llpop.koil.data.ocr

import org.junit.Assert.assertEquals
import org.junit.Test

class OcrDocumentClassifierTest {

    private fun classify(raw: String) = OcrDocumentClassifier.classify(
        Regex("""\\u([0-9a-fA-F]{4})""").replace(raw) { match ->
            match.groupValues[1].toInt(16).toChar().toString()
        }
    )

    private fun assertUnknown(raw: String) {
        assertEquals(raw, OcrDocumentClassifier.DocumentType.UNKNOWN, classify(raw))
    }

    @Test
    fun plainNumbersStayUnknown() {
        assertUnknown("2026-12-28 18:30")
        assertUnknown("1234567890")
        assertUnknown("59%")
    }

    @Test
    fun screenNoiseStaysUnknown() {
        assertUnknown("5G 0.52 KB/s 59")
        assertUnknown("BATTERY SAVER ON")
        assertUnknown("WLAN CONNECTED")
    }

    @Test
    fun singleEvidenceStaysUnknown() {
        assertUnknown("12 km")
        assertUnknown("km")
        assertUnknown("5.6 L/100km")
        assertUnknown("TOTAL")
        assertUnknown("TRIP")
        assertUnknown("\u91cc\u7a0b")
        assertUnknown("PHOTO 2026")
    }

    @Test
    fun receiptTableIsReceipt() {
        val text = "\u5546\u54c1\u540d\u79f0 \u6570\u91cf \u8ba2\u5355\u91d1\u989d\n39.76 311.00"
        assertEquals(OcrDocumentClassifier.DocumentType.RECEIPT, classify(text))
    }

    @Test
    fun fuelReceiptIsReceipt() {
        val text = "92# \u6c7d\u6cb9 39.76 L\n\u52a0\u6cb9\u91d1\u989d 312.51\n\u5b9e\u4ed8 312.51"
        assertEquals(OcrDocumentClassifier.DocumentType.RECEIPT, classify(text))
    }

    @Test
    fun dashboardClusterIsOdometer() {
        val text = "ODO 91847 km\nAVERAGE 5.6 L/100km"
        assertEquals(OcrDocumentClassifier.DocumentType.ODOMETER, classify(text))
    }

    @Test
    fun darkDashboardWithConsumptionIsOdometer() {
        val text = "\u71c3\u6cb9\u7ecf\u6d4e\u6027\n\u5e73\u5747 5.6 L/100km\n100 120 km/h\n91847km"
        assertEquals(OcrDocumentClassifier.DocumentType.ODOMETER, classify(text))
    }

    @Test
    fun evidenceOnBothSidesStaysUnknown() {
        val text = "\u5408\u8ba1 312.51\n\u5e73\u5747 5.6 L/100km"
        assertUnknown(text)
    }
}