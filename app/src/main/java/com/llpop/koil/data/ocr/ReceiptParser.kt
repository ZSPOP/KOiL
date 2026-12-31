package com.llpop.koil.data.ocr

import java.time.LocalDate
import kotlin.math.abs

/**
 * Parses normalized OCR lines from a fuel receipt.
 *
 * The parser intentionally does not persist receipt metadata. It only ranks candidate values for
 * the existing entry form. Chinese receipt labels are represented as Unicode escapes so production
 * source files remain ASCII-only.
 *
 * Two rules shape the amount candidates:
 * - A label and its value may sit on one printed row (rebuilt by [OcrTextLayout]) or in a label
 *   column above a value column. Consecutive label rows are therefore paired with the consecutive
 *   value rows that follow them, in print order.
 * - A fuel purchase paid together with shop goods carries a paid amount that includes those goods.
 *   The fuel cost is the fuel line's own amount, prorated when a whole-order discount was applied.
 */
object ReceiptParser {

    private const val SHENG = "\u5347"
    private const val YOU = "\u6cb9"
    private const val UNIT_PRICE_LABEL = "\u5355\u4ef7"
    private const val MAX_CANDIDATES = 6

    /**
     * Fuel cost outranks every printed summary because it is the amount the app actually wants: a
     * ticket that also sold goods prints a paid amount covering them, and the app records fuel.
     */
    private const val FUEL_COST_CONFIDENCE = 0.99f

    /** Confidence of a figure the ticket proved by its own arithmetic; see [ReceiptVerifier]. */
    private const val VERIFIED_CONFIDENCE = 0.99f

    /** Rank bump for a figure the ticket prints twice; see [ReceiptAmountCandidate.corroborated]. */
    private const val REPEAT_BONUS = 0.03f

    /**
     * Ceiling for a corroborated figure, kept just below [FUEL_COST_CONFIDENCE].
     *
     * Repetition settles which of two equally labelled figures to trust; it must never overrule the
     * fuel-row rule, where the printed total deliberately covers goods the app does not record.
     */
    private const val CORROBORATION_CEILING = 0.98f

    private val gradeNumbers = setOf(92.0, 95.0, 98.0)

    private val volumeWithUnit = Regex("(\\d{1,3}(?:\\.\\d{1,3})?)\\s*(?:L|l|$SHENG)(?![\\s]*[/\\uFF0F])")

    /** A distance cell: a number followed by a kilometre unit, or a mileage label followed by one. */
    private val mileageUnitCell = Regex(
        "(\\d[\\d,]*\\.?\\d{0,2})\\s*(?:km|\\u516c\\u91cc)",
        RegexOption.IGNORE_CASE,
    )
    private val mileageLabelCell = Regex(
        "(?:\\u91cc\\u7a0b|ODO|ODOMETER)\\D{0,6}(\\d[\\d,]*\\.?\\d{0,2})",
        RegexOption.IGNORE_CASE,
    )

