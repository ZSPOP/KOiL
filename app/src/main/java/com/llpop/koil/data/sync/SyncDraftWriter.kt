package com.llpop.koil.data.sync

import com.llpop.koil.data.settings.AppSettings
import kotlinx.coroutines.flow.first

/**
 * Persists configuration drafts: **only real user input**, never the built-in defaults.
 *
 * Why a separate object: the three fields on screen show effective values (including the default fallback), so the draft variables naturally carry the defaults.
 * A single unconditional write path produces "fill nothing, tap save" → default address / account / password
 * all land in storage → `passwordSet=true`, indistinguishable from "the user really typed them" — the same bug as PR 1 through a different entrance.
 * As one object the tests can run the real [AppSettings] without building a whole ViewModel.
 */
object SyncDraftWriter {

    /**
     * @param urlDraft the address the user entered this round; null = the field was untouched this round (not written)
     * @param usernameDraft as above
     * @param passwordDraft the password the user submitted this round; null = untouched (not written), empty = cleared (written as empty + marked cleared)
     */
    suspend fun persist(
        settings: AppSettings,
        urlDraft: String?,
        usernameDraft: String?,
        passwordDraft: String?,
    ) {
        // On a built-in default hit an **empty string** is written instead of skipping: skipping would pull the draft back to the old stored value
        // and show the user "change it back to the default and it pops back on its own". Writing an empty string means "back to the default",
        // the read side already treats empty as the default fallback, and the default itself is never persisted.
        if (urlDraft != null) {
            settings.setSyncUrl(if (SyncConfig.isBuiltInUrl(urlDraft)) "" else urlDraft)
        }
        if (usernameDraft != null) {
            when {
                // Submitted empty = the user cleared the account ("clear" then save). Write the empty value **and** the marker:
                // an empty store without the marker means "fall back to the built-in account", so the cleared account would pop back in.
                usernameDraft.isBlank() -> {
                    settings.setSyncUsername("")
                    settings.setSyncUsernameEverSet(true)
                }
                // The built-in account is never written literally: it is stored as empty and the marker goes back to "never set",
                // so "type the built-in account and save" returns to the default state (and is not mistaken for a cleared account).
                SyncConfig.isBuiltInUsername(usernameDraft) -> {
                    settings.setSyncUsername("")
                    settings.setSyncUsernameEverSet(false)
                }
                else -> {
                    settings.setSyncUsername(usernameDraft)
                    settings.setSyncUsernameEverSet(true)
                }
            }
        }
        // The "a built-in default password is not persisted" guard needs one side effect let through first: after the user taps clear,
        // `everSet` is already true and the effective password basis is "set then cleared = empty", with no fallback to the default.
        // If they type the same password back in (very common: clearing is just a reset), the guard would silently drop the input,
        // ending in "typed a password, tapped save and test, got a wrong credentials error" while the same password through another entrance (blur autosave)
        // would be stored — one input, two outcomes.
        // So only "never set" (fresh install, the draft carries the default) skips; once set the value must really be written.
        val passwordIsBuiltIn = SyncConfig.isBuiltInPassword(passwordDraft.orEmpty())
        val passwordEverSet = settings.syncPasswordEverSet.first()
        if (passwordDraft != null && passwordDraft.isBlank()) {
            // Submitted empty = the user cleared it and then saved: really wipe the stored password (and mark it cleared, so the
            // built-in default does not quietly come back and turn "cleared" into "still connecting").
            settings.setSyncAppPassword("")
            settings.setSyncPasswordEncrypted(false)
            settings.setSyncPasswordEverSet(true)
        } else if (!passwordDraft.isNullOrBlank() && (!passwordIsBuiltIn || passwordEverSet)) {
            val encrypted = CryptoHelper.encrypt(passwordDraft)
            if (encrypted != null) {
                settings.setSyncAppPassword(encrypted)
                settings.setSyncPasswordEncrypted(true)
            } else {
                settings.setSyncAppPassword(passwordDraft)
                settings.setSyncPasswordEncrypted(false)
            }
            // A password written through "save and test" also counts as "set": otherwise a decryption failure after switching devices would silently fall back to the default password
            settings.setSyncPasswordEverSet(true)
        }
    }
}
