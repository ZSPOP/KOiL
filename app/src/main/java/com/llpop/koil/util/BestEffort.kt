package com.llpop.koil.util

import android.util.Log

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
 *
 * "Ignores" means no user-visible reaction and no rethrow -- not "leaves no trace": a failure still emits exactly one WARN
 * line. Silence used to be deliberate (a log on a path taken every launch would be noise), but it also meant that when a
 * shortcut stopped being published or an export row stopped being deleted, nothing anywhere recorded it.
 */
internal inline fun bestEffort(block: () -> Unit) {
    try {
        block()
    } catch (e: Exception) {
        // One WARN line per failure, never on the happy path: the old "no log at all" rule was protecting the routine
        // launch path from noise, but it also made an actual failure completely invisible (audit B1). A failure here is by
        // definition exceptional -- a shortcut that cannot be published, a stale export row that cannot be deleted -- and
        // without this line a bug report cannot even name which side effect broke.
        Log.w("BestEffort", "best-effort side effect failed: ${e.javaClass.simpleName}: ${e.message}")
    }
}
