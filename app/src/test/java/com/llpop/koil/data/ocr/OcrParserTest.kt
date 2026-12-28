package com.llpop.koil.data.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrParserTest {

    private fun parse(raw: String) = ReceiptParser.parse(
        Regex("""\\u([0-9a-fA-F]{4})""").replace(raw) { match ->
            match.groupValues[1].toInt(16).toChar().toString()
        }
    )

    private fun parseOdometer(raw: String, previousMileage: Double? = null) = OdometerParser.parse(
        Regex("""\\u([0-9a-fA-F]{4})""").replace(raw) { match ->
            match.groupValues[1].toInt(16).toChar().toString()
        },
        previousMileage,
    )

    @Test
    fun receiptParsesVolumeGradeDateAndDiscountedAmount() {
        val text = """
            2026-12-25 13:14:20
            92#(22\u53f7\u67aa)
            \u6570\u91cf 39.76L
            \u8ba2\u5355\u91d1\u989d 311.00
            \u6cb9\u54c1\u4f18\u60e0\u91d1\u989d 25.88
            \u6cb9\u54c1\u6298\u540e\u91d1\u989d 285.12
        """.trimIndent()

        val result = parse(text)

        assertEquals(39.76, result.fuelAmount?.value ?: 0.0, 0.001)
        assertEquals("92", result.grade?.value)
        assertEquals("2026-12-25", result.receiptDate?.value)
        assertEquals(ReceiptAmountKind.DISCOUNTED_RECEIVABLE, result.bestAmount?.kind)
        assertEquals(285.12, result.bestAmount?.amount ?: 0.0, 0.001)
        assertTrue(result.amountCandidates.any {
            it.kind == ReceiptAmountKind.GROSS_ORDER && it.amount == 311.00
        })
        assertTrue(result.amountCandidates.none { it.amount == 25.88 })
    }

    @Test
    fun finalPaymentWinsOverDiscountedReceivable() {
        val text = """
            \u6570\u91cf 39.76L
            \u6cb9\u54c1\u6298\u540e\u91d1\u989d 285.12
            \u5fae\u4fe1\u652f\u4ed8 280.00
        """.trimIndent()

        val result = parse(text)

        assertEquals(ReceiptAmountKind.FINAL_PAID, result.bestAmount?.kind)
        assertEquals(280.00, result.bestAmount?.amount ?: 0.0, 0.001)
    }

    @Test
    fun fullWidthDigitsAndBrokenDecimalAreNormalized() {
        val result = parse("\u6570\u91cf \uff13\uff19\uff0e\uff17\uff16\uff2c \u5b9e\u4ed8 \uff12\uff18\uff15\uff0e\uff11\uff12")

        assertEquals(39.76, result.fuelAmount?.value ?: 0.0, 0.001)
        assertEquals(285.12, result.bestAmount?.amount ?: 0.0, 0.001)
    }

    @Test
    fun missingAmountDoesNotFabricateCandidate() {
        val result = parse("92# \u6570\u91cf 39.76L")

        assertNotNull(result.fuelAmount)
        assertNull(result.bestAmount)
    }

    @Test
    fun quantityAndUnitPriceRowsDoNotBecomeAmounts() {
        assertNull(parse("\u6570\u91cf\u5408\u8ba1 3").bestAmount)
        assertNull(parse("\u5355\u4ef7 7.86").bestAmount)
    }

    @Test
    fun dashboardFuelConsumptionIsNotFuelVolume() {
        val result = parse("AVERAGE 5.6 L/100km")

        assertNull(result.fuelAmount)
    }

    @Test
    fun documentClassifierDetectsReceiptTable() {
        val text =
            "\u5546\u54c1\u540d\u79f0 \u6570\u91cf \u8ba2\u5355\u91d1\u989d\n" +
                "39.76 311.00"

        assertEquals(
            OcrDocumentClassifier.DocumentType.RECEIPT,
            OcrDocumentClassifier.classify(text),
        )
    }

    @Test
    fun documentClassifierDetectsOdometerWhileIgnoringConsumptionUnit() {
        val text = """
            ODO 91847 km
            AVERAGE 5.6 L/100km
        """.trimIndent()

        assertEquals(
            OcrDocumentClassifier.DocumentType.ODOMETER,
            OcrDocumentClassifier.classify(text),
        )
    }

    @Test
    fun odometerDoesNotRankAmountLabelLineAsMileage() {
        val result = parseOdometer("\u8ba2\u5355\u91d1\u989d 311.00")

        assertNull(result.best)
    }

    @Test
    fun odometerPrefersOdoOverTripTimeAndTemperature() {
        val text = """
            14:15
            \u6e29\u5ea6 23.5
            TRIP A 123.4
            ODO 123456 km
        """.trimIndent()

        val result = parseOdometer(text, previousMileage = 120000.0)

        assertEquals(123456.0, result.best?.mileage ?: 0.0, 0.01)
        assertEquals(OdometerKind.TOTAL, result.best?.kind)
    }

    @Test
    fun odometerKeepsRegressionCandidateInsteadOfFilteringIt() {
        val result = parseOdometer("ODO 88888 km", previousMileage = 120000.0)

        assertEquals(88888.0, result.best?.mileage ?: 0.0, 0.01)
        assertTrue(result.best!!.confidence > 0.0f)
    }

    @Test
    fun odometerIgnoresBareNumbersWithoutUnitOrLabel() {
        assertNull(parseOdometer("1234567890").best)
        assertNull(parseOdometer("91847").best)
        assertNull(parseOdometer("2026").best)
        assertNull(parseOdometer("3.50 59% 100").best)
    }

    @Test
    fun odometerAcceptsValuePrintedUnderItsLabel() {
        val result = parseOdometer("\u603b\u91cc\u7a0b\n91847")

        assertEquals(91847.0, result.best?.mileage ?: 0.0, 0.01)
        assertEquals(OdometerKind.TOTAL, result.best?.kind)
    }

    @Test
    fun odometerIgnoresConsumptionAndSpeedRows() {
        assertNull(parseOdometer("AVERAGE 5.6 L/100km").best)
        assertNull(parseOdometer("100 120 km/h").best)
    }
}
