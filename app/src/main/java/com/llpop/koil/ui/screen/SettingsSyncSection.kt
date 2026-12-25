package com.llpop.koil.ui.screen

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextOverflow
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.key
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.ui.component.KOiLGlassCapsule
import com.llpop.koil.ui.component.KOiLGlassDialog
import com.llpop.koil.ui.component.KOiLSpace
import com.llpop.koil.ui.screen.settings.SyncViewModel
import com.llpop.koil.ui.theme.KOiLColors
import org.koin.androidx.compose.koinViewModel
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.ui.component.icons.KOiLIcons

/**
 * Human wording for a `fail:` status detail.
 *
 * The data layer stores ASCII keys (`network`, `webdav:mkdir_denied:401`, ...), never a sentence: the status line is shared by
 * the settings page, and a Chinese sentence produced down there would surface on English and Traditional Chinese devices alike.
 */
@Composable
private fun syncFailureReason(reason: String): String = when {
    reason.startsWith("webdav:mkdir_denied:") ->
        stringResource(R.string.koil_sync_err_mkdir_denied, reason.substringAfterLast(':'))
    reason.startsWith("webdav:mkdir_failed:") ->
        stringResource(R.string.koil_sync_err_mkdir_failed, reason.substringAfterLast(':'))
    reason == "webdav:url_invalid" -> stringResource(R.string.koil_sync_err_url_invalid)
    reason == "webdav:url_no_host" -> stringResource(R.string.koil_sync_err_url_no_host)
    reason == "webdav:url_no_path" -> stringResource(R.string.koil_sync_err_url_no_path)
    // Credentials rejected (401/403) during an actual sync: the switch has been turned off for it, so say what happened
    reason.startsWith("webdav:auth_denied:") -> stringResource(R.string.koil_sync_err_auth_denied)
    reason == "network" -> stringResource(R.string.koil_sync_err_network)
    reason == "io" -> stringResource(R.string.koil_sync_err_io)
    // The pre-overwrite copy failed, so the overwrite itself was cancelled (the data is untouched, nothing was lost)
    reason == "backup" -> stringResource(R.string.koil_sync_err_backup)
    reason == "reconcile" -> stringResource(R.string.koil_sync_err_reconcile)
    reason == "not_backup" -> stringResource(R.string.koil_sync_err_not_backup)
    reason.startsWith("version:") ->
        stringResource(R.string.koil_sync_err_version, reason.substringAfter(':'))
    else -> stringResource(R.string.koil_sync_err_unknown)
}

