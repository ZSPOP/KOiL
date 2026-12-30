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
        // Service intervals share the "kg/km" style wording of a mileage row but are not mileage.
        "\u4fdd\u517b\u95f4\u9694",
        "\u4fdd\u517b\u5468\u671f",
        "\u4fdd\u517b\u91cc\u7a0b",
        "\u4e0b\u6b21\u4fdd\u517b",
        "\u4fdd\u517b",
        "\u4fdd\u990a\u9593\u9694",
        "\u4fdd\u990a",
        "\u673a\u6cb9",
        "\u6a5f\u6cb9",
    )
    private val dateTime = Regex(
        "(20\\d{2}[-/.]\\d{1,2}[-/.]\\d{1,2})|(\\d{1,2}:\\d{2}(?::\\d{2})?)"
    )
    private val number = Regex("\\d{1,7}(?:\\.\\d)?")
    private val mileageUnit = Regex("(?:km|\\u516c\\u91cc)", RegexOption.IGNORE_CASE)
    private val consumptionUnit = Regex(
        "(?:L\\s*[/\\uFF0F]\\s*1[0O]{1,2})|(?:\\u767e\\u516c\\u91cc)",
        RegexOption.IGNORE_CASE,
    )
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
            val kind = if (inherited) carriedKind ?: lineKind else lineKind
            if (inherited) carriedKind = null

            if (!isMileageLine(line, kind)) return@forEach

            val readings = if (kind == OdometerKind.TOTAL || kind == OdometerKind.TRIP) {
                tightenLabelledRow(numbers)
            } else {
                numbers
            }

            readings.forEach { value ->
                if (value !in 1.0..9_999_999.9) return@forEach
                val confidence = (score(line, value, kind, previousMileage) + joinedBonus(numbers, value))
                    .coerceIn(0.05f, 0.98f)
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

        // A trip reading is only a fallback: once the total is on the screen, a small trip value
        // can never be the odometer and would invite a record that looks like a meter rollback.
        val hasTotal = candidates.values.any { it.kind == OdometerKind.TOTAL }
        val pool = if (hasTotal) {
            candidates.values.filter { it.kind == OdometerKind.TOTAL }
        } else {
            candidates.values
        }
        val sorted = pool.sortedWith(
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
            if (label.first().isLetter()) containsLatinLabel(upper, label) else line.contains(label)
        }
        if (hasTotal) return OdometerKind.TOTAL

        val hasExcluded = excludedLabels.any { line.contains(it) }
        if (hasExcluded) return OdometerKind.EXCLUDED

        val hasTrip = tripLabels.any { label ->
            if (label.first().isLetter()) containsLatinLabel(upper, label) else line.contains(label)
        }
        return if (hasTrip) OdometerKind.TRIP else OdometerKind.UNKNOWN
    }

    /**
     * Dot-matrix clusters render ODO as 0D0 and TRIP as TR1P, so Latin labels are matched with the
     * digit/letter look-alikes that OCR tends to confuse. Numbers are unaffected because this only
     * widens the label patterns.
     */
    private fun containsLatinLabel(upper: String, label: String): Boolean =
        latinLabelRegex(label).containsMatchIn(upper)

    private fun latinLabelRegex(label: String): Regex {
        val body = label.map { char ->
            when (char) {
                'O' -> "[O0Q]"
                'D' -> "[D0]"
                'I' -> "[I1L]"
                'S' -> "[S5]"
                'B' -> "[B8]"
                'Z' -> "[Z2]"
                'G' -> "[G6]"
                else -> Regex.escape(char.toString())
            }
        }.joinToString("")
        return Regex(body)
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

    /**
     * A dot-matrix cluster prints the odometer in two groups ("0682" and "14") because of the wide
     * gap inside the number, and the dial's tick marks often land in the same printed row. Inside a
     * labelled row the mileage is the longest digit run, so the groups are joined first and the
     * shorter numbers on that row are dropped instead of every one of them becoming a candidate.
     */
    private fun tightenLabelledRow(numbers: List<Double>): List<Double> {
        var readings = numbers
        joinedSplitGroups(numbers)?.let { readings = readings + it }
        val longest = readings.maxOfOrNull { integerDigits(it) } ?: return readings
        return readings.filter { integerDigits(it) == longest }
    }

    /**
     * Joins the digit groups a wide gap split, only when the result can really be an odometer. The
     * join is built forward from each group and stops at six digits, so a dial tick printed after
     * the odometer cannot inflate the number; the longest join wins and ties keep the leftmost one.
     */
    private fun joinedSplitGroups(numbers: List<Double>): Double? {
        val groups = numbers.filter { it % 1.0 == 0.0 && integerDigits(it) >= 2 }
        if (groups.size < 2) return null
        var best: Double? = null
        var bestDigits = 0
        for (start in groups.indices) {
            val builder = StringBuilder()
            for (index in start until groups.size) {
                builder.append(groups[index].toLong().toString())
                val digits = builder.length
                if (digits > 6) break
                if (digits >= 4 && digits > bestDigits) {
                    bestDigits = digits
                    best = builder.toString().toDoubleOrNull()
                }
            }
        }
        return best
    }

    private fun joinedBonus(numbers: List<Double>, value: Double): Float =
        if (joinedSplitGroups(numbers) == value) 0.06f else 0f

    private fun integerDigits(value: Double): Int = value.toLong().toString().trimStart('-').length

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
