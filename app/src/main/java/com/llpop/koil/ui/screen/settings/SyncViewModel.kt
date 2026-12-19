package com.llpop.koil.ui.screen.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.data.sync.CloudSyncManager
import com.llpop.koil.data.sync.CryptoHelper
import com.llpop.koil.data.sync.SyncConfig
import com.llpop.koil.data.sync.SyncDraftWriter
import com.llpop.koil.data.sync.SyncReconcile
import com.llpop.koil.data.sync.WebDavConflictException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The built-in default app password used to live in this file (the author's private account).
 * It has moved to [com.llpop.koil.data.sync.SyncConfig]: the default is only a fallback in the data layer and never written to disk,
 * and the UI, the switch and `CloudSyncManager` share one basis, avoiding another "shows a value but reports incomplete configuration".
 */

/** Cloud-sync config area state (the password is not echoed, only whether it is set and whether it is stored encrypted) */
data class SyncUiState(
    val enabled: Boolean = false,
    val url: String = AppSettings.DEFAULT_SYNC_URL,
    val username: String = "",
    val passwordSet: Boolean = false,
    val passwordEncrypted: Boolean = false,
    // Whether the password was **ever set**: only when never set may the built-in default be used; set and then cleared = the user actively disabled it.
    val passwordEverSet: Boolean = false,
    // Whether the account was **ever set**: false → an empty store shows the built-in account; true → empty means "cleared" and stays empty
    val usernameEverSet: Boolean = false,
    // The ciphertext exists but cannot be decrypted (Keystore master key lost after a device change / reinstall) — then isConfigured() is false,
    // push / restore are skipped silently, yet the switch still reads "on". The UI must say so, or the user thinks syncing is running.
    val passwordInvalid: Boolean = false,
    // The plain password (the Keystore ciphertext is decrypted once here). The field picks mask / plain by the "eye" state,
    // and needs the real characters to echo, otherwise opening the eye still shows nothing. It exists only in this device's memory StateFlow.
    val password: String = "",
    val lastStatus: String = "",          // the raw status (ok@time / fail:reason / empty)
    val busy: Boolean = false,
    // Cloud-sync config async-load completion flag (switches are not rendered before the first value, eliminating the "off→on" flash)
    val loaded: Boolean = false,
    // The three effective config values (with the default fallback) — display, status judgement and switch callbacks all use this one copy, no separate computations
    val effectiveUrl: String = AppSettings.DEFAULT_SYNC_URL,
    val effectiveUsername: String = "",
    /** All three valid and the ciphertext decryptable. "Configuration complete" and whether the switch is allowed hinge only on this */
    val configured: Boolean = false,
    /** This configuration really passed a "test connection"; any change to address / account / password invalidates it */
    val verified: Boolean = false,
) {
    /**
     * The "effective password draft" shared by the UI and the input field: echoed if stored, the built-in default if never set,
     * empty if set and then cleared (the user actively disabled it). The basis is supplied by [SyncConfig] alone.
     *
     * When the ciphertext cannot be decrypted it gives an empty string rather than the default password: the status row already says "password cannot be decrypted",
     * and prefilling the default would make the user think that is the password and write the wrong one back.
     */
    val effectivePasswordDraft: String
        get() = if (passwordInvalid) "" else SyncConfig.effectivePassword(password, passwordEverSet)
}

/** Restore preview (used by the UI confirmation dialog) */
data class SyncRestorePreview(
    val valid: Int,
    val duplicates: Int,
    val errors: Int,
    val total: Int,
    val skippedByTombstone: Int = 0,
    val managerResult: CloudSyncManager.RestoreResult? = null,
)

class SyncViewModel(
    private val settings: AppSettings,
    private val recordDao: KOiLRecordDao,
    private val manager: CloudSyncManager,
) : ViewModel() {

    private val _busy = MutableStateFlow(false)
    private val _restorePreview = MutableStateFlow<SyncRestorePreview?>(null)
    private val _reconcile = MutableStateFlow<CloudSyncManager.ReconcilePreview?>(null)
    private val _reconcileCorrupt = MutableStateFlow<CloudSyncManager.ReconcileProbe.Corrupt?>(null)
    private val _localBackups = MutableStateFlow<List<CloudSyncManager.LocalBackup>>(emptyList())
    private val _backupCount = MutableStateFlow(0)
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    val restorePreview: StateFlow<SyncRestorePreview?> = _restorePreview.asStateFlow()

    /** Data of the first-pairing reconciliation panel (shown when non-empty) */
    val reconcile: StateFlow<CloudSyncManager.ReconcilePreview?> = _reconcile.asStateFlow()

    /** Confirmation entry when the cloud snapshot cannot be read (shown when non-empty) */
    val reconcileCorrupt: StateFlow<CloudSyncManager.ReconcileProbe.Corrupt?> =
        _reconcileCorrupt.asStateFlow()

    /** The list of the "restore from copy" panel (shown when non-empty) */
    val localBackups: StateFlow<List<CloudSyncManager.LocalBackup>> = _localBackups.asStateFlow()

    /** Number of local copies: the entry shows only when > 0, sparing a panel that is always empty */
    val backupCount: StateFlow<Int> = _backupCount.asStateFlow()

    init {
        // The switch is a remembered state, not a live one: leave it on and every push after a credential change fails forever
        // in the background while the UI keeps claiming "syncing". A credentials rejection (401/403) is not a network blip —
        // it will never get better on its own, so switch sync off and say why. Transient failures (network / server 5xx) are left alone.
        viewModelScope.launch {
            settings.syncLastStatus.collect { status ->
                if (status.startsWith("fail:webdav:auth_denied") && settings.syncEnabled.first()) {
                    settings.setSyncEnabled(false)
                    _message.value = "sync_auth_disabled"
                }
            }
        }
    }

    /** The decrypted password + whether it cannot be decrypted (Keystore master key lost) */
    private data class PasswordInfo(val plain: String, val broken: Boolean)

    /**
     * Whether the ciphertext can be decrypted. Keystore decryption involves Cipher initialisation (with IPC cost),
     * so it goes on Default and is computed once per change of the "ciphertext / encrypted flag" — it must not sit in the combine used for composition,
     * or every toggle flutter such as busy would trigger a password decryption.
     * It also brings the plain text out for the field to echo, and decryption still happens only once.
     */
    private val passwordInfoFlow: Flow<PasswordInfo> = combine(
        settings.syncAppPassword,
        settings.syncPasswordEncrypted,
    ) { stored, encrypted ->
        when {
            stored.isBlank() -> PasswordInfo("", false)
            // Plain-text fallback storage (the degraded path when Keystore is unavailable)
            !encrypted -> PasswordInfo(stored, false)
            else -> {
                val plain = CryptoHelper.decrypt(stored).orEmpty()
                PasswordInfo(plain, plain.isBlank())
            }
        }
    }.flowOn(Dispatchers.Default)

    val uiState: StateFlow<SyncUiState> = combine<Any, SyncUiState>(
        settings.syncEnabled,
        settings.syncUrl,
        settings.syncUsername,
        settings.syncAppPassword,
        settings.syncPasswordEncrypted,
        settings.syncLastStatus,
        _busy,
        passwordInfoFlow,
        settings.syncPasswordEverSet,
        settings.syncVerifiedFingerprint,
        settings.syncUsernameEverSet,
    ) { args ->
        val stored = args[3] as String
        val pwd = args[7] as PasswordInfo
        val everSet = args[8] as Boolean
        val userEverSet = args[10] as Boolean
        val effUrl = SyncConfig.effectiveUrl(args[1] as String)
        val effUser = SyncConfig.effectiveUsername(args[2] as String, userEverSet)
        // When the ciphertext cannot be decrypted, no default fallback is given: that is "the password is broken", not "never set"
        val effPwd = if (pwd.broken) "" else SyncConfig.effectivePassword(pwd.plain, everSet)
        SyncUiState(
            enabled = args[0] as Boolean,
            url = args[1] as String,
            username = args[2] as String,
            passwordSet = stored.isNotBlank(),
            passwordEncrypted = args[4] as Boolean,
            passwordEverSet = everSet,
            usernameEverSet = userEverSet,
            passwordInvalid = pwd.broken,
            password = pwd.plain,
            lastStatus = args[5] as String,
            busy = args[6] as Boolean,
            loaded = true,
            effectiveUrl = effUrl,
            effectiveUsername = effUser,
            configured = SyncConfig.isComplete(effUrl, effUser, effPwd),
            verified = SyncConfig.isComplete(effUrl, effUser, effPwd) &&
                (args[9] as String).let { fp ->
                    fp.isNotEmpty() && fp == SyncConfig.fingerprint(effUrl, effUser, effPwd)
                },
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, SyncUiState())

    /**
     * Tapping the switch while unconfigured: say clearly what is missing.
     * A switch that lights up and then nothing happens (the "silence" the old version kept getting reported for) is worse than an outright refusal,
     * so the switch bounces back with a hint; the reason is that the status row lives in the panel, and while unconfigured the panel does not even expand.
     */
    fun notifyNotConfigured() {
        _message.value = "not_configured"
    }

    /**
     * Toggle the switch. Turning on = sync now: an empty library restores automatically / a non-empty one pushes at once.
     *
     * No longer accepting address / account / password drafts: the effective config is backed uniformly by [SyncConfig] in the data layer, and **defaults are never written to disk**.
     * It used to take the three fallbacks and write them to storage, which is exactly where "connects without filling anything in, yet the UI says the config is incomplete" came from.
     */
    fun setEnabled(on: Boolean) {
        // Reserved on entry: only checking _busy without setting it first lets repeated taps run two rounds concurrently
        if (!_busy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                settings.setSyncEnabled(on)
                if (!on) return@launch
                runAfterEnable()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _message.value = "backup_failed"
            } finally {
                _busy.value = false
            }
        }
    }

    /**
     * Follow-up actions after the switch is turned on: an empty library pulls a preview, the first pairing reconciles first, an already paired one pushes directly.
     * It is a suspend method because "save and test connection" must go through the same set after success —
     * otherwise the user fills in the password, it connects, but the switch is still off and one more manual toggle is needed.
     */
    private suspend fun runAfterEnable() {
        if (!manager.isConfigured()) return
        if (recordDao.count() == 0) {
            // New device / empty library: pull the cloud preview → confirmation dialog (no direct write to the library)
            loadRestorePreview()
            return
        }
        // Non-empty library: the first pairing reconciles first, and the data moves only after the user chooses.
        // The old implementation pushed straight away here, silently swallowing records that exist only in the cloud, with the user entirely unaware.
        if (!settings.syncEverConfigured.first()) {
            when (val probe = manager.probeReconcile()) {
                // No snapshot in the cloud yet = nothing to reconcile, and showing the full panel is just an extra step
                CloudSyncManager.ReconcileProbe.NoCloud -> {
                    _message.value = "first_upload:${recordDao.count()}"
                    manager.pushNow(force = true)
                }
                is CloudSyncManager.ReconcileProbe.Ready -> {
                    _reconcile.value = probe.preview
                }
                // The file is there but unreadable: write not a single character, leave it to the user to decide whether to overwrite
                is CloudSyncManager.ReconcileProbe.Corrupt -> {
                    _reconcileCorrupt.value = probe
                }
            }
        } else {
            // Already paired: the usual push. If the last one was corrupt, reprobeCorruptIfNeeded probes first —
            // unreadable means the panel is raised (otherwise "turn it off and on again" never returns to the manual entry),
            // and when the cloud has been made readable again or deleted by another device it pushes directly, without raising an empty panel.
            val corrupt = manager.reprobeCorruptIfNeeded()
            if (corrupt != null) {
                _reconcileCorrupt.value = corrupt
                _message.value = "backup_corrupt"
            } else {
                manager.pushNow(force = true)
            }
        }
    }

    /** Close the reconciliation panel (user cancel = do nothing, zero change to cloud and database) */
    fun dismissReconcile() {
        _reconcile.value = null
    }

    /** Execute after the user picks an option; then close the panel and give the result */
    fun confirmReconcile(mode: SyncReconcile.Mode) {
        val preview = _reconcile.value ?: return
        if (!_busy.compareAndSet(false, true)) return
        var reopened = false
        viewModelScope.launch {
            try {
                val ok = manager.applyReconcile(preview, mode)
                if (ok) refreshBackupCount()
                _message.value = if (ok) "reconcile_done" else "reconcile_failed"
            } catch (e: CancellationException) {
                throw e
            } catch (_: WebDavConflictException) {
                // The panel may stay open a long time, during which another device pushed: the account and network are fine, what is missing is "reconcile once more".
                // Only failure-free work is allowed in the catch block — the re-run itself sends another GET, and the causes of 412
                // (another device writing, a jittery network) are exactly what can make that GET fail too. Unwrapped, it would
                // propagate from viewModelScope as an uncaught exception, and the user would see "tapped merge, the app blinked and vanished".
                // Also: assign once after the re-run has a result. Sending "reconciled again" first and correcting later makes the user see two
                // contradictory toasts in a row (the consumer is a LaunchedEffect that consumes immediately).
                val reprobe = try {
                    manager.probeReconcile()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null      // when the re-run fails keep only the hint, do not reopen the panel
                }
                _message.value = when {
                    reprobe == null -> "reconcile_stale_retry"      // did not reconcile
                    reprobe is CloudSyncManager.ReconcileProbe.NoCloud -> "reconcile_stale_gone"
                    else -> "reconcile_stale"                        // reconciled
                }
                if (reprobe != null) {
                    _reconcile.value = (reprobe as? CloudSyncManager.ReconcileProbe.Ready)?.preview
                    _reconcileCorrupt.value = reprobe as? CloudSyncManager.ReconcileProbe.Corrupt
                    // Keep the panel only when a new preview was really obtained; a failed re-run closes it — keeping the old numbers misleads more than closing
                    if (reprobe is CloudSyncManager.ReconcileProbe.Ready) reopened = true
                }
            } catch (_: Exception) {
                _message.value = "reconcile_failed"
            } finally {
                _busy.value = false
                // On a successful re-run keep the new panel: the text says "reconciled again", and closing the panel would make that sentence a lie
                if (!reopened) _reconcile.value = null
            }
        }
    }

    /** The user abandons overwriting the unreadable cloud snapshot: do nothing */
    fun dismissReconcileCorrupt() {
        _reconcileCorrupt.value = null
    }

    /** The user insists on overwriting: keep a copy first, then push */
    fun confirmReconcileCorrupt() {
        val corrupt = _reconcileCorrupt.value ?: return
        if (!_busy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val ok = manager.forceOverwriteCorrupt(corrupt.raw)
                _message.value = if (ok) "reconcile_done" else "reconcile_failed"
                // On failure keep the panel: a retry should not require turning the switch off and on again
                if (ok) {
                    _reconcileCorrupt.value = null
                    // This one also produces a copy (forceOverwriteCorrupt's first statement is backupBeforeOverwrite)
                    refreshBackupCount()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _message.value = "reconcile_failed"
            } finally {
                _busy.value = false
            }
        }
    }

    /** Refresh the copy count (called once when entering the settings page) */
    fun refreshBackupCount() {
        viewModelScope.launch {
            _backupCount.value = manager.listLocalBackups().size
        }
    }

    /** Open the "restore from copy" list */
    fun loadLocalBackups() {
        viewModelScope.launch {
            val list = manager.listLocalBackups()
            _backupCount.value = list.size
            _localBackups.value = list
        }
    }

    fun dismissLocalBackups() {
        _localBackups.value = emptyList()
    }

    /** Delete a single copy: recompute the list and entry count at once, leaving no "deleted but the number stays" intermediate state */
    fun deleteLocalBackup(backup: CloudSyncManager.LocalBackup) {
        viewModelScope.launch {
            manager.deleteLocalBackup(backup)
            refreshLocalBackupList()
        }
    }

    fun clearLocalBackups() {
        viewModelScope.launch {
            manager.clearLocalBackups()
            _localBackups.value = emptyList()
            _backupCount.value = 0
        }
    }

    private suspend fun refreshLocalBackupList() {
        val list = manager.listLocalBackups()
        _localBackups.value = list
        _backupCount.value = list.size
    }

    /** Restore from a copy (insert only, never delete local rows) */
    fun restoreLocalBackup(backup: CloudSyncManager.LocalBackup) {
        if (!_busy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val inserted = manager.restoreFromLocalBackup(backup)
                _backupCount.value = manager.listLocalBackups().size
                _message.value = when {
                    inserted < 0 -> "local_backup_broken"
                    inserted == 0 -> "restore_none"
                    else -> "restore_done:$inserted"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _message.value = "restore_failed"
            } finally {
                _busy.value = false
                _localBackups.value = emptyList()
            }
        }
    }

    /** Back up now (a manual forced push, bypassing the 30 s rate gate). The draft parameter is written first (suspending) before pushing */
    fun backupNow(
        urlDraft: String? = null,
        usernameDraft: String? = null,
        passwordDraft: String? = null,
    ) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            try {
                persistDrafts(urlDraft, usernameDraft, passwordDraft)
                val ok = manager.pushNow(force = true)
                // Get the result before speaking: the text says "a panel is below" and there must really be a panel.
                // Sending backup_corrupt before probing means that sentence becomes a lie whenever the probe is empty or finds nothing.
                val corrupt = if (!ok) manager.reprobeCorruptIfNeeded() else null
                // When the cloud is unreadable the account and network are fine, so "check the account and network" must not pop —
                // that would undercut the status row on the same second
                _message.value = when {
                    corrupt != null -> "backup_corrupt"
                    ok -> "backup_done"
                    else -> "backup_failed"
                }
                corrupt?.let { _reconcileCorrupt.value = it }
            } catch (e: Exception) {
                _message.value = "backup_failed"
            } finally {
                _busy.value = false
            }
        }
    }

    /** Restore from the cloud: fetch the preview first (commit after the dialog confirms). The draft parameter is written first */
    fun restoreNow(
        urlDraft: String? = null,
        usernameDraft: String? = null,
        passwordDraft: String? = null,
    ) {
        if (!_busy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                persistDrafts(urlDraft, usernameDraft, passwordDraft)
                loadRestorePreview()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _message.value = "restore_failed"
            } finally {
                _busy.value = false
            }
        }
    }

    /** Fetch the cloud snapshot and raise the confirmation dialog. No busy gate — the caller (restoreNow / setEnabled) already reserved */
    private suspend fun loadRestorePreview() {
        val result = manager.restorePreview()
        if (result == null) {
            _message.value = "restore_no_cloud"
            return
        }
        // An unreadable cloud snapshot restores nothing: better to skip this restore than to insert deleted records back
        if (result.broken) {
            _message.value = "restore_corrupt"
            return
        }
        _restorePreview.value = SyncRestorePreview(
            valid = result.valid.size,
            duplicates = result.duplicates,
            errors = result.errors,
            total = result.cloudRecordCount,
            skippedByTombstone = result.skippedByTombstone,
            managerResult = result,
        )
    }

    /**
     * Save the config and test the connection: write the draft (suspending) → PROPFIND verification.
     *
     * Two deliberate choices:
     * 1. The test uses **the draft value in hand**, no read-back — the write is asynchronous and a read-back may get the old snapshot.
     * 2. Once connected, turn the switch on and run one sync. The user's intent in tapping this button is "start syncing with this configuration";
     *    otherwise it connects with the switch still off, and one more toggle is needed to count.
     */
    /**
     * Record "this configuration has been verified": the fingerprint comes from the settings layer's effective values (the draft is on disk by now).
     * Any change to address / account / password makes the fingerprint mismatch and the badge silently returns to unverified,
     */
    private suspend fun markVerified() {
        val fp = SyncConfig.fingerprint(
            SyncConfig.effectiveUrl(settings.syncUrl.first()),
            SyncConfig.effectiveUsername(settings.syncUsername.first()),
            manager.getAppPassword(),
        )
        settings.setSyncVerifiedFingerprint(fp)
    }

    /**
     * "Verify then open": if the last connection was unusable when the switch is tapped, test once and only open on success.
     *
     * Difference from [saveAndTest]: nothing is persisted here — the fields only reach disk through "save and test", never on blur —
     * and a failure does not change the switch state: a controlled switch bounces back naturally, with the user still off.
     */
    fun testAndEnable() {
        if (!_busy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val outcome = manager.testConnectionOutcome()
                if (outcome.ok) {
                    markVerified()
                    settings.setSyncEnabled(true)
                    _message.value = "config_saved"
                    runAfterEnable()
                } else if (outcome.authDenied) {
                    // The credentials were refused: the switch must not light up, and saying so is better than "test failed"
                    _message.value = "sync_auth_disabled"
                } else {
                    _message.value = "config_test_failed"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _message.value = "config_test_failed"
            } finally {
                _busy.value = false
            }
        }
    }

    fun saveAndTest(
        urlDraft: String? = null,
        usernameDraft: String? = null,
        passwordDraft: String? = null,
    ) {
        if (!_busy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                persistDrafts(urlDraft, usernameDraft, passwordDraft)
                // A submitted empty account or password means "cleared". With nothing to authenticate there is nothing to test,
                // and the switch must not stay lit: it would sit "on" with an incomplete configuration.
                if ((usernameDraft != null && usernameDraft.isBlank()) || (passwordDraft != null && passwordDraft.isBlank())) {
                    settings.setSyncEnabled(false)
                    _message.value = "config_saved"
                    return@launch
                }
                val outcome = manager.testConnectionOutcome(
                    urlOverride = urlDraft?.takeIf { it.isNotBlank() },
                    usernameOverride = usernameDraft?.takeIf { it.isNotBlank() },
                    passwordOverride = passwordDraft?.takeIf { it.isNotBlank() },
                )
                if (outcome.ok) {
                    // Write and report success only: the user turns the sync switch on themselves, the test does not do it for them
                    markVerified()
                    _message.value = "config_saved"
                } else if (outcome.authDenied) {
                    // Saved credentials the server refuses: keeping the switch on would leave the app claiming it syncs
                    // while every push fails in the background. Switch it off and say why.
                    settings.setSyncEnabled(false)
                    _message.value = "sync_auth_disabled"
                } else {
                    _message.value = "config_test_failed"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _message.value = "config_test_failed"
            } finally {
                _busy.value = false
            }
        }
    }

    /**
     * Draft write: only the **user's real input**, defaults are never written.
     * The implementation lives in [com.llpop.koil.data.sync.SyncDraftWriter]: that branch can be tested against a real AppSettings,
     * without constructing a whole ViewModel just to test one write rule.
     */
    internal suspend fun persistDrafts(
        urlDraft: String?,
        usernameDraft: String?,
        passwordDraft: String?,
    ) {
        SyncDraftWriter.persist(settings, urlDraft, usernameDraft, passwordDraft)
    }

    /** Confirm restore: insert valid + apply settings. With a re-entry gate — repeated taps would insert concurrently (idempotent but duplicated toasts and network) */
    fun confirmRestore() {
        val preview = _restorePreview.value ?: return
        val result = preview.managerResult ?: return
        if (!_busy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val inserted = manager.restoreCommit(result)
                // Carrying the real insert count (computed but unused, the toast always says just "restored").
                // inserted=0 (nothing new in the cloud: consistent / all covered by tombstones / all invalid) sends restore_none instead,
                // rather than showing the self-contradictory "restored 0 records"
                _message.value = if (inserted > 0) "restore_done:$inserted" else "restore_none"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _message.value = "restore_failed"
            } finally {
                _restorePreview.value = null
                _busy.value = false
            }
        }
    }

    fun dismissRestorePreview() {
        _restorePreview.value = null
    }

    fun consumeMessage() {
        _message.value = null
    }
}
