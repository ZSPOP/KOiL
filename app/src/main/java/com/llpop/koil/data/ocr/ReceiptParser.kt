package com.llpop.koil.data.ocr

import java.time.LocalDate

/**
 * Parses normalized OCR lines from a fuel receipt.
 *
 * The parser intentionally does not calculate discounts or persist receipt metadata. It only ranks
 * candidate values for the existing entry form. Chinese receipt labels are represented as Unicode
 * escapes so production source files remain ASCII-only.
 */
object ReceiptParser {

    private const val SHENG = "\u5347"
    private const val YOU = "\u6cb9"
    private const val UNIT_PRICE_LABEL = "\u5355\u4ef7"
    private const val MAX_CANDIDATES = 6

    private val volumeWithUnit = Regex("(\\d{1,3}(?:\\.\\d{1,3})?)\\s*(?:L|l|$SHENG)")
    private val quantityLabels = listOf(
        "\u6570\u91cf",
        "\u52a0\u6cb9\u91cf",
        "\u6cb9\u91cf",
        "\u5347\u6570",
    )
    private val finalLabels = listOf(
        "\u5b9e\u4ed8\u91d1\u989d",
        "\u5b9e\u9645\u652f\u4ed8\u91d1\u989d",
        "\u5b9e\u9645\u652f\u4ed8",
        "\u5b9e\u4ed8",
        "\u5b9e\u6536\u91d1\u989d",
        "\u5b9e\u6536",
        "\u652f\u4ed8\u91d1\u989d",
        "\u652f\u4ed8\u6210\u529f",
        "\u6263\u6b3e\u91d1\u989d",
        "\u5fae\u4fe1\u652f\u4ed8",
        "\u652f\u4ed8\u5b9d\u652f\u4ed8",
        "\u652f\u4ed8\u5b9d",
    )
    private val discountedLabels = listOf(
        "\u6cb9\u54c1\u6298\u540e\u91d1\u989d",
        "\u6298\u540e\u91d1\u989d",
        "\u4f18\u60e0\u540e\u91d1\u989d",
        "\u6298\u540e\u5e94\u6536",
        "\u4f18\u60e0\u540e\u5e94\u6536",
        "\u6298\u540e\u4ef7",
    )
    private val strongGrossLabels = listOf(
        "\u8ba2\u5355\u91d1\u989d",
        "\u8ba2\u5355\u5408\u8ba1",
        "\u5408\u8ba1\u91d1\u989d",
        "\u5e94\u6536\u91d1\u989d",
        "\u5e94\u4ed8\u91d1\u989d",
        "\u52a0\u6cb9\u91d1\u989d",
        "\u539f\u4ef7\u91d1\u989d",
        "\u6d88\u8d39\u91d1\u989d",
    )
    private val genericGrossLabels = listOf("\u91d1\u989d", "\u5408\u8ba1")
    private val discountOnlyLabels = listOf(
        "\u4f18\u60e0\u91d1\u989d",
        "\u6cb9\u54c1\u4f18\u60e0",
        "\u652f\u4ed8\u4f18\u60e0",
        "\u6e20\u9053\u4f18\u60e0",
        "\u6298\u6263\u91d1\u989d",
        "\u4f18\u60e0\u62b5\u6263",
        "\u51cf\u514d\u91d1\u989d",
        "\u7acb\u51cf",
        "\u6298\u6263",
        "\u4f18\u60e0",
    )
    private val gradePatterns = listOf(
        Regex("(92|95|98)\\s*#"),
        Regex("#\\s*(92|95|98)"),
        Regex("(92|95|98)\\s*\u53f7"),
    )
    private val dieselPattern = Regex("(?:^|[^0-9])(0)\\s*(?:#|\u53f7)")
    private const val DIESEL_LABEL = "\u67f4\u6cb9"

    fun parse(rawText: String): ReceiptOcrResult {
        val lines = OcrTextNormalizer.normalize(rawText)
        return ReceiptOcrResult(
            fuelAmount = findFuelAmount(lines),
            amountCandidates = findAmounts(lines),
            grade = findGrade(lines),
            receiptDate = findDate(lines),
            rawText = rawText,
        )
    }

    private fun findFuelAmount(lines: List<String>): OcrField<Double>? {
        var best: Triple<Double, String, Float>? = null

        lines.forEach { original ->
            val line = OcrTextNormalizer.compactDecimalSpaces(original)
            if (OcrDocumentClassifier.isFuelConsumptionLine(line)) return@forEach
            volumeWithUnit.findAll(line).forEach { match ->
                val value = match.groupValues[1].toDoubleOrNull() ?: return@forEach
                if (value !in 0.5..500.0) return@forEach
                val labeled = quantityLabels.any { line.contains(it) } || line.contains(SHENG)
                val confidence = when {
                    labeled && line.contains(SHENG) -> 0.96f
                    labeled -> 0.92f
                    else -> 0.72f
                }
                if (best == null || confidence > best!!.third) {
                    best = Triple(value, original, confidence)
                }
            }

            if (!volumeWithUnit.containsMatchIn(line)) {
                val labelRange = quantityLabels.firstNotNullOfOrNull { label ->
                    val index = line.indexOf(label)
                    if (index >= 0) index..(index + label.length) else null
                }
                if (labelRange != null) {
                    val value = nearestNumberAfter(line, labelRange.last)
                    if (value != null && value in 0.5..500.0) {
                        val candidate = Triple(value, original, 0.82f)
                        val currentBest = best
                        if (currentBest == null || candidate.third > currentBest.third) {
                            best = candidate
                        }
                    }
                }
            }
        }

        return best?.let { (value, line, confidence) ->
            OcrField(value, confidence, line)
        }
    }

