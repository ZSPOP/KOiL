package com.llpop.koil.ui.component

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The exact rule behind every numeric field: which characters survive, and why Unicode digits must not reach the parser.
 *
 * Regression: the filter used `Char.isDigit()`, which is true for Unicode digits (full-width `U+FF11`, Arabic-Indic `U+0661`),
 * while `toDoubleOrNull()` / `toIntOrNull()` only accept ASCII — the digit stayed in the field and the parse returned
 * null, so the user saw "invalid input" for a number that looked perfectly fine.
 *
 * Full-width digits are converted rather than dropped: a keystroke that vanishes is as confusing as a failed parse.
 */
class SanitizeDecimalTextTest {

    @Test
    fun `plain integers and one decimal point survive unchanged`() {
        assertEquals("123", sanitizeDecimalText("123"))
        assertEquals("1.5", sanitizeDecimalText("1.5"))
        assertEquals("0.25", sanitizeDecimalText("0.25"))
    }

    @Test
    fun `full-width digits become ASCII so the parser accepts them`() {
        assertEquals("123", sanitizeDecimalText("\uFF11\uFF12\uFF13"))       // three full-width digits
        assertEquals("12", sanitizeDecimalText("\uFF11" + "2"))             // full-width then ASCII
        assertEquals("12.5", sanitizeDecimalText("\uFF11\uFF12\uFF0E\uFF15")) // full-width decimal point
    }

    @Test
    fun `other Unicode digits are dropped, never converted`() {
        // Arabic-Indic digits are Unicode digits as well, and no keyboard this app targets produces them
        assertEquals("", sanitizeDecimalText("\u0661\u0662\u0663"))         // Arabic-Indic digits
    }

    @Test
    fun `separators and letters are dropped`() {
        assertEquals("1234", sanitizeDecimalText("1,234"))
        assertEquals("1234", sanitizeDecimalText("1\uFF0C234"))             // full-width comma
        assertEquals("12.56", sanitizeDecimalText("12.5a6"))
        assertEquals("15", sanitizeDecimalText(" 1 5 "))
        assertEquals(".5", sanitizeDecimalText("abc.5"))
    }

    @Test
    fun `only the first decimal point survives`() {
        assertEquals("1.23", sanitizeDecimalText("1.2.3"))
        assertEquals(".12", sanitizeDecimalText("..1.2"))
        // A full-width point followed by an ASCII one is the same collision
        assertEquals("1.2", sanitizeDecimalText("1\uFF0E.2"))
    }

    @Test
    fun `empty input stays empty`() {
        assertEquals("", sanitizeDecimalText(""))
        assertEquals("", sanitizeDecimalText("abc"))
    }
}
