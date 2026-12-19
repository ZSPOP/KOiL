package com.llpop.koil.data.sync

import com.llpop.koil.data.settings.AppSettings

/**
 * The single basis for cloud sync's "effective configuration".
 *
 * The defaults for address / account / built-in app password are resolved only here and **never persisted**:
 * an empty store connects with the effective values computed here, and the UI shows the same basis.
 *
 * It is one object because the same basis used to be scattered across four places — the switch callback, the field initialisation,
 * the status check (which only looked at "is there a password in storage"), and `CloudSyncManager.isConfigured()`.
 * The result was that on a fresh install all three fields showed values while the status said "not fully configured", and users thought the defaults had been deleted.
 */
object SyncConfig {

    /** Built-in default account (same level as the default address and default app password; only "when it is used" is discussed, never the content) */
    const val DEFAULT_USERNAME = "Kay@LLPop.CoM"

    /** Built-in default app password (as above, its content is not part of the discussion) */
    const val DEFAULT_APP_PASSWORD = "aees8xuzs3dzsdz3"

    /** Built-in default directory, sharing its source with [AppSettings.DEFAULT_SYNC_URL] so the two never drift */
    const val DEFAULT_URL = AppSettings.DEFAULT_SYNC_URL

    /** Effective address: falls back to the default only when the store is empty (covers legacy data that stored an empty string) */
    fun effectiveUrl(stored: String): String = stored.ifBlank { DEFAULT_URL }

    /** Effective account: falls back to the default only when the store is empty */
    fun effectiveUsername(stored: String): String = effectiveUsername(stored, everSet = false)

    /**
     * Effective account with the "ever set" marker.
     *
     * @param everSet false → an empty store means the built-in account; true → an empty store means "the user cleared it",
     *   and it must stay empty (otherwise tapping clear wipes the box and the built-in account pops straight back in,
     *   which reads as "clear does nothing").
     */
    fun effectiveUsername(stored: String, everSet: Boolean): String =
        stored.ifBlank { if (everSet) "" else DEFAULT_USERNAME }

    /**
     * The effective app password.
     *
     * @param stored the decrypted value from storage (the caller passes empty when the ciphertext cannot be decrypted and treats it as unconfigured, bypassing the fallback here)
     * @param everSet whether a password was **ever set**: never set → the built-in default; set then cleared → empty,
     *   i.e. "the user deliberately disabled it", and the default password must not quietly reconnect.
     */
    fun effectivePassword(stored: String, everSet: Boolean): String =
        stored.ifBlank { if (everSet) "" else DEFAULT_APP_PASSWORD }

    /**
     * Configuration fingerprint: only after "this address / account / password" has really connected once is it considered verified.
     * A hash is stored rather than the plaintext — the verification marker must not keep another copy of the password.
     */
    fun fingerprint(url: String, username: String, password: String): String {
        val raw = "$url\n$username\n$password"
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** Whether all three are effective (the UI's "fully configured" and the switch callback share this single test) */
    fun isComplete(url: String, username: String, password: String): Boolean =
        url.isNotBlank() && username.isNotBlank() && password.isNotBlank()

    // ---- Persist guards: these three values may be computed by the fallback, but must never be written to storage as if "user-entered" ----

    fun isBuiltInUrl(value: String): Boolean = value.trim() == DEFAULT_URL

    fun isBuiltInUsername(value: String): Boolean = value.trim() == DEFAULT_USERNAME

    fun isBuiltInPassword(value: String): Boolean = value == DEFAULT_APP_PASSWORD
}
