package com.llpop.koil.util

/**
 * Runs [block] and deliberately ignores its failure.
 *
 * Why this exists instead of `runCatching`: the standard library call returns a `Result`, and a `Result` that nobody reads
 * makes the compiler warn on every single call site ("Unused return value of 'runCatching'") — thirty-odd of them across the
 * project, which buried the warnings that did matter. Silently discarding a `Result` also reads exactly like a forgotten
 * error-handling, while these sites are intentional: trimming a log, deleting a stale export row, publishing a shortcut.
 *
 * Difference from `runCatching` worth knowing: `Result` catches `Throwable`, this catches `Exception` only, so an `Error`
 * (OOM, StackOverflow) now surfaces instead of being swallowed. None of the call sites is a place where swallowing an `Error`
 * would leave the app healthier — they are all best-effort side effects whose failure the caller already has no reaction to.
 *
 * Use it only where the failure is genuinely uninteresting. Anything the user should hear about takes a real try/catch and
 * a log line, or returns a value the caller checks.
 */
internal inline fun bestEffort(block: () -> Unit) {
    try {
        block()
    } catch (e: Exception) {
        // Intentionally empty: see the KDoc. Not even a log line, because a log on a path taken every launch (widget refresh,
        // log trim) would itself become noise; the call sites that do want a trace wrap their own try/catch around this.
    }
}