    /** A unit price cell: the price behind its label, or a figure written as money per litre. */
    private val unitPriceCell = Regex("(?:$UNIT_PRICE_LABEL)\\D{0,6}(\\d[\\d,]*\\.?\\d{0,2})")
    private val perLitreCell = Regex("(\\d[\\d,]*\\.?\\d{0,2})\\s*[/\\uFF0F]\\s*(?:[Ll]|$SHENG)")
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
        "\u5238\u62b5\u6263",
        "\u4f18\u60e0\u5238",
        "\u4ee3\u91d1\u5238",
        "\u62b5\u6263",
        "\u6ee1\u51cf",
        "\u7acb\u51cf",
        "\u6298\u6263",
        "\u4f18\u60e0",
    )
    private val gradePatterns = listOf(
        Regex("(92|95|98)\\s*#"),
        Regex("#\\s*(92|95|98)"),
        Regex("(92|95|98)\\s*\u53f7"),
        // The "#" of a grade is often read as an "L"; follow the fuel word to tell it from a volume.
        Regex("(92|95|98)\\s*[Ll\u5347]?\\s*(?:\u6c7d\u6cb9|\u67f4\u6cb9)"),
    )
    private val dieselPattern = Regex("(?:^|[^0-9])(0)\\s*(?:#|\u53f7)")
    private const val DIESEL_LABEL = "\u67f4\u6cb9"

    /** Fuel product words: a row containing one of them talks about fuel, not about its number. */
    private val fuelWords = listOf("\u6c7d\u6cb9", "\u67f4\u6cb9")

    /** Matches the product cell of a fuel row, e.g. "92# gasoline" or a bare product word. */
    private val fuelName = Regex("(?:92|95|98|0)?\\s*#?\\s*(?:\u6c7d\u6cb9|\u67f4\u6cb9)")

    /** Dates and timestamps are printed in the same columns as money and must not become money. */
    private val dateTime = Regex(
        "(20\\d{2}[-/.]\\d{1,2}[-/.]\\d{1,2})|(\\d{1,2}:\\d{2}(?::\\d{2})?)"
    )

    /**
     * A bare four digit year is never an amount. It reaches the amount column when a neighbouring
     * receipt shares the frame, and must not be joined into something like "2026.00".
     */
    private val yearStamp = Regex("(?<![0-9.,])(?:19|20)\\d{2}(?![0-9.,])")

    /** A real money cell always keeps its cents, so a bare digit never stands in for one. */
    private val moneyColumn = Regex("\\d[.,]\\d{2}(?!\\d)")

    fun parse(rawText: String): ReceiptOcrResult {
        val lines = OcrTextNormalizer.normalize(rawText)

        // The ticket's own arithmetic outranks the labels when it closes: a bare "7.85" under a
        // unit-price heading carries no unit, no slash and no label once one character is dropped,
        // and became a 7.85 litre volume. The proof also says what the price and the volume are, so
        // the amount column can no longer offer either of them as money.
        //
        // The printed amount is deliberately not replaced by the product: a ticket with a discount
        // multiplies out to a gross figure while the customer paid less, and the paid figure is what
        // belongs in the record.
        val verified = ReceiptVerifier.verify(lines)
        val volume = verified?.let { OcrField(it.volume, VERIFIED_CONFIDENCE, null) } ?: findFuelAmount(lines)
        val candidates = findAmounts(lines, volume?.value).toMutableList()
        val fuelCost = findFuelCost(lines, candidates, volume?.value)

        if (fuelCost != null && candidates.none { abs(it.amount - fuelCost.amount) < 0.005 }) {
            candidates.add(
                ReceiptAmountCandidate(
                    amount = fuelCost.amount,
                    kind = ReceiptAmountKind.FINAL_PAID,
                    label = fuelCost.label,
                    confidence = FUEL_COST_CONFIDENCE,
                    sourceLine = fuelCost.sourceLine,
                )
            )
        }

        val settled = verified?.let { dropProvenCells(candidates, it) } ?: candidates
        val safeFuelCost = verified?.let { proof ->
            fuelCost?.takeIf { !proof.isProvenCell(it.amount) }
        } ?: fuelCost

        return ReceiptOcrResult(
            fuelAmount = volume,
            amountCandidates = settled.sortedWith(amountOrder()).take(MAX_CANDIDATES),
            grade = findGrade(lines),
            receiptDate = findDate(lines),
            rawText = rawText,
            fuelCost = safeFuelCost?.let { OcrField(it.amount, FUEL_COST_CONFIDENCE, it.sourceLine) },
            verified = verified,
        )
    }

    /**
     * Removes the figures the arithmetic already assigned to another role.
     *
     * Once the ticket has proved which cell is the litre price and which is the volume, neither may
     * also stand as the amount: the 8.96 of a 8.96 x 40.00 = 358.40 ticket was offered as "98# petrol
     * 8.96" and preselected as the paid amount, and the 7.85 of the previous ticket became the fill.
     * The remaining amounts keep their own labels, because a discounted ticket pays less than the
     * product and that paid figure is the one to record.
     */
    private fun dropProvenCells(
        candidates: List<ReceiptAmountCandidate>,
        verified: ReceiptVerifier.Verified,
    ): List<ReceiptAmountCandidate> {
        val kept = candidates.filterNot { verified.isProvenCell(it.amount) }
        if (kept.isNotEmpty()) return kept
        return listOf(
            ReceiptAmountCandidate(
                amount = verified.amount,
                kind = ReceiptAmountKind.FINAL_PAID,
                label = null,
                confidence = VERIFIED_CONFIDENCE,
                sourceLine = verified.evidence(),
            )
        )
    }

    private fun amountOrder() =
        compareByDescending<ReceiptAmountCandidate> { it.kind.priority }
            .thenByDescending { it.confidence }
            .thenByDescending { it.amount }

    private fun findFuelAmount(lines: List<String>): OcrField<Double>? {
        var best: Triple<Double, String, Float>? = null

        lines.forEach { original ->
            val line = OcrTextNormalizer.compactDecimalSpaces(original)
            if (OcrDocumentClassifier.isFuelConsumptionLine(line)) return@forEach
            // A fuel product row carries the grade, not the volume: its separator is often read as
            // an "L", which used to turn "92# gasoline" into a 92 litre fill.
            val graded = gradePatterns.any { it.containsMatchIn(line) } || fuelWords.any { line.contains(it) }
            val unitPrices = unitPriceValues(line)

            volumeWithUnit.findAll(line).forEach { match ->
                val value = match.groupValues[1].toDoubleOrNull() ?: return@forEach
                if (value !in 0.5..500.0) return@forEach
                // The litre price sits in the same row and carries the same mark; a mark lost to the
                // print makes "7.85/L" a 7.85 litre fill, so the price cell is never the volume.
                if (value in unitPrices) return@forEach
                if (graded && value % 1.0 == 0.0 && value in gradeNumbers) return@forEach
                val labeled = quantityLabels.any { line.contains(it) } || line.contains(SHENG)
                val confidence = when {
                    labeled && line.contains(SHENG) -> 0.96f
                    labeled -> 0.92f
                    graded -> 0.78f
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

    /**
     * The amount the user actually paid for the fuel itself.
     *
     * A ticket that mixes fuel with shop goods prints a paid amount covering both, so the fuel row
     * is the only trustworthy base. When a whole-order discount was applied the fuel share is
     * prorated, because nothing on the ticket says which row the discount belongs to.
     */
    private fun findFuelCost(
        lines: List<String>,
        candidates: List<ReceiptAmountCandidate>,
        volume: Double?,
    ): FuelLine? {
        var fuelRow: FuelLine? = null
        // The product name is often printed on a row of its own, with the quantity, unit price and
        // amount on the row below. The name then labels those numbers instead of being lost.
        var pendingName: String? = null

        lines.forEach { original ->
            if (fuelRow != null) return@forEach
            val line = OcrTextNormalizer.compactDecimalSpaces(original)
            if (OcrDocumentClassifier.isFuelConsumptionLine(line)) return@forEach
            // Only a row that names the product counts as the fuel row; a grade mark alone also
            // shows up in the volume cell ("92#" printed once) and must not become the fuel cost.
            val named = fuelWords.any { line.contains(it) }
            val name = fuelName.find(line)?.value?.trim()?.takeIf { it.isNotEmpty() }
            if (named && name != null && !volumeWithUnit.containsMatchIn(line)) {
                pendingName = name
                return@forEach
            }
            if (!named && pendingName == null) return@forEach
            if (!volumeWithUnit.containsMatchIn(line)) return@forEach
            val values = OcrTextNormalizer.moneyValues(line)
                .filterNot { isVolumeValue(line, it.second) }
                .filterNot { isGradeCell(line, it.second, it.first) }
            if (values.isEmpty()) return@forEach
            val lineAmount = values.last().first
            if (lineAmount !in 0.5..100_000.0) return@forEach
            if (!multipliesOut(values, lineAmount, volume)) return@forEach
            fuelRow = FuelLine(
                amount = lineAmount,
                label = name ?: pendingName,
                sourceLine = original,
            )
        }

        val row = fuelRow ?: return null
        val paid = candidates.firstOrNull { it.kind == ReceiptAmountKind.FINAL_PAID }
        val discounted = candidates.firstOrNull { it.kind == ReceiptAmountKind.DISCOUNTED_RECEIVABLE }
        val gross = candidates
            .filter { it.kind == ReceiptAmountKind.GROSS_ORDER }
            .maxByOrNull { it.amount }

        val amount = when {
            // A discount printed on the ticket already belongs to the single fuel row.
            discounted != null -> discounted.amount
            paid != null && gross != null && gross.amount > paid.amount + 0.05 ->
                roundToCents(row.amount * paid.amount / gross.amount)
            // The fuel row is the whole order only when nothing else was bought: without another line
            // item, whatever was paid is what the fuel cost. Prorating there would invent a share.
            paid != null &&
                (gross == null || gross.amount <= row.amount + 0.05) &&
                !hasOtherItemRows(lines) -> paid.amount
            else -> row.amount
        }
        return row.copy(amount = amount)
    }

    private fun findAmounts(lines: List<String>, volume: Double?): List<ReceiptAmountCandidate> {
        // A decimal broken across the point ("126. 75") still has to look like a money column,
        // otherwise its row is skipped and the whole-order total silently disappears.
        val rows = lines
            .map { Row(OcrTextNormalizer.compactDecimalSpaces(moneyText(it)), it) }
            .filter { it.text.isNotBlank() }
        val result = LinkedHashMap<Double, ReceiptAmountCandidate>()

        var index = 0
        while (index < rows.size) {
            val row = rows[index]
            val values = amountCells(row.text, volume)
            val label = findAmountLabel(row.text)

            if (values.isNotEmpty()) {
                // A line-item row owns its own amount. When the print runs together the summary
                // labels of the block below land on the product row, and relabelling the item price
                // as a paid or discounted amount invents a number the ticket never printed.
                if (label != null && !isItemRow(row.text)) {
                    record(result, label, nearestMoney(values, label.range)?.first, row)
                }
                index++
                continue
            }

            if (label == null || isTableHeader(row.text)) {
                index++
                continue
            }

            val labelBlock = mutableListOf<LabelMatch>()
            while (index < rows.size) {
                val current = rows[index]
                if (OcrTextNormalizer.moneyValues(current.text).isNotEmpty()) break
                if (isTableHeader(current.text)) break
                val currentLabel = findAmountLabel(current.text) ?: break
                labelBlock.add(currentLabel)
                index++
            }
            if (labelBlock.isEmpty()) {
                index++
                continue
            }

            // Only a row that really looks like the money column may take one of the labels above:
            // a sliced date fragment or a discount row must never inherit a payment label.
            val moneyBlock = mutableListOf<Row>()
            while (index < rows.size) {
                val current = rows[index]
                if (findAmountLabel(current.text) != null) break
                if (isDiscountOnly(current.text)) break
                if (OcrTextNormalizer.moneyValues(current.text).isEmpty()) break
                if (!moneyColumn.containsMatchIn(current.text)) break
                // A row whose only money-shaped cell is the odometer is not part of the money column.
                // Skipping it — instead of letting it take a label — keeps the wallet-payment label
                // paired with the 254.73 below it rather than with the 42158.00 printed on the
                // mileage row.
                if (amountCells(current.text, volume).isEmpty()) {
                    index++
                    continue
                }
                moneyBlock.add(current)
                index++
            }
            if (moneyBlock.isEmpty()) continue

            val pairs = minOf(labelBlock.size, moneyBlock.size)
            for (position in 0 until pairs) {
                recordFromColumn(result, labelBlock[position], moneyBlock[position], volume)
            }
        }

        val paid = result.values
            .filter { it.kind == ReceiptAmountKind.FINAL_PAID }
            .maxByOrNull { it.confidence }
        return result.values.map { candidate ->
            if (paid != null &&
                candidate.kind == ReceiptAmountKind.DISCOUNTED_RECEIVABLE &&
                candidate.amount > paid.amount + 0.005
            ) {
                // A discount can never raise the price. A "discounted" cell bigger than the paid
                // amount is a gross row that lost its own label, so drop the misleading wording.
                candidate.copy(kind = ReceiptAmountKind.GROSS_ORDER, label = null)
            } else {
                candidate
            }
        }.sortedWith(amountOrder())
    }

    private fun record(
        result: MutableMap<Double, ReceiptAmountCandidate>,
        label: LabelMatch,
        amount: Double?,
        row: Row,
    ) {
        if (amount == null || amount !in 0.5..100_000.0) return
        // A generic "amount/total" label on a quantity or unit-price row is a count or a volume,
        // not money; only an explicit payment label may share a line with those words.
        if (label.kind == ReceiptAmountKind.GROSS_ORDER &&
            label.keyword in genericGrossLabels &&
            (quantityLabels.any { row.text.contains(it) } ||
                row.text.contains(UNIT_PRICE_LABEL) ||
                row.text.contains(SHENG))
        ) {
            return
        }
        val candidate = ReceiptAmountCandidate(
            amount = amount,
            kind = label.kind,
            label = label.keyword,
            confidence = amountConfidence(label.kind, label.keyword),
            sourceLine = row.original,
        )
        // The same amount printed under two labels (order amount, discounted amount, paid amount)
        // is one value to the user: keep the strongest label instead of two chips.
        val existing = result[amount]
        result[amount] = when {
            existing == null -> candidate
            isStronger(candidate, existing) -> candidate.corroborated()
            else -> existing.corroborated()
        }
    }

    /**
     * Marks a value the ticket printed more than once.
     *
     * A figure that appears in two rows is corroborated by its own repetition: misreading the same
     * cell twice into the same wrong number is far less likely than one row being washed out by a
     * fold, which is exactly how a single misread figure used to outrank the amount printed twice.
     */
    private fun ReceiptAmountCandidate.corroborated(): ReceiptAmountCandidate {
        val raised = (confidence + REPEAT_BONUS).coerceAtMost(CORROBORATION_CEILING)
        return copy(confidence = maxOf(confidence, raised))
    }

    private fun recordFromColumn(
        result: MutableMap<Double, ReceiptAmountCandidate>,
        label: LabelMatch,
        row: Row,
        volume: Double?,
    ) {
        // The value column may start with a product row that was pushed below its labels; that cell
        // is the item amount and cannot take a summary label either.
        if (isItemRow(row.text)) return
        val values = amountCells(row.text, volume)
        val amount = values.lastOrNull { !isVolumeValue(row.text, it.second) }?.first ?: return
        record(result, label, amount, row)
    }

    /**
     * The volume and the unit price of a product row are numbers, not money: a row printed as
     * "38.50 7.79 299.88" multiplies into its own total, so the first two cells are dropped.
     * A value that repeats the fill volume is the litre count even when OCR lost its unit.
     */
    private fun amountCells(text: String, volume: Double?): List<Pair<Double, IntRange>> {
        val values = OcrTextNormalizer.moneyValues(text)
        val productStart = productCellsStart(values)
        val cells = if (productStart == null) {
            values
        } else {
            values.filterIndexed { index, _ ->
                index != productStart && index != productStart + 1
            }
        }
        val distances = mileageValues(text)
        val unitPrices = unitPriceValues(text)
        return cells.filterNot { cell ->
            repeatsVolume(text, cell.first, volume) ||
                cell.first in distances ||
                cell.first in unitPrices
        }
    }

    /**
     * The distance cells of a row.
     *
     * A ticket prints the odometer beside the litres and the amount, and the cell is read with cents
     * ("42158.00"), so it looks exactly like money: the payment label printed above it paired with
     * this number and the sheet opened with 42158.00 paid for a 254.73 fill.
     */
    private fun mileageValues(line: String): Set<Double> = cellValues(line, mileageUnitCell, mileageLabelCell)

    /**
     * The unit price cells of a row.
     *
     * A litre price is a number with cents in the same columns as a volume and an amount. When the
     * litre mark itself was lost the price became the fuelling volume ("7.85 L"), and when the volume
     * was lost it became the amount paid.
     */
    private fun unitPriceValues(line: String): Set<Double> = cellValues(line, unitPriceCell, perLitreCell)

    private fun cellValues(line: String, vararg patterns: Regex): Set<Double> {
        val values = mutableSetOf<Double>()
        patterns.forEach { pattern ->
            pattern.findAll(line).forEach { match ->
                match.groupValues.getOrNull(1)
                    ?.replace(",", "")
                    ?.toDoubleOrNull()
                    ?.let(values::add)
            }
        }
        return values
    }

    /**
     * Index of the first cell of a "quantity, unit price, amount" triple that multiplies out, or null
     * when the row has none. Such a row is a line item, so its first two cells are a count and a
     * price rather than money, and the row itself belongs to a product instead of to a total.
     */
    private fun productCellsStart(values: List<Pair<Double, IntRange>>): Int? {
        for (index in 0..values.size - 3) {
            val quantity = values[index].first
            val unitPrice = values[index + 1].first
            val amount = values[index + 2].first
            if (abs(quantity * unitPrice - amount) <= maxOf(0.05, amount * 0.002)) return index
        }
        return null
    }

    /** A row that names the fuel or prints a multiplying quantity/price/amount triple. */
    private fun isItemRow(text: String): Boolean =
        fuelWords.any { text.contains(it) } ||
            productCellsStart(OcrTextNormalizer.moneyValues(text)) != null

    /** True when the ticket also carries a non-fuel line item, which the fuel cost has to exclude. */
    private fun hasOtherItemRows(lines: List<String>): Boolean =
        lines.any { original ->
            val text = OcrTextNormalizer.compactDecimalSpaces(moneyText(original))
            fuelWords.none { text.contains(it) } && isItemRow(text)
        }

    /**
     * The grade mark of a fuel row ("92#" or "95" followed by a grade character) is a number, but it
     * is never money. Telling the two apart by the mark that follows the digits keeps a grade from
     * becoming the fuel line's own amount.
     */
    private fun isGradeCell(line: String, range: IntRange, value: Double): Boolean {
        if (value % 1.0 != 0.0 || value !in gradeNumbers) return false
        val token = line.substring(range.first, range.last + 1)
        if (token.any { it == '.' || it == ',' }) return false
        val tail = line.substring(range.last + 1).trimStart()
        return tail.startsWith("#") || tail.startsWith("\u53f7")
    }

    /**
     * True when the fuel row's amount agrees with the quantity and unit price printed beside it.
     *
     * The amount is the last cell of the row and the one a fold, a highlight or a shadow hits first,
     * so it is where a digit gets misread. A row that does not multiply out was not read correctly
     * and must not become the fuel cost: another row, or the printed payment label, takes over.
     */
    private fun multipliesOut(
        values: List<Pair<Double, IntRange>>,
        lineAmount: Double,
        volume: Double?,
    ): Boolean {
        if (volume == null || values.size < 2) return true
        val unitPrice = values[values.size - 2].first
        if (unitPrice !in 0.1..1000.0) return true
        return abs(volume * unitPrice - lineAmount) <= maxOf(0.1, volume * 0.02)
    }

    private fun repeatsVolume(text: String, value: Double, volume: Double?): Boolean =
        volume != null && abs(value - volume) < 0.01 && fuelWords.any { text.contains(it) }

    private fun isStronger(candidate: ReceiptAmountCandidate, existing: ReceiptAmountCandidate): Boolean {
        if (candidate.kind.priority != existing.kind.priority) {
            return candidate.kind.priority > existing.kind.priority
        }
        return candidate.confidence > existing.confidence
    }

    /**
     * A header such as "quantity order-amount" names columns rather than a single value, so it must
     * not donate its label to the first amount of the table below.
     */
    private fun isTableHeader(line: String): Boolean =
        quantityLabels.any { line.contains(it) } || line.contains(UNIT_PRICE_LABEL)

    private fun isDiscountOnly(line: String): Boolean = discountOnlyLabels.any { line.contains(it) }

    private fun isVolumeValue(line: String, range: IntRange): Boolean {
        val tail = line.substring(range.last + 1).trimStart()
        return tail.startsWith("L", ignoreCase = true) || tail.startsWith(SHENG)
    }

    /** Removes dates, times and bare years before money is extracted from a row. */
    private fun moneyText(line: String): String =
        dateTime.replace(yearStamp.replace(line, " "), " ")

    private data class Row(val text: String, val original: String)

    private data class FuelLine(val amount: Double, val label: String?, val sourceLine: String)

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

        if (isDiscountOnly(line)) return null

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

    private fun roundToCents(value: Double): Double = Math.round(value * 100.0) / 100.0
}
