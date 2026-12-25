package com.llpop.koil.ui.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PayableFillSuggestionTest {

    @Test
    fun blankPaidWithPositivePayableReturnsPayableText() {
        assertEquals("294.99", payableFillSuggestion("", "294.99"))
        assertEquals("294.99", payableFillSuggestion("   ", "294.99"))
        assertEquals("294.9876", payableFillSuggestion("", "294.9876"))
    }

    @Test
    fun existingPaidAmountSuppressesSuggestion() {
        assertNull(payableFillSuggestion("294.99", "294.99"))
        assertNull(payableFillSuggestion("0", "294.99"))
    }

    @Test
    fun missingOrInvalidPayableSuppressesSuggestion() {
        listOf("", "abc", "0", "-0.01", "NaN", "Infinity").forEach { payable ->
            assertNull("payable=$payable should not produce a fill suggestion", payableFillSuggestion("", payable))
        }
    }
}
