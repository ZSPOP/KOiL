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
    fun amountThatDidNotMultiplyOutIsMarkedUnverified() {
        // A discounted ticket pays less than its own product, so the printed payment cannot be
        // derived. The figure still belongs in the field, but it must be labelled as unproven.
        val text = """
            \u6570\u91cf 39.76L
            \u8ba2\u5355\u91d1\u989d 311.00
            \u6cb9\u54c1\u6298\u540e\u91d1\u989d 285.12
        """.trimIndent()

        val result = parse(text)

        assertNull(result.verified)
        assertTrue(result.amountUnverified)
    }

    @Test
    fun amountThatMultipliedOutIsNotMarkedUnverified() {
        val text = """
            \u5355\u4ef7 8.96
            \u6570\u91cf 40.00L
            \u5b9e\u4ed8 358.40
        """.trimIndent()

        val result = parse(text)

        assertNotNull(result.verified)
        assertTrue(!result.amountUnverified)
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

    @Test
    fun receiptAcceptsAmountPrintedUnderItsLabel() {
        val text = """
            \u6570\u91cf 39.76L
            \u8ba2\u5355\u91d1\u989d
            311.00
            \u6298\u540e\u5e94\u6536
            285.12
            \u5b9e\u4ed8\u91d1\u989d
            285.12
            2026-12-28 17:36
        """.trimIndent()

        val result = parse(text)

        assertEquals(39.76, result.fuelAmount?.value ?: 0.0, 0.001)
        assertEquals(ReceiptAmountKind.FINAL_PAID, result.bestAmount?.kind)
        assertEquals(285.12, result.bestAmount?.amount ?: 0.0, 0.001)
        assertEquals(2, result.amountCandidates.size)
    }

    @Test
    fun receiptIgnoresSlicedDateAndTimeAsAmount() {
        val text = """
            \u8ba2\u5355\u91d1\u989d 382.50
            2 026-12-27 09:12
        """.trimIndent()

        val result = parse(text)

        assertEquals(382.50, result.bestAmount?.amount ?: 0.0, 0.001)
        assertTrue(result.amountCandidates.none { it.amount == 2.0 })
        assertTrue(result.amountCandidates.none { it.amount == 2026.0 })
        assertTrue(result.amountCandidates.none { it.amount == 26.0 })
    }

    @Test
    fun receiptOnlyHandsLabelToAMoneyCell() {
        val withoutCents = """
            \u5b9e\u4ed8\u91d1\u989d
            12
        """.trimIndent()
        assertTrue(parse(withoutCents).amountCandidates.none { it.amount == 12.0 })

        val withCents = """
            \u5b9e\u4ed8\u91d1\u989d
            285.12
        """.trimIndent()
        assertEquals(285.12, parse(withCents).bestAmount?.amount ?: 0.0, 0.001)
    }

    @Test
    fun receiptKeepsReceiptWordingInsteadOfCategoryName() {
        val text = """
            \u6298\u540e\u5e94\u6536 285.12
        """.trimIndent()

        val result = parse(text)

        assertEquals("\u6298\u540e\u5e94\u6536", result.bestAmount?.label)
        assertEquals(ReceiptAmountKind.DISCOUNTED_RECEIVABLE, result.bestAmount?.kind)
    }

    @Test
    fun receiptPairsLabelColumnWithAmountColumnInPrintOrder() {
        val text = """
            \u8ba2\u5355\u91d1\u989d
            \u6298\u540e\u5e94\u6536
            \u5b9e\u4ed8\u91d1\u989d
            299.00
            279.00
            279.00
        """.trimIndent()

        val result = parse(text)

        assertEquals(ReceiptAmountKind.FINAL_PAID, result.bestAmount?.kind)
        assertEquals(279.00, result.bestAmount?.amount ?: 0.0, 0.001)
        assertTrue(result.amountCandidates.any {
            it.amount == 299.00 && it.kind == ReceiptAmountKind.GROSS_ORDER
        })
        assertEquals(2, result.amountCandidates.size)
    }

    @Test
    fun receiptMergesSameAmountPrintedUnderTwoLabels() {
        val text = """
            \u6298\u540e\u5e94\u6536 279.00
            \u5b9e\u4ed8\u91d1\u989d 279.00
            \u8ba2\u5355\u91d1\u989d 299.00
        """.trimIndent()

        val result = parse(text)

        assertEquals(2, result.amountCandidates.size)
        assertEquals(1, result.amountCandidates.count { it.amount == 279.00 })
        assertEquals(
            ReceiptAmountKind.FINAL_PAID,
            result.amountCandidates.first { it.amount == 279.00 }.kind,
        )
    }

    @Test
    fun receiptTableHeaderDoesNotDonateItsLabel() {
        val result = parse("\u5546\u54c1\u540d\u79f0 \u6570\u91cf \u8ba2\u5355\u91d1\u989d\n39.76 311.00")

        assertTrue(result.amountCandidates.none { it.amount == 39.76 })
    }

    @Test
    fun odometerIgnoresServiceIntervalRows() {
        assertNull(parseOdometer("\u4fdd\u517b\u95f4\u9694 12500 km").best)
        assertNull(parseOdometer("\u4e0b\u6b21\u4fdd\u517b 12500 km").best)
    }

    @Test
    fun odometerReadsTotalPrintedWithDigitLookAlikes() {
        val text = """
            0D0 68214 km
            TRIP A 328.4 km
            \u4fdd\u517b\u95f4\u9694 12500 km
        """.trimIndent()

        val result = parseOdometer(text, previousMileage = 12499.0)

        assertEquals(68214.0, result.best?.mileage ?: 0.0, 0.01)
        assertEquals(OdometerKind.TOTAL, result.best?.kind)
        assertTrue(result.candidates.none { it.mileage == 12500.0 })
    }

    @Test
    fun receiptVolumeIgnoresGradeReadAsLitres() {
        // The separator in "92# gasoline" is often read as an "L", which used to win the volume.
        val result = parse("1 92L\u6c7d\u6cb9 12.50L 7.82 97.75")

        assertEquals(12.5, result.fuelAmount?.value ?: 0.0, 0.001)
        assertEquals("92", result.grade?.value)
    }

    @Test
    fun receiptFuelCostComesFromTheFuelRowOnly() {
        val text = """
            \u5e8f\u53f7 \u5546\u54c1\u540d\u79f0 \u6570\u91cf \u5355\u4ef7 \u91d1\u989d
            1 92#\u6c7d\u6cb9 12.50L 7.82 97.75
            2 \u73bb\u7483\u6c34 2.00 12.00 24.00
            \u5408\u8ba1\u91d1\u989d 126.75
            \u5b9e\u4ed8\u91d1\u989d 126.75
        """.trimIndent()

        val result = parse(text)

        assertEquals(97.75, result.fuelCost?.value ?: 0.0, 0.001)
        assertEquals(97.75, result.bestAmount?.amount ?: 0.0, 0.001)
        assertTrue(result.amountCandidates.any { it.amount == 126.75 })
    }

    @Test
    fun receiptFuelCostProratesAWholeOrderDiscount() {
        val text = """
            1 92#\u6c7d\u6cb9 12.50L 7.82 97.75
            2 \u73bb\u7483\u6c34 2.00 12.00 24.00
            \u5408\u8ba1\u91d1\u989d 126.75
            \u5b9e\u4ed8\u91d1\u989d 112.72
        """.trimIndent()

        val result = parse(text)

        assertEquals(86.93, result.fuelCost?.value ?: 0.0, 0.01)
        assertEquals(86.93, result.bestAmount?.amount ?: 0.0, 0.01)
    }

    @Test
    fun receiptIgnoresBareYearFromANeighbouringTicket() {
        assertEquals(285.12, parse("\u6298\u540e\u5e94\u6536 285.12\n2026").bestAmount?.amount ?: 0.0, 0.001)
        assertTrue(parse("\u6298\u540e\u5e94\u6536 2026").amountCandidates.none { it.amount == 2026.0 })
    }

    @Test
    fun receiptVoucherDeductionDoesNotBecomeReceivable() {
        val text = """
            95#\u6c7d\u6cb9 45.00L 8.50 382.50
            \u5e94\u6536\u91d1\u989d 382.50
            \u5238\u62b5\u6263 20.00
            \u5b9e\u4ed8\u91d1\u989d 340.00
        """.trimIndent()

        val result = parse(text)

        assertTrue(result.amountCandidates.none { it.amount == 20.0 })
        assertEquals(340.0, result.bestAmount?.amount ?: 0.0, 0.001)
    }

    @Test
    fun receiptDiscountBiggerThanPaidIsRerankedAsGross() {
        val text = """
            \u6298\u540e\u5e94\u6536
            \u5b9e\u4ed8\u91d1\u989d
            311.00
            285.12
        """.trimIndent()

        val result = parse(text)

        val gross = result.amountCandidates.first { it.amount == 311.00 }
        assertEquals(ReceiptAmountKind.GROSS_ORDER, gross.kind)
        assertNull(gross.label)
    }

    @Test
    fun odometerJoinsDigitsSplitByADotMatrixGap() {
        val result = parseOdometer("ODO 0682 14")

        assertEquals(68214.0, result.best?.mileage ?: 0.0, 0.01)
    }

    @Test
    fun odometerDropsDialTicksSharingTheOdoRow() {
        val result = parseOdometer("ODO 0682 14 120")

        assertEquals(68214.0, result.best?.mileage ?: 0.0, 0.01)
        assertTrue(result.candidates.none { it.mileage == 120.0 })
        assertTrue(result.candidates.none { it.mileage == 682.0 })
    }

    @Test
    fun odometerIgnoresFuelConsumptionWhenItsLabelSplitsAway() {
        assertNull(parseOdometer("7.3 L/100km").best)
    }

    @Test
    fun odometerKeepsTheReadingWhenTheSpeedUnitSharesItsRow() {
        // A dense cluster puts the speedometer's unit on the odometer's visual row once the
        // recognizer merges cells. The unit is cut out of the row; the reading must survive, because
        // dropping the whole row is what made a correctly read odometer disappear.
        val result = parseOdometer("ODO 123456 km km/h")

        assertEquals(123456.0, result.best?.mileage ?: 0.0, 0.01)
    }

    @Test
    fun odometerKeepsTheReadingWhenTheTachoScaleSharesItsRow() {
        val result = parseOdometer("123456 km x1000 r/min")

        assertEquals(123456.0, result.best?.mileage ?: 0.0, 0.01)
        assertTrue(result.candidates.none { it.mileage == 1000.0 })
    }

    @Test
    fun odometerDropsTripWhenTheTotalIsOnScreen() {
        val result = parseOdometer("ODO 128934 km\nTRIP B 042.7 km")

        assertEquals(128934.0, result.best?.mileage ?: 0.0, 0.01)
        assertTrue(result.candidates.none { it.mileage == 42.7 })
    }

    @Test
    fun odometerKeepsTripWhenNoTotalIsPrinted() {
        assertEquals(42.7, parseOdometer("TRIP B 042.7 km").best?.mileage ?: 0.0, 0.01)
    }

    @Test
    fun receiptProductRowCellsNeverBecomeAmounts() {
        // The litre count and the unit price multiply into the row total, so neither is money.
        val text = """
            92#\u6c7d\u6cb9 38.50 7.79 299.88
            \u5b9e\u4ed8 285.12
        """.trimIndent()

        val result = parse(text)

        assertEquals(285.12, result.bestAmount?.amount ?: 0.0, 0.001)
        assertTrue(result.amountCandidates.none { it.amount == 38.5 })
        assertTrue(result.amountCandidates.none { it.amount == 7.79 })
    }

    @Test
    fun receiptVolumeCellWithABorrowedLabelIsNotMoney() {
        // A tilted ticket can glue a summary label onto the volume cell during row grouping.
        val text = """
            92#\u6c7d\u6cb9 38.50L \u6298\u540e\u5e94\u6536
            \u5b9e\u4ed8\u91d1\u989d 285.12
        """.trimIndent()

        val result = parse(text)

        assertEquals(285.12, result.bestAmount?.amount ?: 0.0, 0.001)
        assertTrue(result.amountCandidates.none { it.amount == 38.5 })
    }

    @Test
    fun receiptAmountBrokenAtTheDecimalPointStillPairs() {
        val text = """
            92#\u6c7d\u6cb9 12.50L 7.82 97.75
            \u5408\u8ba1\u91d1\u989d
            \u5b9e\u4ed8\u91d1\u989d
            126. 75
            112. 72
        """.trimIndent()

        val result = parse(text)

        assertTrue(result.amountCandidates.any { it.amount == 126.75 })
        assertEquals(86.93, result.fuelCost?.value ?: 0.0, 0.01)
    }

    @Test
    fun itemRowKeepsItsOwnAmountInsteadOfABorrowedSummaryLabel() {
        // The tilted shot groups the fuel row and the label below it into one line, so the row's
        // amount used to be offered as the discounted receivable and preselected as such.
        val text = """
            92#\u6c7d\u6cb9 38.50L 7.79 299.88 \u6298\u540e\u5e94\u6536
            2026-12-28 07:51
        """.trimIndent()

        val result = parse(text)

        assertTrue(
            result.amountCandidates.none { it.kind == ReceiptAmountKind.DISCOUNTED_RECEIVABLE }
        )
        assertEquals(299.88, result.fuelCost?.value ?: 0.0, 0.001)
        val best = result.bestAmount
        assertNotNull(best)
        assertEquals(ReceiptAmountKind.FINAL_PAID, best?.kind)
        assertEquals(299.88, best?.amount ?: 0.0, 0.001)
        assertTrue(best?.label?.contains("\u6c7d\u6cb9") == true)
    }

    @Test
    fun shopItemRowIsNeverAPaidAmount() {
        val text = """
            \u73bb\u7483\u6c34 2.00 12.00 24.00 \u5b9e\u4ed8\u91d1\u989d
            \u5408\u8ba1\u91d1\u989d 126.75
        """.trimIndent()

        val result = parse(text)

        assertTrue(result.amountCandidates.none { it.amount == 24.00 })
        assertTrue(result.amountCandidates.none { it.amount == 2.00 })
        assertTrue(result.amountCandidates.any { it.amount == 126.75 })
    }

    @Test
    fun productNameOnItsOwnRowLabelsTheNumbersBelow() {
        // Printed as two rows: the name above, quantity/unit price/amount below. The summary block
        // was lost on this shot, so the fuel row amount is the only money the parser can offer.
        val text = """
            \u5546\u54c1 \u6570\u91cf \u5355\u4ef7 \u91d1\u989d
            92#\u6c7d\u6cb9
            38.50L 7.79 299.88
            \u8ba2\u5355\u91d1\u989d
            \u6298\u540e\u5e94\u6536
            \u5b9e\u4ed8\u91d1\u989d
        """.trimIndent()

        val result = parse(text)

        assertEquals(38.5, result.fuelAmount?.value ?: 0.0, 0.001)
        assertEquals(299.88, result.fuelCost?.value ?: 0.0, 0.001)
        assertEquals(299.88, result.bestAmount?.amount ?: 0.0, 0.001)
        assertEquals("92#\u6c7d\u6cb9", result.bestAmount?.label)
    }

    @Test
    fun fuelOnlyReceiptWithWholeOrderDiscountUsesThePaidAmount() {
        val text = """
            92#\u6c7d\u6cb9 38.50L 7.79 299.88
            \u8ba2\u5355\u91d1\u989d 299.88
            \u6298\u540e\u5e94\u6536 285.12
            \u5b9e\u4ed8\u91d1\u989d 285.12
        """.trimIndent()

        val result = parse(text)

        assertEquals(ReceiptAmountKind.FINAL_PAID, result.bestAmount?.kind)
        assertEquals(285.12, result.bestAmount?.amount ?: 0.0, 0.001)
        assertEquals(285.12, result.fuelCost?.value ?: 0.0, 0.001)
        assertTrue(
            result.amountCandidates.none {
                it.kind == ReceiptAmountKind.DISCOUNTED_RECEIVABLE && it.amount == 299.88
            }
        )
    }

    @Test
    fun fuelRowWithoutItsAmountColumnDoesNotBecomeAGradeAmount() {
        // The shot lost the amount column: only the grade and the volume survived on the fuel row.
        val text = """
            92#\u6c7d\u6cb9 38.50L
            \u5b9e\u4ed8\u91d1\u989d 285.12
        """.trimIndent()

        val result = parse(text)

        assertEquals(285.12, result.bestAmount?.amount ?: 0.0, 0.001)
        assertTrue(result.amountCandidates.none { it.amount == 92.0 })
    }

    @Test
    fun fuelRowAmountThatDoesNotMultiplyOutLosesToThePrintedPayment() {
        // Camera shot of a ticket whose amount cell sat under a fold highlight: the row total came
        // back as 284.27 while the quantity and unit price were read cleanly. The summary block below
        // printed the real amounts, and the paid amount has to win over a row that cannot be right.
        val text = """
            \u5546\u54c1 \u6570\u91cf \u5355\u4ef7 \u91d1\u989d
            92#\u6c7d\u6cb9
            38.50L 7.79 284.27
            \u8ba2\u5355\u91d1\u989d 299.88
            \u6298\u540e\u5e94\u6536 285.12
            \u5b9e\u4ed8\u91d1\u989d 285.12
        """.trimIndent()

        val result = parse(text)

        assertEquals(285.12, result.bestAmount?.amount ?: 0.0, 0.001)
        assertTrue(result.amountCandidates.none { it.amount == 284.27 })
    }

    @Test
    fun fuelRowAmountThatMultipliesOutStillLeadsWithoutAPaymentLabel() {
        // Same layout, amount read correctly: nothing else on the ticket states what was paid, so the
        // fuel row still carries the amount it always did.
        val text = """
            \u5546\u54c1 \u6570\u91cf \u5355\u4ef7 \u91d1\u989d
            92#\u6c7d\u6cb9
            38.50L 7.79 299.88
        """.trimIndent()

        val result = parse(text)

        assertEquals(299.88, result.bestAmount?.amount ?: 0.0, 0.001)
        assertEquals(299.88, result.fuelCost?.value ?: 0.0, 0.001)
    }

    @Test
    fun receiptKeepsTheOdometerOutOfTheAmountColumn() {
        // The mileage row is printed with cents, so it looks exactly like the money column. The
        // payment label above it used to pair with the odometer and the sheet opened with 42158.00.
        val text = """
            \u5fae\u4fe1\u652f\u4ed8
            \u91cc\u7a0b 42158.00 km
            \u5b9e\u4ed8\u91d1\u989d
            254.73
        """.trimIndent()

        val result = parse(text)

        assertTrue(result.amountCandidates.none { it.amount == 42158.0 })
        assertEquals(254.73, result.bestAmount?.amount ?: 0.0, 0.001)
    }

    @Test
    fun receiptKeepsTheLitrePriceOutOfTheVolume() {
        // The litre mark in front of a unit price is often lost, which turned 7.85/L into a 7.85
        // litre fill.
        val text = """
            95#\u6c7d\u6cb9
            7.85/L 32.45L 254.73
        """.trimIndent()

        val result = parse(text)

        assertEquals(32.45, result.fuelAmount?.value ?: 0.0, 0.001)
    }

    @Test
    fun consumptionMarkReadAsADigitIsStillConsumption() {
        // "L/100KM" comes back as "1/100KM" often enough that the litre mark alone cannot guard it.
        assertNull(parse("7.2 1/100KM").fuelAmount)
        assertNull(parse("7.2 l/1O0KM").fuelAmount)
    }

    @Test
    fun odometerReadsTheTotalWhenTheUnitIsPrintedOnItsOwnLine() {
        // A full-screen cluster printed as separate lines used to yield nothing at all, because the
        // number had neither a label nor a unit beside it.
        val result = parseOdometer(
            """
            TOTAL
            45820
            km
            7.2 L/100KM
            """.trimIndent()
        )

        assertEquals(45820.0, result.best?.mileage ?: 0.0, 0.01)
        assertEquals(OdometerKind.TOTAL, result.best?.kind)
    }

    @Test
    fun odometerReadsTheNumberPrintedAboveABareUnitLine() {
        val result = parseOdometer(
            """
            45820
            km
            """.trimIndent()
        )

        assertEquals(45820.0, result.best?.mileage ?: 0.0, 0.01)
        assertTrue(result.best!!.confidence >= 0.75f)
    }

    @Test
    fun odometerIgnoresADialTickOnTheUnitLine() {
        val result = parseOdometer(
            """
            123456 km
            20 km
            """.trimIndent()
        )

        assertTrue(result.candidates.none { it.mileage == 20.0 })
        assertEquals(123456.0, result.best?.mileage ?: 0.0, 0.01)
    }

    @Test
    fun odometerRepairsTheInventedDigitAgainstThePreviousRecord() {
        // The recognizer ran the odometer into the tick beside it and read one digit too many. Which
        // digit is the spare one is only decidable against the previous record, so the repaired
        // reading is what gets prefilled and the raw one stays selectable.
        val result = parseOdometer("1231456 km", previousMileage = 123450.0)

        assertEquals(123456.0, result.best?.mileage ?: 0.0, 0.01)
        assertTrue(result.candidates.any { it.mileage == 1231456.0 })
    }

    @Test
    fun odometerDoesNotInventAReadingWithoutAPreviousRecord() {
        // Nothing says which digit was invented, so guessing one would prefill a number no meter
        // ever showed.
        val result = parseOdometer("1231456 km")

        assertEquals(1231456.0, result.best?.mileage ?: 0.0, 0.01)
    }
}
