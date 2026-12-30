package com.llpop.koil.data.ocr

/**
 * One OCR text line with its position on the frame.
 *
 * ML Kit already returns a bounding box per line, but the parser used to receive the flat text
 * only. A receipt prints a label column and a value column that are visually one row, so the flat
 * text split them into two lines and the pairing between a label and its amount depended on the
 * order the recognizer happened to emit them in. Keeping the geometry lets the same row be
 * rebuilt before parsing.
 */
data class OcrLineBox(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

/**
 * Rebuilds visual table rows from positioned OCR lines.
 *
 * Lines whose vertical extents overlap belong to the same printed row; inside a row the cells are
 * ordered by their left edge. The result is ordinary newline separated text, so every parser keeps
 * working unchanged and a label plus its amount end up in the same line.
 */
object OcrTextLayout {

    /** Two lines share a row when their vertical extents overlap by at least this much. */
    private const val ROW_OVERLAP_RATIO = 0.5f

    fun rowsText(lines: List<OcrLineBox>): String {
        val visible = lines.filter { it.text.isNotBlank() }
        if (visible.isEmpty()) return ""

        val rows = mutableListOf<MutableList<OcrLineBox>>()
        var rowTop = 0
        var rowBottom = 0

        visible.sortedBy { (it.top + it.bottom) / 2 }.forEach { line ->
            val lineHeight = (line.bottom - line.top).coerceAtLeast(1)
            val rowHeight = (rowBottom - rowTop).coerceAtLeast(1)
            val overlap = minOf(line.bottom, rowBottom) - maxOf(line.top, rowTop)
            val threshold = ROW_OVERLAP_RATIO * minOf(lineHeight, rowHeight)

            if (rows.isNotEmpty() && overlap > 0 && overlap >= threshold) {
                rows.last().add(line)
                rowTop = minOf(rowTop, line.top)
                rowBottom = maxOf(rowBottom, line.bottom)
            } else {
                rows.add(mutableListOf(line))
                rowTop = line.top
                rowBottom = line.bottom
            }
        }

        return rows.joinToString("\n") { row ->
            row.sortedBy { it.left }.joinToString(" ") { it.text.trim() }
        }
    }
}