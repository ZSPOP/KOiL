package com.llpop.koil.data.ocr

/**
 * Ranks odometer-like numbers from dashboard OCR. A number only becomes a candidate when the same
 * line carries a mileage label (ODO/TOTAL/TRIP or the localized equivalents) or a mileage unit
 * (km or the localized kilometre word); a bare number is never treated as mileage no matter how
 * large it is. The previous
 * record is only a ranking signal; it must never hard-filter candidates because long gaps, meter
 * replacement and adjustment exist.
 */
object OdometerParser {

    private val totalLabels = listOf(
        "ODO",
        "ODOMETER",
        "TOTAL",
        "\u603b\u91cc\u7a0b",
        "\u603b\u516c\u91cc",
        "\u7d2f\u8ba1\u91cc\u7a0b",
        "\u91cc\u7a0b",
    )
    private val tripLabels = listOf(
        "TRIP",
        "\u5c0f\u8ba1\u91cc\u7a0b",
        "\u77ed\u91cc\u7a0b",
        "\u5c0f\u8ba1",
    )
    private val excludedLabels = listOf(
        "\u65f6\u95f4",
        "\u65e5\u671f",
        "\u6e29\u5ea6",
        "\u7eed\u822a",
        "\u6cb9\u8017",
        "\u5e73\u5747\u6cb9\u8017",
        "\u77ac\u65f6\u6cb9\u8017",
        "\u5e73\u5747\u901f\u5ea6",
        "\u65f6\u901f",
        "\u8f66\u901f",
        "\u7535\u91cf",
        "\u7535\u538b",
        "\u80ce\u538b",
        "\u91d1\u989d",
        "\u8ba2\u5355",
        "\u6570\u91cf",
        "\u5355\u4ef7",
        "\u52a0\u6cb9\u91cf",
        "\u5b9e\u4ed8",
        "\u5e94\u6536",
        "\u5546\u54c1",
    )
    private val dateTime = Regex(
        "(20\\d{2}[-/.]\\d{1,2}[-/.]\\d{1,2})|(\\d{1,2}:\\d{2}(?::\\d{2})?)"
    )
    private val number = Regex("\\d{1,7}(?:\\.\\d)?")
    private val mileageUnit = Regex("(?:km|\\u516c\\u91cc)", RegexOption.IGNORE_CASE)
    private val consumptionUnit = Regex("L\\s*/\\s*100", RegexOption.IGNORE_CASE)
    private val speedUnit = Regex("KM\\s*/\\s*H", RegexOption.IGNORE_CASE)

    fun parse(rawText: String, previousMileage: Double? = null): OdometerOcrResult {
        val candidates = LinkedHashMap<Double, OdometerCandidate>()
        var carriedKind: OdometerKind? = null

        OcrTextNormalizer.normalize(rawText).forEach { original ->
            val line = OcrTextNormalizer.compactDecimalSpaces(original)
            val numbers = extractNumbers(dateTime.replace(line, " "))
            val lineKind = classify(line)

            if (numbers.isEmpty()) {
                // A label alone on its line applies to the value printed underneath it.
                if (lineKind == OdometerKind.TOTAL || lineKind == OdometerKind.TRIP) {
                    carriedKind = lineKind
                }
                return@forEach
            }

            val inherited = lineKind == OdometerKind.UNKNOWN
            val kind = if (inherited && carriedKind != null) carriedKind!! else lineKind
            if (inherited) carriedKind = null

            if (!isMileageLine(line, kind)) return@forEach

            numbers.forEach { value ->
                if (value !in 1.0..9_999_999.9) return@forEach
                val confidence = score(line, value, kind, previousMileage)
                val candidate = OdometerCandidate(
                    mileage = value,
                    kind = kind,
                    confidence = confidence,
                    sourceLine = original,
                )
                val existing = candidates[value]
                if (existing == null || existing.confidence < confidence) {
                    candidates[value] = candidate
                }
            }
        }

        val sorted = candidates.values.sortedWith(
            compareByDescending<OdometerCandidate> { it.kind == OdometerKind.TOTAL }
                .thenByDescending { it.confidence }
                .thenByDescending { it.mileage }
        ).take(MAX_CANDIDATES)
        return OdometerOcrResult(sorted, rawText)
    }

    private fun classify(line: String): OdometerKind {
        if (consumptionUnit.containsMatchIn(line) || speedUnit.containsMatchIn(line)) {
            return OdometerKind.EXCLUDED
        }

        val upper = line.uppercase()
        val hasTotal = totalLabels.any { label ->
            if (label.first().isLetter()) upper.contains(label) else line.contains(label)
        }
        if (hasTotal) return OdometerKind.TOTAL

        val hasExcluded = excludedLabels.any { line.contains(it) }
        if (hasExcluded) return OdometerKind.EXCLUDED

        val hasTrip = tripLabels.any { label ->
            if (label.first().isLetter()) upper.contains(label) else line.contains(label)
        }
        return if (hasTrip) OdometerKind.TRIP else OdometerKind.UNKNOWN
    }

    /**
     * A line only yields mileage candidates when it actually says it is talking about distance.
     * The magnitude of the number is deliberately irrelevant: a bare four or five digit number is
     * just as likely to be a phone number, a price or a screenshot counter.
     */
    private fun isMileageLine(line: String, kind: OdometerKind): Boolean = when (kind) {
        OdometerKind.TOTAL, OdometerKind.TRIP -> true
        OdometerKind.EXCLUDED -> false
        OdometerKind.UNKNOWN -> mileageUnit.containsMatchIn(line)
    }

    private fun extractNumbers(line: String): List<Double> {
        return line.split(' ', '\t', '\n', '\r', ':', '/', '-', '|')
            .flatMap { token ->
                val normalized = OcrTextNormalizer.normalizeDigitToken(token)
                number.findAll(normalized).mapNotNull { match ->
                    match.value.toDoubleOrNull()
                }
            }
            .distinct()
    }

    private fun score(
        line: String,
        value: Double,
        kind: OdometerKind,
        previousMileage: Double?,
    ): Float {
        var score = 0.45f
        val upper = line.uppercase()

        if (kind == OdometerKind.TOTAL) score += 0.34f
        if (upper.contains("KM") || line.contains("\u516c\u91cc")) score += 0.08f
        if (value >= 1000 && value % 1.0 == 0.0) score += 0.08f
        if (kind == OdometerKind.TRIP) score -= 0.24f
        if (kind == OdometerKind.EXCLUDED) score -= 0.42f

        if (previousMileage != null && previousMileage.isFinite()) {
            val delta = value - previousMileage
            when {
                delta in 0.0..2000.0 -> score += 0.14f
                delta in 2000.0..10_000.0 -> score += 0.05f
                delta < 0.0 -> score -= 0.22f
            }
        }

        return score.coerceIn(0.05f, 0.98f)
    }

    private const val MAX_CANDIDATES = 6
}
