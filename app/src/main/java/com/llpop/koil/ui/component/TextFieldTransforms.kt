package com.llpop.koil.ui.component

import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.forEachChange

/**
 * Password / key masking: replaces the whole run with same-length dots.
 *
 * The length is unchanged so cursor and selection mapping stay correct — a length change makes the cursor jump around.
 * Replaces the old `PasswordVisualTransformation()`; the state-based text API has no visualTransformation and
 * [OutputTransformation] takes it over.
 */
val KOiLPasswordMask: OutputTransformation = OutputTransformation {
    if (length > 0) replace(0, length, "•".repeat(length))
}

/**
 * Filtering for address / account style inputs that also recognises "the IME submitted Enter as a character".
 *
 * Only the fragment inserted by this edit is handled and the whole string is not reshuffled, so the cursor never jumps; pasting a chunk of whitespace has it stripped too.
 *
 * Why [onSubmitAttempt] too: on many IMEs the soft keyboard's Enter sends neither ImeAction nor KeyEvent
 * but submits a character directly (Chinese IMEs commonly add a space, English ones a newline). Both are stripped by this transformation,
 * so the screen shows "nothing happened when Enter was pressed". Since such fields should never contain whitespace,
 * "the submission contains whitespace" is equivalent to "the user pressed Enter" — the third jump signal.
 */
/**
 * Whether this edit is the IME delivering Enter as **content** rather than a real key event.
 *
 * A soft keyboard's Enter arrives as one whitespace character (a space on Chinese IMEs, a newline elsewhere); pasting a
 * blank chunk must not count. The old test — `cleaned.isEmpty() && inserted.isNotBlank()` — was self-contradictory:
 * in the whitespace field the two conditions are mutually exclusive (so Enter never jumped a field), while in the
 * numeric fields one illegal character made both true (so pasting `a` jumped a field). Ask the inserted text itself
 * instead, which means the same thing in all three transformations.
 */
internal fun isEnterSubmission(inserted: CharSequence): Boolean =
    inserted.length == 1 && inserted.first().isWhitespace()

fun KOiLNoWhitespaceInput(onSubmitAttempt: () -> Unit = {}): InputTransformation =
    InputTransformation {
        var submitAttempted = false
        changes.forEachChange { range, _ ->
            val inserted = asCharSequence().subSequence(range.min, range.max)
            if (inserted.any { it.isWhitespace() }) {
                val cleaned = inserted.filterNot { it.isWhitespace() }
                replace(range.min, range.max, cleaned.toString())
                // Only whitespace was submitted, or the submission carries a newline — treat as one Enter submission
                // Only single-character submissions count: pasting a wholly blank chunk must not count as Enter
                if (isEnterSubmission(inserted)) {
                    submitAttempted = true
                }
            }
        }
        if (submitAttempted) onSubmitAttempt()
    }

/**
 * One character as an ASCII digit, or null when it is not a digit this app can parse.
 *
 * Why not `Char.isDigit()`: it is true for Unicode digits too, while `String.toDoubleOrNull()` / `toIntOrNull()` /
 * `Double.toString()` round-trips only accept ASCII. The old filter therefore let a full-width digit in and the parse
 * returned null, which the user reads as "I typed a number and the app says it is invalid".
 *
 * Full-width digits (`U+FF10`..`U+FF19`, what a Chinese IME in full-width mode produces) are **converted, not dropped**: dropping
 * makes the keystrokes disappear while the user types, which is as confusing as a failed parse. Other Unicode digits
 * (Arabic-Indic, Devanagari …) are not produced by any keyboard this app targets and are dropped as before.
 */
private fun asciiDigit(c: Char): Char? = when (c) {
    in '0'..'9' -> c
    in '\uFF10'..'\uFF19' -> '0' + (c - '\uFF10')
    else -> null
}

/**
 * Digits with at most one decimal point, ASCII throughout — the rule behind [KOiLDecimalInput] and [KOiLDigitsOnlyInput].
 * A full-width decimal point (`U+FF0E`) counts as a decimal point too. Keeping this a plain function makes the exact rule
 * testable without a Compose host.
 */
internal fun sanitizeDecimalText(text: CharSequence): String {
    var seenDot = false
    return buildString(text.length) {
        for (c in text) {
            val digit = asciiDigit(c)
            when {
                digit != null -> append(digit)
                (c == '.' || c == '\uFF0E') && !seenDot -> {
                    seenDot = true
                    append('.')
                }
                // Anything else (extra decimal points, letters, separators, other Unicode digits) is dropped
            }
        }
    }
}

/**
 * Decimal amount input: keeps digits and at most one decimal point, in place of the filter that used to run inside
 * `onValueChange` (the state-based text API must filter through [InputTransformation] instead).
 */
fun KOiLDecimalInput(onSubmitAttempt: () -> Unit = {}): InputTransformation = InputTransformation {
    var submitAttempted = false
    changes.forEachChange { range, _ ->
        val inserted = asCharSequence().subSequence(range.min, range.max).toString()
        val cleaned = sanitizeDecimalText(inserted)
        if (cleaned != inserted) replace(range.min, range.max, cleaned)
        // Only whitespace was submitted, or the submission carries a newline — treat as one Enter (the same test as address / account fields)
        // Only single-character submissions count: pasting letters into an amount field must not jump fields
        if (isEnterSubmission(inserted)) {
            submitAttempted = true
        }
    }
    // At most one decimal point in the whole string: a second one normalizes the entire string (triggered only by bad input, never by normal typing)
    val full = asCharSequence().toString()
    if (full.count { it == '.' } > 1) {
        replace(0, length, sanitizeDecimalText(full))
    }
    if (submitAttempted) onSubmitAttempt()
}

/**
 * Digits-only input: used by the stepper's edit state, replacing `raw.filter { it.isDigit() }`.
 *
 * ASCII only for the same reason as [sanitizeDecimalText]: the value is read back with `toIntOrNull()`, which does not
 * accept Unicode digits. Full-width digits would otherwise pass the filter and then fail the parse.
 *
 * [onSubmitAttempt] works like [KOiLNoWhitespaceInput]: when the IME submits Enter as a character (here a space or newline),
 * the character is stripped, and this callback stands in for one "Enter submitted".
 */
fun KOiLDigitsOnlyInput(onSubmitAttempt: () -> Unit = {}): InputTransformation =
    InputTransformation {
        var submitAttempted = false
        changes.forEachChange { range, _ ->
            val inserted = asCharSequence().subSequence(range.min, range.max).toString()
            // Same ASCII rule as [sanitizeDecimalText]: the value is read back with toIntOrNull(), so a full-width
            // digit would pass a Char.isDigit() filter and then fail the parse. Here there is no decimal point to keep.
            val cleaned = inserted.mapNotNull { asciiDigit(it) }.joinToString(separator = "")
            if (cleaned != inserted) replace(range.min, range.max, cleaned)
            // As above: only single-character submissions count, pasting a non-numeric chunk must not jump
            if (isEnterSubmission(inserted)) {
                submitAttempted = true
            }
        }
        if (submitAttempted) onSubmitAttempt()
    }
