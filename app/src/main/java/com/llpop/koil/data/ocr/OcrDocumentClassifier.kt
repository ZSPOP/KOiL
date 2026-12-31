package com.llpop.koil.data.ocr

/**
 * Detects whether an OCR text block is more likely to come from a fuel receipt or an instrument
 * cluster. The result is only used for mode-mismatch guidance.
 *
 * Classification is evidence based: every detected signal counts as one evidence item, labels that
 * share a meaning collapse into the same item, and a type is only reported when one side collects
 * at least [STRONG_EVIDENCE] items while the other side collects none. Anything weaker, or evidence
 * on both sides, stays [DocumentType.UNKNOWN] so the caller can fall back to a neutral prompt
 * instead of guessing what the picture shows.
 */
object OcrDocumentClassifier {

    enum class DocumentType {
        RECEIPT,
        ODOMETER,
        UNKNOWN,
    }

    /** Receipt-only evidence items. */
    private enum class ReceiptEvidence {
        AMOUNT,
        PRODUCT,
        TABLE,
        PAYMENT,
        META,
        FUEL_GRADE,
    }

    /** Cluster-only evidence items. */
    private enum class OdometerEvidence {
        ODO_LABEL,
        MILEAGE_LABEL,
        CONSUMPTION,
        SPEED,
        DISTANCE,
        TACHO,
    }

    private val amountLabels = listOf(
        "\u91d1\u989d",
        "\u5408\u8ba1",
        "\u5b9e\u6536",
        "\u5b9e\u4ed8",
        "\u5e94\u4ed8",
        "\u5e94\u6536",
        "\u4f18\u60e0",
        "\u627e\u96f6",
    )

    private val productLabels = listOf(
        "\u5546\u54c1\u540d\u79f0",
        "\u54c1\u540d",
    )

    private val paymentLabels = listOf(
        "\u5fae\u4fe1\u652f\u4ed8",
        "\u652f\u4ed8\u5b9d",
        "\u4e91\u95ea\u4ed8",
        "\u94f6\u884c\u5361",
        "\u626b\u7801\u652f\u4ed8",
        "POS",
    )

    private val metaLabels = listOf(
        "\u53d1\u7968",
        "\u6d41\u6c34\u53f7",
        "\u6536\u94f6",
        "\u7ad9\u70b9",
        "\u4f1a\u5458",
        "\u79ef\u5206",
    )

    private val quantityLabel = "\u6570\u91cf"
    private val unitPriceLabel = "\u5355\u4ef7"

    private val fuelGrade = Regex("(?:92|95|98|0)\\s*#")
    private val litreUnit = Regex("\\d[\\d.]*\\s*(?:L|l|litre|liter|\\u5347)(?![\\d/])")

    private val odoLabels = listOf(
        "ODO",
        "ODOMETER",
        "TOTAL",
        "TRIP",
    )

    private val mileageLabels = listOf(
        "\u603b\u91cc\u7a0b",
        "\u603b\u516c\u91cc",
        "\u7d2f\u8ba1\u91cc\u7a0b",
        "\u91cc\u7a0b",
        "\u516c\u91cc\u6570",
    )

    private val consumptionLabels = listOf(
        "\u6cb9\u8017",
        "\u71c3\u6cb9\u7ecf\u6d4e\u6027",
        "\u767e\u516c\u91cc\u6cb9\u8017",
    )

    /**
     * The litre mark of a consumption unit is thin print: it comes back as "1", "I" or a bar as often
     * as it comes back as "L", and the zeros come back as "O". Matching only a real "L" and a real
     * "100" let a cluster's "7.2 1/100KM" be read as a fuelling volume.
     */
    private val consumptionUnit = Regex(
        "[Ll1I|]\\s*[/\\uFF0F]\\s*1[0O]{2}\\s*(?:km|KM)?",
        RegexOption.IGNORE_CASE,
    )
    private val speedUnit = Regex("KM\\s*/\\s*H", RegexOption.IGNORE_CASE)
    private val distanceUnit = Regex("\\d[\\d,]*\\s*(?:km|KM)(?![\\w/])")
    private val tachoUnit = Regex("R\\s*/\\s*MIN|RPM|x\\s*1000\\s*r", RegexOption.IGNORE_CASE)

