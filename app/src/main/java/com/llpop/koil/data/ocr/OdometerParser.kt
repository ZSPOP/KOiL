package com.llpop.koil.data.ocr

import kotlin.math.abs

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
    /**
     * The "L" of a consumption unit is printed thin and comes back as a "1", an "I" or a bar as often
     * as it comes back as an "L", and the two zeros are just as often "O". Matching only a real "L"
     * followed by a real "1" let "7.2 1/100KM" pass as a volume row.
     */
    private val consumptionUnit = Regex(
        "(?:[Ll1I|]\\s*[/\\uFF0F]\\s*1[0O]{2})|(?:\\u767e\\u516c\\u91cc)",
        RegexOption.IGNORE_CASE,
    )
    private val speedUnit = Regex("KM\\s*/\\s*H", RegexOption.IGNORE_CASE)

    /**
     * Dial scales and the multipliers printed beside them.
     *
     * A tachometer prints "x1000 r/min" next to its needle and a speedometer prints "km/h"; both sit
     * on the same row as the odometer of a dense cluster once the recognizer merges the row. The
     * multiplier then reads as a four digit distance and, because a speedometer's unit shares a row
     * with it, the scale won the prefill over a correctly read six digit odometer.
     *
     * These are cut out of the row rather than dropping the row: dropping it took a correctly read
     * odometer with it the moment the speedometer's unit landed beside it, because both [classify]
     * and [gaugeScale] treat any "km/h" on the row as proof that the row is not a distance.
     */
    private val gaugeScale = Regex(
        "(?:[x\u00d7*]\\s*\\d{1,4})" +
            "|(?:\\d{1,5}\\s*(?:r\\s*/\\s*min|rpm|/\\s*min|\\u8f6c\\s*/\\s*\\u5206|km\\s*/\\s*h))" +
            "|(?:r\\s*/\\s*min|rpm|/\\s*min|\\u8f6c\\s*/\\s*\\u5206|km\\s*/\\s*h)",
        RegexOption.IGNORE_CASE,
    )


    fun parse(rawText: String, previousMileage: Double? = null): OdometerOcrResult {
        val candidates = LinkedHashMap<Double, OdometerCandidate>()
        var carriedKind: OdometerKind? = null
        var carriedUnit = false

        joinBareUnits(OcrTextNormalizer.normalize(rawText)).forEach { original ->
            val line = OcrTextNormalizer.compactDecimalSpaces(original)
            // A cluster prints its dial scales in the same frame and sometimes in the same visual
            // row as the odometer: "x1000 r/min" beside the rev counter, "km/h" beside the speedo.
            // Those cells are multipliers and units of other gauges, never a distance, so they are
            // removed from the row before anything else looks at it. Removing them - instead of
            // discarding the row - keeps a correctly read odometer that happens to share its row
            // with a unit: the unit alone used to be enough to throw the whole reading away.
            val scaleFree = gaugeScale.replace(line, " ")
            val numbers = extractNumbers(dateTime.replace(scaleFree, " "))

            if (numbers.isEmpty()) {
                // A label alone on its line applies to the value printed underneath it, and so does a
                // bare unit: a full-screen cluster prints "TOTAL", then "45820", then "km", and the
                // recognizer returns each of them as its own line, which used to leave the number
                // with neither a label nor a unit beside it and the whole frame without a candidate.
                // Read on the original row, not the scale-free one: "km/h" on a row of its own would
                // otherwise carry the "km" of the speedometer onto the odometer below it.
                val lineKind = classify(line)
                when {
                    lineKind == OdometerKind.TOTAL || lineKind == OdometerKind.TRIP ->
                        carriedKind = lineKind
                    lineKind == OdometerKind.UNKNOWN && mileageUnit.containsMatchIn(line) ->
                        carriedUnit = true
                }
                return@forEach
            }

            val lineKind = classify(scaleFree)
            val inherited = lineKind == OdometerKind.UNKNOWN
            val kind = if (inherited) carriedKind ?: lineKind else lineKind
            val unitCarried = inherited && carriedUnit
            if (inherited) {
                carriedKind = null
                carriedUnit = false
            }

            if (!isMileageLine(scaleFree, kind) && !unitCarried) return@forEach

            val readings = if (kind == OdometerKind.TOTAL || kind == OdometerKind.TRIP) {
                tightenLabelledRow(numbers)
            } else {
                numbers
            }

            readings.forEach { value ->
                if (!looksLikeOdometer(value, kind)) return@forEach
                val confidence = (score(line, value, kind, previousMileage) + joinedBonus(numbers, value))
                    .coerceIn(0.05f, 0.98f)
                candidates.record(
                    OdometerCandidate(
                        mileage = value,
                        kind = kind,
                        confidence = confidence,
                        sourceLine = original,
                    )
                )
                // A recognizer that runs the odometer into the dial printed beside it reads one digit
                // too many ("1231456" for "123456") and then sits just under the prefill threshold,
                // so the sheet stays empty even though the reading is on the frame. Offering the
                // shorter reading keeps the choice with the user instead of with the recognizer.
                val shorter = shorterReading(value, previousMileage)
                if (shorter != null) {
                    candidates.record(
                        OdometerCandidate(
                            mileage = shorter,
                            kind = kind,
                            confidence = (confidence - SHORTER_READING_PENALTY).coerceIn(0.05f, 0.98f),
                            sourceLine = original,
                        )
                    )
                }
            }
        }

        // A seven digit reading that starts with a "1" next to its own six digit version is the
        // recognizer running the odometer into the dial, not a car that covered a million
        // kilometres: the shorter reading is the one to prefill, the longer one stays selectable.
        candidates.values.toList().forEach { candidate ->
            val shorter = shorterReading(candidate.mileage, previousMileage) ?: return@forEach
            if (candidates.containsKey(shorter)) {
                candidates[candidate.mileage] = candidate.copy(
                    confidence = (candidate.confidence - LONGER_READING_PENALTY).coerceAtLeast(0.05f)
                )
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

    /**
     * Re-attaches a unit the recognizer printed on a line of its own to the number above it.
     *
     * A cluster prints "45820 km" as one string; the recognizer returns "45820" and "km" separately
     * whenever the glyphs do not share a line box, and the number then has neither a label nor a unit
     * beside it, so the frame yields nothing at all. Only a line that carries a unit and no digits is
     * joined, and only forwards, so a dial tick printed under the odometer cannot absorb it.
     */
    private fun joinBareUnits(lines: List<String>): List<String> {
        val joined = mutableListOf<String>()
        lines.forEach { line ->
            val bareUnit = extractNumbers(line).isEmpty() &&
                mileageUnit.containsMatchIn(line) &&
                !consumptionUnit.containsMatchIn(line) &&
                !speedUnit.containsMatchIn(line)
            if (bareUnit && joined.isNotEmpty()) {
                joined[joined.lastIndex] = joined.last().trimEnd() + " " + line.trim()
            } else {
                joined.add(line)
            }
        }
        return joined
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

    /**
     * Whether a number can be an odometer reading at all.
     *
     * A reading that neither a label nor a unit vouches for needs five digits: the dial prints its
     * ticks beside the unit word, so a bare "20" on the same row as "km" arrived as a candidate and
     * pushed the real reading down the list. A real cluster almost always prints "ODO", "TOTAL" or
     * "km" next to its odometer, on either side, so this floor only guards the frame where nothing
     * at all identifies the number - the one frame where a guess would be invented, not read.
     */
    private fun looksLikeOdometer(value: Double, kind: OdometerKind): Boolean {
        if (value !in 1.0..9_999_999.9) return false
        return kind != OdometerKind.UNKNOWN || value >= UNLABELLED_FLOOR
    }

    /**
     * The reading with the digit the recognizer invented removed, or null when that cannot be told.
     *
     * A cluster printed next to a tick comes back with one digit too many ("1231456" for "123456"),
     * and the extra digit is not always at the front. Which one it is can only be decided against
     * the previous record: the reading the car actually shows is within a tank of it, so the
     * deletion that lands nearest the record wins. Without a record the parser must not guess — a
     * wrong six digit number would be prefilled as if it had been read.
     */
    private fun shorterReading(value: Double, previousMileage: Double?): Double? {
        if (value % 1.0 != 0.0) return null
        if (previousMileage == null || !previousMileage.isFinite()) return null
        val digits = value.toLong().toString()
        if (digits.length != SHORTER_DIGITS) return null
        return digits.indices
            .mapNotNull { index -> digits.removeRange(index, index + 1).toDoubleOrNull() }
            .filter { it >= UNLABELLED_FLOOR && abs(it - previousMileage) <= SHORTER_MATCH_WINDOW }
            .minByOrNull { abs(it - previousMileage) }
    }

    /** Keeps the more confident of two candidates carrying the same reading. */
    private fun MutableMap<Double, OdometerCandidate>.record(candidate: OdometerCandidate) {
        val existing = this[candidate.mileage]
        if (existing == null || existing.confidence < candidate.confidence) {
            this[candidate.mileage] = candidate
        }
    }

    private fun score(
        line: String,
        value: Double,
        kind: OdometerKind,
        previousMileage: Double?,
    ): Float {
        var score = BASE_SCORE
        val upper = line.uppercase()

        if (kind == OdometerKind.TOTAL) score += 0.34f
        if (upper.contains("KM") || line.contains("\u516c\u91cc")) score += 0.18f
        if (value >= UNLABELLED_FLOOR && value % 1.0 == 0.0) score += 0.10f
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

    /**
     * A reading that carries no label still has the unit behind it, and the unit is the strongest
     * evidence a dashboard frame offers once the label itself is too small to read. Without the
     * higher base a unit-only reading topped out at 0.61 and never reached the prefill threshold,
     * so a correctly read odometer still left the sheet empty and asked the user to pick.
     */
    private const val BASE_SCORE = 0.50f

    /** Smallest reading a unit alone can vouch for; see [looksLikeOdometer]. */
    private const val UNLABELLED_FLOOR = 10000.0

    /** Digit count of a reading that may carry one invented digit; see [shorterReading]. */
    private const val SHORTER_DIGITS = 7

    /** How far a repaired reading may sit from the previous record and still count as that car. */
    private const val SHORTER_MATCH_WINDOW = 3000.0

    /** Keeps a dropped-digit reading below the number it was derived from. */
    private const val SHORTER_READING_PENALTY = 0.04f

    /** Sinks a reading that is the plain misread of a shorter one; see [parse]. */
    private const val LONGER_READING_PENALTY = 0.20f

    private const val MAX_CANDIDATES = 6
}
