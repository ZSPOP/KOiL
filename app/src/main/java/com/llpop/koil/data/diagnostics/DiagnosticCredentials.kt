package com.llpop.koil.data.diagnostics

import com.llpop.koil.data.diagnostics.DiagnosticReport.CredentialState

/**
 * The rules that turn what is stored into the state the report prints.
 *
 * Kept pure and out of [DiagnosticCollector] on purpose: the collector needs a Context, Room and DataStore to run at
 * all, so a mapping rule living there could only ever be checked by reading a report off a phone. These four functions
 * are exactly where a "set / not set" boolean went wrong before -- it reported a cleared slot as filled and a brand-new
 * install as empty -- so they are the part that most needs to be pinned down by tests.
 *
 * Nothing here takes a password in plaintext or decrypts one: a stored secret is only ever compared with blank.
 */
object DiagnosticCredentials {

    /** WebDAV address. The settings flow already substitutes the default for a blank stored value, so equality is the rule */
    fun url(storedOrDefault: String, default: String): CredentialState =
        if (storedOrDefault == default) CredentialState.BuiltIn else CredentialState.Custom

    /**
     * WebDAV account.
     *
     * [stored] is the raw value, and [isBuiltIn] says whether it equals the built-in account. The `everSet` marker is
     * consulted only for the empty case: blank plus never set means the built-in account is in force, blank plus ever set
     * means the user cleared it and nothing is in force.
     */
    fun account(stored: String, everSet: Boolean, isBuiltIn: Boolean): CredentialState = when {
        stored.isNotBlank() && isBuiltIn -> CredentialState.BuiltIn
        stored.isNotBlank() -> CredentialState.Custom
        everSet -> CredentialState.Cleared
        else -> CredentialState.BuiltIn
    }

    /**
     * App password.
     *
     * The stored value may be ciphertext, and nothing in the report decrypts one, so it is never compared with the
     * built-in default: any non-blank value is the user's own.
     */
    fun password(stored: String, everSet: Boolean): CredentialState = when {
        stored.isNotBlank() -> CredentialState.Custom
        everSet -> CredentialState.Cleared
        else -> CredentialState.BuiltIn
    }

    /**
     * EIA API key.
     *
     * The settings flow falls back to the built-in key when nothing was stored, so a blank value means the user
     * deliberately emptied the box -- not that the built-in key is in force.
     */
    fun eiaKey(storedOrFallback: String, default: String): CredentialState = when {
        storedOrFallback.isBlank() -> CredentialState.Cleared
        storedOrFallback == default -> CredentialState.BuiltIn
        else -> CredentialState.Custom
    }
}