/**
 * The cloud-sync card (Nutstore WebDAV: automatic private-data backup / restore) (split out in M-07).
 * Moved out of the SettingsScreen main function wholesale, behaviour unchanged; showDataIoDialog is lifted to page level to be shared by dialogs.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun SyncPanelBody() {
        val syncVm: SyncViewModel = koinViewModel()
        val syncUi by syncVm.uiState.collectAsStateWithLifecycle()

        // The status decision comes before the switch row: the badge hangs to the right of the "cloud sync" title, on the same line as the switch.
        // Only the data layer's computed configured (three valid settings) counts; the UI no longer assembles the decision itself.
        val configured = syncUi.configured
        val statusText = when {
            // When the password cannot be decrypted every other state is fake (lastStatus may still sit at the last successful backup)
            syncUi.passwordInvalid -> stringResource(R.string.koil_sync_status_password_invalid)
            !configured -> stringResource(R.string.koil_sync_status_not_configured)
            syncUi.busy -> stringResource(R.string.koil_sync_status_busy)
            syncUi.lastStatus.startsWith("restore@") ->
                stringResource(
                    R.string.koil_sync_status_restore,
                    syncUi.lastStatus.substringAfter("restore@"),
                )
            // A restore with inserted=0: state "nothing to restore" explicitly and do not share wording with a real restore
            syncUi.lastStatus.startsWith("restore-none@") ->
                stringResource(
                    R.string.koil_sync_status_restore_none,
                    syncUi.lastStatus.substringAfter("restore-none@"),
                )
            syncUi.lastStatus.startsWith("ok@") ->
                stringResource(R.string.koil_sync_status_ok, syncUi.lastStatus.substringAfter("ok@"))
            syncUi.lastStatus.startsWith("fail:") -> {
                // The data layer stores only keys; human wording is produced here (otherwise English / Traditional Chinese users would see a Chinese sentence)
                val reason = syncUi.lastStatus.substringAfter("fail:")
                if (reason == "conflict") {
                    stringResource(R.string.koil_sync_reconcile_stale)
                } else if (reason == "corrupt") {
                    // The cloud copy was written by another version: automatic push will not overwrite it, and the user decides in the reconcile panel
                    stringResource(R.string.koil_sync_status_corrupt)
                } else {
                    stringResource(R.string.koil_sync_status_fail, syncFailureReason(reason))
                }
            }
            else -> stringResource(R.string.koil_sync_status_never)
        }
        val healthy = configured && !syncUi.passwordInvalid
        val unhealthy = !healthy || syncUi.lastStatus.startsWith("fail:")
        Column(modifier = Modifier.padding(horizontal = KOiLSpace.CardInset, vertical = KOiLSpace.GroupGap)) {
                // -- Two common actions: the very pairing of "auto update / update now" above --
                // Left, "restore from cloud" = 14% primary tint + primary text (tappable, secondary, no longer a disabled-looking grey block);
                // right, "back up now" = the card's only solid primary + white text
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(KOiLColors.Primary.copy(alpha = 0.14f))
                            .clickable(enabled = !syncUi.busy) {
                                syncVm.restoreNow(
                                    syncUi.effectiveUrl,
                                    syncUi.effectiveUsername,
                                    syncUi.effectivePasswordDraft.takeIf { it.isNotBlank() },
                                )
                            }
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = KOiLIcons.Download,
                            contentDescription = null,
                            tint = KOiLColors.Primary,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.koil_sync_restore),
                            fontSize = KOiLType.Body,
                            fontWeight = FontWeight.Medium,
                            color = KOiLColors.Primary,
                            maxLines = 1,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(KOiLColors.Primary)
                            .clickable(enabled = !syncUi.busy) {
                                syncVm.backupNow(
                                    syncUi.effectiveUrl,
                                    syncUi.effectiveUsername,
                                    syncUi.effectivePasswordDraft.takeIf { it.isNotBlank() },
                                )
                            }
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = KOiLIcons.Upload,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.koil_sync_backup_now),
                            fontSize = KOiLType.Body,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                            maxLines = 1,
                        )
                    }
                }

                // Local copy count: shared by the status-row badge and the entry below
                val backupCount by syncVm.backupCount.collectAsStateWithLifecycle()

                Spacer(Modifier.height(10.dp))
                // -- Status row: time on the left, the local-backup badge right-aligned (where "manage" used to be) --
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = statusText,
                        fontSize = KOiLType.BodySmall,
                        color = if (unhealthy) KOiLColors.Warning
                        else MiuixTheme.colorScheme.onBackgroundVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    // Local backup: the same material as the "connected" badge (unified capsule base + primary text),
                    // and the badge itself is the entry, opening the copy list
                    if (backupCount > 0) {
                        Spacer(Modifier.width(8.dp))
                        KOiLGlassCapsule(
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                            onClick = { syncVm.loadLocalBackups() },
                        ) {
                            Text(
                                text = stringResource(R.string.koil_sync_backup_restore_entry, backupCount),
                                fontSize = KOiLType.BodySmall,
                                fontWeight = FontWeight.Medium,
                                color = KOiLColors.Primary,
                                maxLines = 1,
                            )
                        }
                    }
                }

            }

        // Cloud-sync result hints are consumed at the Route.Main scope (MainScreen), not here: this panel is only composed
        // while the switch is on, so a subscription inside it silently dropped every result raised while the switch was off —
        // including the "test connection" result from the WebDAV dialog, which stays reachable in that state.

        // First-pairing reconcile panel (PR ②): shown when the cloud already has a snapshot and the local side is not empty
        SyncReconcileDialog(syncVm)
        // Restore entry for the pre-overwrite copy (rendered only when a copy exists)
        LocalBackupDialog(syncVm)
        LaunchedEffect(Unit) { syncVm.refreshBackupCount() }

        // Cloud-sync restore confirmation dialog (previews valid/dup/errors; local data is not deleted on confirm)
        val syncRestorePreview by syncVm.restorePreview.collectAsStateWithLifecycle()
        syncRestorePreview?.let { preview ->
            KOiLGlassDialog(
                show = true,
                onDismissRequest = syncVm::dismissRestorePreview,
                title = stringResource(R.string.koil_sync_restore_confirm_title),
            ) {
                Column {
                    Text(
                        text = pluralStringResource(
                            R.plurals.koil_sync_restore_confirm_msg,
                            preview.total,
                            preview.total, preview.valid, preview.duplicates, preview.errors,
                        ),
                        fontSize = KOiLType.Body,
                        lineHeight = KOiLLineHeight.LineEighteen,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                    if (preview.skippedByTombstone > 0) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = pluralStringResource(
                                R.plurals.koil_sync_restore_skipped_tombstone,
                                preview.skippedByTombstone,
                                preview.skippedByTombstone,
                            ),
                            fontSize = KOiLType.Body,
                            lineHeight = KOiLLineHeight.LineEighteen,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(modifier = Modifier.fillMaxWidth()) {
                        GlassDialogButton(
                            onClick = syncVm::dismissRestorePreview,
                            modifier = Modifier.weight(1f),
                            role = GlassDialogButtonRole.Normal,
                        ) {
                            Text(
                                text = stringResource(R.string.koil_common_cancel),
                                style = MiuixTheme.textStyles.button,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        GlassDialogButton(
                            onClick = syncVm::confirmRestore,
                            modifier = Modifier.weight(1f),
                            role = GlassDialogButtonRole.Normal,
                        ) {
                            Text(
                                text = stringResource(R.string.koil_sync_restore_confirm, preview.valid),
                                style = MiuixTheme.textStyles.button,
                            )
                        }
                    }
                }
    }
    }
}

@Composable
internal fun SyncStatusBadge(healthy: Boolean, configured: Boolean = true) {
    // The base colour no longer comes from here (the unified capsule base: neutral over light glass, falling back to #EEEEEE with glass off);
    // state is carried by text colour: verified takes primary; configured but unverified, or not fully configured, takes neutral grey.
    // Display only: onClick is null, with no press feedback.
    val badgeColor = if (healthy) KOiLColors.Primary
    else MiuixTheme.colorScheme.onBackgroundVariant
    KOiLGlassCapsule(
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = when {
                healthy -> stringResource(R.string.koil_sync_badge_on)
                configured -> stringResource(R.string.koil_sync_badge_unverified)
                else -> stringResource(R.string.koil_sync_badge_off)
            },
            fontSize = KOiLType.CaptionLarge,
            fontWeight = FontWeight.Medium,
            color = badgeColor,
        )
    }
}

/** Translates cloud-sync result notifications (backup_done / backup_failed / backup_corrupt / restore_corrupt / restore_no_cloud / restore_done[:N] / restore_none / restore_failed / config_saved / config_test_failed) */
@Composable
internal fun formatSyncNotice(key: String): String {
    // Supports the parameterised form "restore_done:12" (the number of rows really inserted after a restore)
    val base = key.substringBefore(':')
    val arg = key.substringAfter(':', "").toIntOrNull()
    return when (base) {
        "backup_done" -> stringResource(R.string.koil_sync_backup_done)
        "backup_failed" -> stringResource(R.string.koil_sync_backup_failed)
        // The cloud copy was written by another version: not a network problem, so do not send the user to check credentials
        "backup_corrupt" -> stringResource(R.string.koil_sync_backup_corrupt)
        "restore_no_cloud" -> stringResource(R.string.koil_sync_restore_no_cloud)
        "restore_done" ->
            if (arg != null) pluralStringResource(R.plurals.koil_sync_restore_done_count, arg, arg)
            else stringResource(R.string.koil_sync_restore_done)
        // A restore with inserted=0: the same basis as the settings status row, not falsely reported as "restored"
        "restore_none" -> stringResource(R.string.koil_sync_restore_none)
        "restore_failed" -> stringResource(R.string.koil_sync_restore_failed)
        // The cloud copy was written by another version: nothing was restored, so do not make the user think "the cloud is empty"
        "restore_corrupt" -> stringResource(R.string.koil_sync_restore_corrupt)
        "config_saved" -> stringResource(R.string.koil_sync_config_saved)
        "config_test_failed" -> stringResource(R.string.koil_sync_config_test_failed)
        // The credentials were rejected during a real sync and the switch was turned off for it
        "sync_auth_disabled" -> stringResource(R.string.koil_sync_msg_auth_disabled)
        // Tapping the switch when unconfigured: reuse the status row's sentence (the three-language wording already exists, no new entry)
        "not_configured" -> stringResource(R.string.koil_sync_status_not_configured)
        // First pairing with no snapshot in the cloud yet: no panel, just one hint and then upload directly
        "first_upload" ->
            pluralStringResource(R.plurals.koil_sync_first_upload, arg ?: 0, arg ?: 0)
        "reconcile_stale" -> stringResource(R.string.koil_sync_reconcile_stale)
        // A rerun that failed: cannot say "reconciled again"
        "reconcile_stale_retry" -> stringResource(R.string.koil_sync_reconcile_stale_retry)
        "reconcile_stale_gone" -> stringResource(R.string.koil_sync_reconcile_stale_gone)
        "local_backup_broken" -> stringResource(R.string.koil_local_backup_broken)
        "reconcile_done" -> stringResource(R.string.koil_sync_reconcile_done)
        "reconcile_failed" -> stringResource(R.string.koil_sync_reconcile_failed)
        else -> key
    }
}
