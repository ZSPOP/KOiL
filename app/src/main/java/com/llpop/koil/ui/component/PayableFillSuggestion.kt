package com.llpop.koil.ui.component

/**
 * Returns the payable text that can be copied into an empty paid field, or null when the paid value is already
 * present or payable is not a positive finite amount.
 */
fun payableFillSuggestion(actualAmount: String, payableAmount: String): String? {
    if (actualAmount.isNotBlank()) return null
    val payable = payableAmount.toDoubleOrNull()
        ?.takeIf { it.isFinite() && it > 0.0 }
        ?: return null
    return payableAmount
}