    private fun findAmounts(lines: List<String>): List<ReceiptAmountCandidate> {
        val result = LinkedHashMap<Pair<ReceiptAmountKind, Double>, ReceiptAmountCandidate>()

        lines.forEach { original ->
            val line = OcrTextNormalizer.compactDecimalSpaces(original)
            val values = OcrTextNormalizer.moneyValues(line)
            if (values.isEmpty()) return@forEach

            val label = findAmountLabel(line) ?: return@forEach
            // A generic "amount/total" label on a quantity or unit-price row is a count or a volume,
            // not money; only an explicit payment label may share a line with those words.
            if (label.kind == ReceiptAmountKind.GROSS_ORDER &&
                label.keyword in genericGrossLabels &&
                (quantityLabels.any { line.contains(it) } ||
                    line.contains(UNIT_PRICE_LABEL) ||
                    line.contains(SHENG))
            ) {
                return@forEach
            }
            val (amount, range) = nearestMoney(values, label.range) ?: return@forEach
            if (amount !in 0.5..100_000.0) return@forEach

            val confidence = amountConfidence(label.kind, label.keyword)
            val candidate = ReceiptAmountCandidate(
                amount = amount,
                kind = label.kind,
                label = label.keyword,
                confidence = confidence,
                sourceLine = original,
            )
            val key = label.kind to amount
            val existing = result[key]
            if (existing == null || existing.confidence < confidence) {
                result[key] = candidate
            }
        }

        return result.values
            .sortedWith(
                compareByDescending<ReceiptAmountCandidate> { it.kind.priority }
                    .thenByDescending { it.confidence }
            )
            .take(MAX_CANDIDATES)
    }

    private data class LabelMatch(
        val kind: ReceiptAmountKind,
        val keyword: String,
        val range: IntRange,
    )

    private fun findAmountLabel(line: String): LabelMatch? {
        firstLabel(line, finalLabels, ReceiptAmountKind.FINAL_PAID)?.let { return it }
        firstLabel(line, discountedLabels, ReceiptAmountKind.DISCOUNTED_RECEIVABLE)?.let { return it }

        val strongGross = firstLabel(line, strongGrossLabels, ReceiptAmountKind.GROSS_ORDER)
        if (strongGross != null) return strongGross

        if (discountOnlyLabels.any { line.contains(it) }) return null

        return firstLabel(line, genericGrossLabels, ReceiptAmountKind.GROSS_ORDER)
    }

    private fun firstLabel(
        line: String,
        keywords: List<String>,
        kind: ReceiptAmountKind,
    ): LabelMatch? {
        return keywords.mapNotNull { keyword ->
            val start = line.indexOf(keyword)
            if (start < 0) {
                null
            } else {
                LabelMatch(kind, keyword, start until start + keyword.length)
            }
        }.minByOrNull { it.range.first }
    }

    private fun nearestMoney(
        values: List<Pair<Double, IntRange>>,
        labelRange: IntRange,
    ): Pair<Double, IntRange>? {
        values.filter { it.second.first >= labelRange.last }
            .minByOrNull { it.second.first - labelRange.last }
            ?.let { return it }

        return values.minByOrNull {
            if (it.second.last <= labelRange.first) labelRange.first - it.second.last else 0
        }
    }

    private fun amountConfidence(kind: ReceiptAmountKind, keyword: String): Float {
        return when (kind) {
            ReceiptAmountKind.FINAL_PAID ->
                if (keyword.contains("\u652f\u4ed8") || keyword.contains("\u5fae\u4fe1")) 0.94f else 0.97f
            ReceiptAmountKind.DISCOUNTED_RECEIVABLE -> 0.91f
            ReceiptAmountKind.GROSS_ORDER -> 0.84f
            ReceiptAmountKind.UNKNOWN -> 0.4f
        }
    }

    private fun findGrade(lines: List<String>): OcrField<String>? {
        lines.forEach { line ->
            gradePatterns.forEach { regex ->
                val match = regex.find(line)
                if (match != null) {
                    return OcrField(match.groupValues[1], 0.9f, line)
                }
            }
            val diesel = dieselPattern.find(line)
            if (diesel != null && (line.contains(DIESEL_LABEL) || line.contains(YOU))) {
                return OcrField("0", 0.86f, line)
            }
        }
        return null
    }

    private fun findDate(lines: List<String>): OcrField<String>? {
        val numericDate = Regex("(20\\d{2})[-/.](\\d{1,2})[-/.](\\d{1,2})")
        val chineseDate = Regex("(20\\d{2})\u5e74(\\d{1,2})\u6708(\\d{1,2})\u65e5?")
        lines.forEach { line ->
            val match = numericDate.find(line) ?: chineseDate.find(line) ?: return@forEach
            val year = match.groupValues[1].toIntOrNull() ?: return@forEach
            val month = match.groupValues[2].toIntOrNull() ?: return@forEach
            val day = match.groupValues[3].toIntOrNull() ?: return@forEach
            val date = runCatching { LocalDate.of(year, month, day) }.getOrNull() ?: return@forEach
            return OcrField(date.toString(), 0.9f, line)
        }
        return null
    }

    private fun nearestNumberAfter(line: String, afterIndex: Int): Double? {
        if (afterIndex >= line.length) return null
        return OcrTextNormalizer.moneyValues(line.substring(afterIndex)).firstOrNull()?.first
    }
}
