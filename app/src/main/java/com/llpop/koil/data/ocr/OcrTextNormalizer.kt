package com.llpop.koil.data.ocr

import java.text.Normalizer

/**
 * Text cleanup shared by receipt and odometer parsing. OCR engines already return lines, but
 * full-width punctuation, internal spaces and decimal-point breaks still vary by station/app.
 */
object OcrTextNormalizer {

    private val whitespace = Regex("\\s+")
    private val brokenDecimal = Regex("(\\d)\\s*[.,\\u3002\\u00B7]\\s*(\\d)")
    private val moneyToken = Regex(
        "(?:(?:RMB|CNY)\\s*)?[\uFFE5]?\\s*([0-9]{1,5}(?:,[0-9]{3})*(?:\\.[0-9]{1,2})?)"
    )
    private val numberToken = Regex("[0-9][0-9,.,OoIl|]*")

    fun normalizeLine(raw: String): String {
        val compatibility = Normalizer.normalize(raw, Normalizer.Form.NFKC)
        return compatibility
            .replace('\uFFE5', '\u00A5')
            .replace('\uFF0E', '.')
            .replace('\u3002', '.')
            .replace('\uFF0C', ',')
            .replace(whitespace, " ")
            .trim()
    }

    fun normalize(text: String): List<String> =
        text.lineSequence()
            .map { normalizeLine(it) }
            .filter { it.isNotBlank() }
            .toList()

    fun compactDecimalSpaces(line: String): String =
        brokenDecimal.replace(line) { match ->
            "${match.groupValues[1]}.${match.groupValues[2]}"
        }

    fun moneyValues(line: String): List<Pair<Double, IntRange>> {
        val cleaned = compactDecimalSpaces(line)
        return moneyToken.findAll(cleaned).mapNotNull { match ->
            val value = match.groupValues[1].replace(",", "").toDoubleOrNull()
                ?: return@mapNotNull null
            if (!value.isFinite() || value < 0.01) return@mapNotNull null
            value to match.range
        }.toList()
    }

    fun digitLikeTokens(line: String): List<String> =
        numberToken.findAll(compactDecimalSpaces(line)).map { it.value }.toList()

    /**
     * Convert common digit/letter confusions only inside a token that already looks numeric.
     * Global replacement would corrupt labels such as ODO.
     */
    fun normalizeDigitToken(token: String): String {
        val hasDigit = token.any { it.isDigit() }
        if (!hasDigit) return token
        val digitLikeCount = token.count { it.isDigit() || it in "OoIl|.," }
        if (digitLikeCount.toDouble() / token.length < 0.7) return token
        return token
            .replace('O', '0')
            .replace('o', '0')
            .replace('Q', '0')
            .replace('D', '0')
            .replace('I', '1')
            .replace('l', '1')
            .replace('|', '1')
    }
}
