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
 * 「从本地副本恢复」。
 *

 * 覆盖云端前会自动另存一份快照，但如果用户在应用里找不到它，那份副本就只对开发者有意义。
 * 这里把它变成可点的一行：时间 · 条数，点一下按「只插入、不删本地」的口径恢复。
 */
@Composable
internal fun LocalBackupDialog(viewModel: SyncViewModel) {
    val backups by viewModel.localBackups.collectAsStateWithLifecycle()
    if (backups.isEmpty()) return
    // 清空一次抹掉所有兜底副本且不可撤销：多一层确认。单份删除不拦——真删错了，
    // 下次覆盖前还会再存一份，不值得为它多一次点击。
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
                // 官方 GlassDialog 的按钮行口径：Row + spacedBy(GroupGap) + 各 weight(1f)；
                // 全是官方 Normal / Primary 两档，不叠自定色。Row 必须 fillMaxWidth，
                // 否则 weight 子项没有可分配宽度
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(KOiLSpace.GroupGap),
                ) {
                    GlassDialogTextButton(
                        text = stringResource(R.string.koil_sync_backup_clear),
                        onClick = {
                            confirmClear = false
                            viewModel.clearLocalBackups()
                        },
                        modifier = Modifier.weight(1f),
                        role = GlassDialogButtonRole.Primary,
                    )
                    GlassDialogTextButton(
                        text = stringResource(R.string.koil_common_cancel),
                        onClick = { confirmClear = false },
                        modifier = Modifier.weight(1f),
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
                // 报「可补入几条」而不是总条数：副本存的是覆盖前的云端全量，
                // 其中大部分往往已经在本地，点恢复只会得到 0 条新增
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
                    // 恢复是主要动作，整行可点（点击区撑满左侧、按下有水面反馈）；
                    // 右侧删除用官方 GlassDialogButton 的 36dp 矮版，不占满 50dp 的标准按钮高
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
                    // 行内次要动作：官方 IconButton + 默认图标尺寸，不再自定按钮高度与内距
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
                    text = stringResource(R.string.koil_sync_backup_clear),
                    onClick = { confirmClear = true },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Primary,
                )
                GlassDialogTextButton(
                    text = stringResource(R.string.koil_common_cancel),
                    onClick = { viewModel.dismissLocalBackups() },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 云同步状态徽章：已连接（主色）/ 未配置（灰）；材质同数据页「補錄」的统一玻璃胶囊。 */
