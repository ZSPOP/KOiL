package com.llpop.koil.data.ocr

import kotlin.math.abs
import kotlin.math.max

/**
 * Proves the three price figures on a fuel ticket before any of them reaches a form field.
 *
 * Every ticket prints a litre price, a volume and an amount that satisfy `price * volume = amount`.
 * That relation is arithmetic, so it holds no matter what the recognizer did with the words around
 * the numbers. Reading the labels instead failed in practice: a bare "7.85" under a unit-price
 * heading carries no unit, no slash and no label at all once one character is dropped, and was
 * taken for a 7.85 litre fill; a product row plus its price became the fuel cost and outranked the
 * amount actually printed.
 *
 * The verifier answers exactly one question: does this ticket contain a unique, plausible triple
 * that multiplies out? When it does, the triple decides every role by itself. When it does not,
 * nothing is filled in — an empty field the user has to fill is recoverable, a wrong number that
 * looks like money is not.
 */
object ReceiptVerifier {

    /** The three figures, after the ticket itself proved which is which. */
    data class Verified(
        val unitPrice: Double,
        val volume: Double,
        val amount: Double,
    ) {
        /** The arithmetic shown next to the value, so the user can check it without trusting us. */
        fun evidence(): String = "${format(unitPrice)} x ${format(volume)} = ${format(amount)}"

        /** True for a figure this proof already assigned to the price or the volume. */
        fun isProvenCell(value: Double): Boolean =
            kotlin.math.abs(value - unitPrice) < 0.005 || kotlin.math.abs(value - volume) < 0.005
    }

    /**
     * Plausible ranges for a fuel purchase. They are deliberately loose — a ticket from a remote
     * station still has to pass — but wide enough to reject the figures that are not part of a
     * price triple at all: a date fragment, an odometer reading, a receipt serial.
     */
    private const val PRICE_MIN = 3.0
    private const val PRICE_MAX = 15.0
    private const val VOLUME_MIN = 5.0
    private const val VOLUME_MAX = 200.0
    private const val AMOUNT_MIN = 20.0
    private const val AMOUNT_MAX = 2000.0

    private const val ABS_TOLERANCE = 0.05
    private const val REL_TOLERANCE = 0.002

    /**
     * A figure that can take part in the multiplication always carries a decimal point: a litre
     * price and a volume are written with one or two decimals, and so is the amount. The integers
     * on the same ticket — the odometer, the serial, the grade — are therefore out of the running
     * without any label ever being consulted.
     */
    private val decimalToken = Regex("(?<![0-9.,])([0-9]{1,4}[.,][0-9]{1,2})(?![0-9])")

    /** Dates and times share the columns with money and must not enter the multiplication. */
    private val dateToken = Regex("(20[0-9]{2}[-/.][0-9]{1,2}[-/.][0-9]{1,2})")
    private val clockToken = Regex("[0-9]{1,2}:[0-9]{2}(?::[0-9]{2})?")

    fun verify(lines: List<String>): Verified? {
        val numbers = decimalValues(lines)
        if (numbers.size < 3) return null

        val found = LinkedHashSet<Verified>()
        numbers.forEach { first ->
            numbers.forEach { second ->
                if (first == second) return@forEach
                if (first !in PRICE_MIN..PRICE_MAX) return@forEach
                if (second !in VOLUME_MIN..VOLUME_MAX) return@forEach
                val product = first * second
                if (product !in AMOUNT_MIN..AMOUNT_MAX) return@forEach
                val match = numbers.firstOrNull { third ->
                    third != first && third != second && agrees(third, product)
                } ?: return@forEach
                found.add(Verified(unitPrice = first, volume = second, amount = match))
            }
        }

        // Two different triples mean the ticket did not prove anything; guessing one of them would
        // reintroduce exactly the "looks about right" failure this class exists to prevent.
        return found.singleOrNull()
    }

    private fun agrees(candidate: Double, product: Double): Boolean =
        abs(candidate - product) <= max(ABS_TOLERANCE, product * REL_TOLERANCE)

    private fun decimalValues(lines: List<String>): List<Double> {
        val values = LinkedHashSet<Double>()
        lines.forEach { line ->
            val stripped = clockToken.replace(dateToken.replace(line, " "), " ")
            decimalToken.findAll(stripped).forEach { match ->
                val value = match.groupValues[1].replace(",", ".").toDoubleOrNull()
                if (value != null && value.isFinite()) values.add(value)
            }
        }
        return values.toList()
    }

    private fun format(value: Double): String =
        java.lang.String.format(java.util.Locale.ROOT, "%.2f", value)
}