    fun classify(rawText: String): DocumentType {
        val receiptEvidence = mutableSetOf<ReceiptEvidence>()
        val odometerEvidence = mutableSetOf<OdometerEvidence>()
        var sawQuantity = false
        var sawUnitPrice = false
        var sawAmount = false

        OcrTextNormalizer.normalize(rawText).forEach { line ->
            val upperLine = line.uppercase()
            val hasDigit = line.any { it.isDigit() }

            if (amountLabels.any { containsLabel(line, upperLine, it) }) {
                sawAmount = true
                receiptEvidence += ReceiptEvidence.AMOUNT
            }
            if (productLabels.any { containsLabel(line, upperLine, it) }) {
                receiptEvidence += ReceiptEvidence.PRODUCT
            }
            if (containsLabel(line, upperLine, quantityLabel)) sawQuantity = true
            if (containsLabel(line, upperLine, unitPriceLabel)) sawUnitPrice = true
            if (paymentLabels.any { containsLabel(line, upperLine, it) }) {
                receiptEvidence += ReceiptEvidence.PAYMENT
            }
            if (metaLabels.any { containsLabel(line, upperLine, it) }) {
                receiptEvidence += ReceiptEvidence.META
            }
            if (fuelGrade.containsMatchIn(line) && litreUnit.containsMatchIn(line)) {
                receiptEvidence += ReceiptEvidence.FUEL_GRADE
            }

            if (hasDigit && odoLabels.any { containsLabel(line, upperLine, it) }) {
                odometerEvidence += OdometerEvidence.ODO_LABEL
            }
            if (hasDigit && mileageLabels.any { containsLabel(line, upperLine, it) }) {
                odometerEvidence += OdometerEvidence.MILEAGE_LABEL
            }
            if (consumptionUnit.containsMatchIn(line) ||
                consumptionLabels.any { line.contains(it) }
            ) {
                odometerEvidence += OdometerEvidence.CONSUMPTION
            }
            if (speedUnit.containsMatchIn(line)) {
                odometerEvidence += OdometerEvidence.SPEED
            }
            if (distanceUnit.containsMatchIn(line) &&
                !speedUnit.containsMatchIn(line) &&
                !consumptionUnit.containsMatchIn(line)
            ) {
                odometerEvidence += OdometerEvidence.DISTANCE
            }
            if (tachoUnit.containsMatchIn(line)) {
                odometerEvidence += OdometerEvidence.TACHO
            }
        }

        if (sawQuantity && sawUnitPrice && sawAmount) {
            receiptEvidence += ReceiptEvidence.TABLE
        }

        return when {
            receiptEvidence.size >= STRONG_EVIDENCE && odometerEvidence.isEmpty() ->
                DocumentType.RECEIPT
            odometerEvidence.size >= STRONG_EVIDENCE && receiptEvidence.isEmpty() ->
                DocumentType.ODOMETER
            else -> DocumentType.UNKNOWN
        }
    }

    /**
     * True when the line only carries fuel consumption data. Receipt parsing must skip it so the
     * consumption figure is never mistaken for a fuelling volume, but classification still counts
     * it as cluster evidence, so this helper must not be used to drop the line from [classify].
     */
    fun isFuelConsumptionLine(line: String): Boolean {
        return consumptionUnit.containsMatchIn(line) ||
            consumptionLabels.any { line.contains(it) }
    }

    private fun containsLabel(line: String, upperLine: String, label: String): Boolean {
        return if (label.first().isLetter()) {
            upperLine.contains(label.uppercase())
        } else {
            line.contains(label)
        }
    }

    private const val STRONG_EVIDENCE = 2
}