package com.llpop.koil.ui.screen

import androidx.compose.foundation.relocation.bringIntoViewRequester
import com.llpop.koil.ui.component.rememberImeFieldScrollRequester
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextOverflow
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.glass.GlassTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.llpop.koil.ui.component.GlassDialogTextButton
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.drop
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.MutableState
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.ui.component.KOiLNoWhitespaceInput
import com.llpop.koil.ui.component.KOiLPasswordMask
import com.llpop.koil.data.sync.SyncConfig
import com.llpop.koil.ui.component.KOiLFormSheet
import com.llpop.koil.ui.component.KOiLGlassCapsule
import com.llpop.koil.ui.component.KOiLGlassDialog
import com.llpop.koil.ui.component.rememberSnackbar
import com.llpop.koil.data.sync.SyncReconcile
import com.llpop.koil.ui.component.KOiLSpace
import com.llpop.koil.ui.screen.settings.SyncViewModel
import com.llpop.koil.ui.theme.KOiLColors
import org.koin.androidx.compose.koinViewModel
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.SnackbarDuration
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.ui.component.icons.KOiLIcons

/**
 * 云同步卡（坚果云 WebDAV：私有数据自动备份/恢复）（M-07 拆分）。
 * 从 SettingsScreen 主函数整体移出，行为不变；showDataIoDialog 上提到页面级供弹窗共享。
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun SyncPanelBody() {
        val syncVm: SyncViewModel = koinViewModel()
        val syncUi by syncVm.uiState.collectAsStateWithLifecycle()

        // 状态判定放在开关行之前：徽章挂在「云同步」标题右侧，与开关键同一行。
        // 只认数据层算好的 configured（三项有效配置），界面不再自己拼判定。
        val configured = syncUi.configured
        val statusText = when {
            // 密码解不开时其余状态都是假的（lastStatus 可能还停在上次成功备份）
            syncUi.passwordInvalid -> stringResource(R.string.koil_sync_status_password_invalid)
            !configured -> stringResource(R.string.koil_sync_status_not_configured)
            syncUi.busy -> stringResource(R.string.koil_sync_status_busy)
            syncUi.lastStatus.startsWith("restore@") ->
                stringResource(
                    R.string.koil_sync_status_restore,
                    syncUi.lastStatus.substringAfter("restore@"),
                )
            // inserted=0 的恢复：明确「无需恢复」，不与真实恢复混用同一文案
            syncUi.lastStatus.startsWith("restore-none@") ->
                stringResource(
                    R.string.koil_sync_status_restore_none,
                    syncUi.lastStatus.substringAfter("restore-none@"),
                )
            syncUi.lastStatus.startsWith("ok@") ->
                stringResource(R.string.koil_sync_status_ok, syncUi.lastStatus.substringAfter("ok@"))
            syncUi.lastStatus.startsWith("fail:") -> {
                // 数据层只存 key，人类语言在这里出（否则英/繁中用户会看到一句中文）
                val reason = syncUi.lastStatus.substringAfter("fail:")
                if (reason == "conflict") {
                    stringResource(R.string.koil_sync_reconcile_stale)
                } else if (reason == "corrupt") {
                    // 云端是别的版本写的：自动推送不会覆盖它，等用户在对账面板里决定
                    stringResource(R.string.koil_sync_status_corrupt)
                } else {
                    stringResource(R.string.koil_sync_status_fail, reason)
                }
            }
            else -> stringResource(R.string.koil_sync_status_never)
        }
        val healthy = configured && !syncUi.passwordInvalid
        val unhealthy = !healthy || syncUi.lastStatus.startsWith("fail:")
        Column(modifier = Modifier.padding(horizontal = KOiLSpace.CardInset, vertical = KOiLSpace.GroupGap)) {
                // —— 两个常用动作：与上方「自动更新 / 立即更新」完全同一套搭配 ——
                // 左「从云端还原」= 主色 14% 淡底 + 主色字（可点、次要，不再是像禁用的灰块）；
                // 右「立即备份」= 卡内唯一实心主色 + 白字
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

                // 本机副本数量：状态行徽章与下方入口共用
                val backupCount by syncVm.backupCount.collectAsStateWithLifecycle()

                Spacer(Modifier.height(10.dp))
                // —— 状态行：时间在左，本机备份徽章右对齐（原来的「管理」位置）——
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
                    // 本机备份：材质与「已連接」徽章同一套（统一胶囊底 + 主色文字），
                    // 徽章本身就是入口，点开副本列表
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

        // 云同步结果提示（备份/恢复）：走全局 Snackbar
        val syncMessage by syncVm.message.collectAsStateWithLifecycle()
        val syncSnackbar = rememberSnackbar(
            duration = SnackbarDuration.Long,
            withDismissAction = true,
        )
        val syncText = syncMessage?.let { formatSyncNotice(it) }
        LaunchedEffect(syncMessage) {
            if (syncText != null) {
                syncSnackbar(syncText)
                syncVm.consumeMessage()
            }
        }

        // 首次配对对账面板（PR ②）：云端已有快照、本机也非空时弹
        SyncReconcileDialog(syncVm)
        // 覆盖前副本的恢复入口（有副本才渲染）
        LocalBackupDialog(syncVm)
        LaunchedEffect(Unit) { syncVm.refreshBackupCount() }

        // 云同步恢复确认弹窗（预览 valid/dup/errors，确认后不删本地）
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
                        lineHeight = KOiLLineHeight.Line18,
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
                            lineHeight = KOiLLineHeight.Line18,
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
    // 底色不再由这里给（统一胶囊底：浅色玻璃上叠中性色、关玻璃回落 #EEEEEE），
    // 状态区分交给文字色：已验证取主色；配好了但没验过、或没配全，取中性灰。
    // 纯展示：onClick 传 null，不带按下反馈。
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

/** 云同步结果通知翻译（backup_done / backup_failed / backup_corrupt / restore_corrupt / restore_no_cloud / restore_done[:N] / restore_none / restore_failed / config_saved / config_test_failed） */
@Composable
internal fun formatSyncNotice(key: String): String {
    // 支持 "restore_done:12" 这种带参数形式（恢复完成后提示实际插入条数）
    val base = key.substringBefore(':')
    val arg = key.substringAfter(':', "").toIntOrNull()
    return when (base) {
        "backup_done" -> stringResource(R.string.koil_sync_backup_done)
        "backup_failed" -> stringResource(R.string.koil_sync_backup_failed)
        // 云端是别的版本写的：不是网络问题，别让用户去查账号密码
        "backup_corrupt" -> stringResource(R.string.koil_sync_backup_corrupt)
        "restore_no_cloud" -> stringResource(R.string.koil_sync_restore_no_cloud)
        "restore_done" ->
            if (arg != null) pluralStringResource(R.plurals.koil_sync_restore_done_count, arg, arg)
            else stringResource(R.string.koil_sync_restore_done)
        // inserted=0 的恢复：与设置页状态行同口径，不伪报「已恢复」
        "restore_none" -> stringResource(R.string.koil_sync_restore_none)
        "restore_failed" -> stringResource(R.string.koil_sync_restore_failed)
        // 云端是别的版本写的：一条都没恢复，别让用户以为「云端是空的」
        "restore_corrupt" -> stringResource(R.string.koil_sync_restore_corrupt)
        "config_saved" -> stringResource(R.string.koil_sync_config_saved)
        "config_test_failed" -> stringResource(R.string.koil_sync_config_test_failed)
        // 未配置时点开关：复用状态行同一句（三语文案已齐，不新增条目）
        "not_configured" -> stringResource(R.string.koil_sync_status_not_configured)
        // 首次配对且云端还没快照：不弹面板，只提示一句再直接上传
        "first_upload" ->
            pluralStringResource(R.plurals.koil_sync_first_upload, arg ?: 0, arg ?: 0)
        "reconcile_stale" -> stringResource(R.string.koil_sync_reconcile_stale)
        // 重跑没成功：不能说「已重新对账」
        "reconcile_stale_retry" -> stringResource(R.string.koil_sync_reconcile_stale_retry)
        "reconcile_stale_gone" -> stringResource(R.string.koil_sync_reconcile_stale_gone)
        "local_backup_broken" -> stringResource(R.string.koil_local_backup_broken)
        "reconcile_done" -> stringResource(R.string.koil_sync_reconcile_done)
        "reconcile_failed" -> stringResource(R.string.koil_sync_reconcile_failed)
        else -> key
    }
}
