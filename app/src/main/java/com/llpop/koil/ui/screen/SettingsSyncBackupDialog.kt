package com.llpop.koil.ui.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import top.yukonga.miuix.kmp.basic.IconButton
import com.llpop.koil.ui.component.GlassDialogTextButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.ui.component.KOiLGlassDialog
import com.llpop.koil.ui.component.KOiLSpace
import com.llpop.koil.ui.screen.settings.SyncViewModel
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.ui.component.icons.KOiLIcons
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/**
 * "Restore from a local copy".
 *

 * A snapshot is saved automatically before overwriting the cloud, but if the user cannot find it in the app that copy only matters to developers.
 * Here it becomes a tappable row: time · record count, and tapping restores under "insert only, never delete locally".
 */
@Composable
internal fun LocalBackupDialog(viewModel: SyncViewModel) {
    val backups by viewModel.localBackups.collectAsStateWithLifecycle()
    if (backups.isEmpty()) return
    // Clearing wipes every fallback copy at once and cannot be undone: one more confirmation. A single deletion is not gated — a wrong delete
    // just means another copy before the next overwrite, not worth an extra tap.
    var confirmClear by remember { mutableStateOf(false) }
    KOiLGlassDialog(
        show = true,
        onDismissRequest = {
            if (confirmClear) confirmClear = false else viewModel.dismissLocalBackups()
        },
        title = if (confirmClear) {
            stringResource(R.string.koil_sync_backup_clear)
        } else {
            stringResource(R.string.koil_sync_backup_restore_title)
        },
    ) {
        if (confirmClear) {
            Column {
                Text(
                    text = stringResource(R.string.koil_sync_backup_clear_confirm_msg),
                    fontSize = KOiLType.Body,
                    lineHeight = KOiLLineHeight.LineEighteen,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                Spacer(Modifier.height(12.dp))
                // The Miuix dialog action row: dismissive Cancel left (default tier), the primary Clear right; equal width,
                // Row + spacedBy(GroupGap) + each weight(1f), with no custom colours stacked on. The Row must fillMaxWidth,
                // otherwise the weight children have no width to divide
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(KOiLSpace.GroupGap),
                ) {
                    GlassDialogTextButton(
                        text = stringResource(R.string.koil_common_cancel),
                        onClick = { confirmClear = false },
                        modifier = Modifier.weight(1f),
                    )
                    GlassDialogTextButton(
                        text = stringResource(R.string.koil_sync_backup_clear),
                        onClick = {
                            confirmClear = false
                            viewModel.clearLocalBackups()
                        },
                        modifier = Modifier.weight(1f),
                        role = GlassDialogButtonRole.Primary,
                    )
                }
            }
            return@KOiLGlassDialog
        }

        Column {
            Text(
                stringResource(R.string.koil_sync_backup_restore_hint),
                fontSize = KOiLType.BodySmall,
                lineHeight = KOiLLineHeight.LineSeventeen,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            Spacer(Modifier.height(4.dp))
            backups.forEach { b ->
                // Report "how many rows can be added" rather than the total: the copy holds the cloud's full contents before the overwrite,
                // most of which is usually already local, so tapping restore yields zero additions
                val canRestore = b.mergeable > 0
                val label = when {
                    b.recordCount < 0 -> stringResource(R.string.koil_sync_backup_restore_broken)
                    b.mergeable <= 0 -> stringResource(R.string.koil_sync_backup_merged, b.displayTime)
                    else -> pluralStringResource(
                        R.plurals.koil_sync_backup_mergeable_item, b.mergeable, b.displayTime, b.mergeable,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Restore is the main action and the whole row is tappable (the touch area fills the left side, with water-surface press feedback);
                    // the delete on the right uses the official GlassDialogButton's 36dp short version instead of the 50dp standard button height
                    Text(
                        text = label,
                        fontSize = KOiLType.Body,
                        color = if (canRestore) MiuixTheme.colorScheme.onBackground
                        else MiuixTheme.colorScheme.onBackgroundVariant,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = canRestore) { viewModel.restoreLocalBackup(b) }
                            .padding(vertical = 12.dp),
                    )
                    // A secondary action inside the row: official IconButton + the default icon size, no custom button height or padding
                    IconButton(onClick = { viewModel.deleteLocalBackup(b) }) {
                        Icon(
                            imageVector = KOiLIcons.Delete,
                            contentDescription = stringResource(R.string.koil_sync_backup_delete),
                            tint = MiuixTheme.colorScheme.onBackgroundVariant,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(KOiLSpace.GroupGap),
            ) {
                GlassDialogTextButton(
                    text = stringResource(R.string.koil_common_cancel),
                    onClick = { viewModel.dismissLocalBackups() },
                    modifier = Modifier.weight(1f),
                )
                GlassDialogTextButton(
                    text = stringResource(R.string.koil_sync_backup_clear),
                    onClick = { confirmClear = true },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Primary,
                )
            }
        }
    }
}

/** Cloud-sync status badge: connected (primary) / not configured (grey); the material is the data page's unified glass capsule for back entry. */
