package com.llpop.koil.ui.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.ui.component.KOiLFormSheet
import com.llpop.koil.ui.component.KOiLGlassDialog
import com.llpop.koil.data.sync.SyncReconcile
import com.llpop.koil.ui.screen.settings.SyncViewModel
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.theme.KOiLLineHeight
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/**
 * 首次配对对账面板（PR ②）。
 *
 * 每个选项的文案自带后果（"云端独有 N 条会消失"），不靠用户去理解"以云端为准"是什么意思；
 * 后两个是破坏性的，点下去先弹二次确认——覆盖不可撤销，多一次点击比少一次损失便宜。
 *

 * **同一时刻只渲染一层弹窗**：对账面板 / 二次确认 / "云端备份读不懂"三态互斥。
 * 两个 KOiLGlassDialog 同时 show=true 会叠两层遮罩，视觉上像弹窗叠弹窗。
 */
@Composable
internal fun SyncReconcileDialog(viewModel: SyncViewModel) {
    val preview by viewModel.reconcile.collectAsStateWithLifecycle()
    val corrupt by viewModel.reconcileCorrupt.collectAsStateWithLifecycle()
    var pendingDestructive by remember { mutableStateOf<SyncReconcile.Mode?>(null) }
    // 委托属性读不出智能转换，先取局部快照供 when 分支使用（同一帧内取值，与原先判断一致）
    val reconcilePreview = preview

    when {
        // ① 云端那份读不懂：只说「没动数据」，覆盖入口放在次要位置
        corrupt != null -> KOiLGlassDialog(
            show = true,
            onDismissRequest = viewModel::dismissReconcileCorrupt,
            title = stringResource(R.string.koil_sync_reconcile_corrupt_title),
        ) {
            Column {
                Text(
                    stringResource(R.string.koil_sync_reconcile_corrupt_msg),
                    fontSize = KOiLType.Body,
                    lineHeight = KOiLLineHeight.LineEighteen,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    GlassDialogButton(
                        onClick = viewModel::dismissReconcileCorrupt,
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
                        onClick = viewModel::confirmReconcileCorrupt,
                        modifier = Modifier.weight(1f),
                        role = GlassDialogButtonRole.Primary,
                    ) {
                        Text(
                            text = stringResource(R.string.koil_sync_reconcile_corrupt_overwrite),
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                }
            }
        }

        // ② 破坏性二次确认
        pendingDestructive != null -> KOiLGlassDialog(
            show = true,
            onDismissRequest = { pendingDestructive = null },
            title = stringResource(R.string.koil_sync_reconcile_destructive_title),
        ) {
            Column {
                Text(
                    stringResource(R.string.koil_sync_reconcile_destructive_msg),
                    fontSize = KOiLType.Body,
                    lineHeight = KOiLLineHeight.LineEighteen,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    GlassDialogButton(
                        onClick = { pendingDestructive = null },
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
                        onClick = {
                            val mode = pendingDestructive
                            pendingDestructive = null
                            if (mode != null) viewModel.confirmReconcile(mode)
                        },
                        modifier = Modifier.weight(1f),
                        role = GlassDialogButtonRole.Primary,
                    ) {
                        Text(
                            text = stringResource(R.string.koil_sync_reconcile_confirm),
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                }
            }
        }

        // ③ 对账面板本体：底部弹层（GlassBottomSheet）+ 三个单选
        // 原来是居中小弹窗里叠三个满宽长句按钮，一行字包不住就折成两行、末字孤行；
        // 换官方 RadioButtonPreference 后「选哪个」和「选了会怎样」分成标题与副标题两级，
        // 破坏性动作先选中、再点右上角勾，二次确认仍走 ②。
        reconcilePreview != null -> {
            val st = reconcilePreview.stats
            // 默认落在最安全的「合并」；每次重新对账（preview 换新）时重置
            var choice by remember(reconcilePreview) { mutableStateOf(SyncReconcile.Mode.MERGE) }
            // 勾和底部按钮做同一件事，抽一份出来
            val applyChoice: () -> Unit = {
                // 合并是安全的，直接执行；另外两个先弹 ② 说清「会丢什么」
                if (choice == SyncReconcile.Mode.MERGE) {
                    viewModel.confirmReconcile(SyncReconcile.Mode.MERGE)
                } else {
                    pendingDestructive = choice
                }
            }
            KOiLFormSheet(
                show = true,
                onDismissRequest = viewModel::dismissReconcile,
                title = stringResource(R.string.koil_sync_reconcile_title),
                onConfirm = applyChoice,
                // 官方 demo 同款：底部常驻一颗整宽主色按钮，不随内容滚走。
                // 用官方 GlassDialogButton 而不是自绘 Box：高度 50dp、圆角 16dp、
                // 文本走 textStyles.button，和其它弹窗的确认键完全同规格
                bottomAction = {
                    GlassDialogButton(
                        onClick = applyChoice,
                        modifier = Modifier.fillMaxWidth(),
                        role = GlassDialogButtonRole.Primary,
                    ) {
                        Text(
                            text = stringResource(R.string.koil_sync_reconcile_apply),
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                },
            ) {
                // —— 统计块：本机/云端各有多少，差异在哪 ——
                // 做成一张 GlassCard（官方 demo 就是这个组合）：三行说明原来裸在页面上，
                // 和下面第一条单选项糊成一片，分不清「这是现状」还是「这是选项」
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    // 行内距由内容自己给，卡片不再叠一层默认值
                    insideMargin = PaddingValues(0.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text(
                            stringResource(R.string.koil_sync_reconcile_counts, st.localCount, st.cloudCount),
                            fontSize = KOiLType.BodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.onBackground,
                        )
                        Spacer(Modifier.height(6.dp))
                        if (st.bothCount > 0) {
                            ReconcileLine(stringResource(R.string.koil_sync_reconcile_both, st.bothCount, st.conflictCount))
                        }
                        if (st.cloudOnlyCount > 0) {
                            ReconcileLine(pluralStringResource(R.plurals.koil_sync_reconcile_cloud_only, st.cloudOnlyCount, st.cloudOnlyCount))
                        }
                        if (st.localOnlyCount > 0) {
                            ReconcileLine(stringResource(R.string.koil_sync_reconcile_local_only, st.localOnlyCount))
                        }
                        if (st.tombstoneSkippedCount > 0) {
                            ReconcileLine(pluralStringResource(R.plurals.koil_sync_reconcile_skipped, st.tombstoneSkippedCount, st.tombstoneSkippedCount))
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                // 三个选项包进同一张 GlassCard：靠卡片材质分组，不用分割线
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    insideMargin = PaddingValues(0.dp),
                ) {
                    val rowMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                    // 推荐项排最上：不进细节直接选第一条就是最安全的
                    RadioButtonPreference(
                        title = stringResource(R.string.koil_sync_reconcile_opt_merge_title),
                        // 条数为 0 时不说「补进 0 条」——副标题要能单独读懂
                        summary = if (st.cloudOnlyCount > 0) {
                            pluralStringResource(R.plurals.koil_sync_reconcile_opt_merge_summary, st.cloudOnlyCount, st.cloudOnlyCount)
                        } else {
                            stringResource(R.string.koil_sync_reconcile_opt_merge_summary_plain)
                        },
                        selected = choice == SyncReconcile.Mode.MERGE,
                        onClick = { choice = SyncReconcile.Mode.MERGE },
                        insideMargin = rowMargin,
                    )
                    RadioButtonPreference(
                        title = stringResource(R.string.koil_sync_reconcile_opt_local_title),
                        summary = if (st.cloudOnlyCount > 0) {
                            pluralStringResource(R.plurals.koil_sync_reconcile_opt_local_summary, st.cloudOnlyCount, st.cloudOnlyCount)
                        } else {
                            stringResource(R.string.koil_sync_reconcile_opt_local_summary_plain)
                        },
                        selected = choice == SyncReconcile.Mode.LOCAL_WINS,
                        onClick = { choice = SyncReconcile.Mode.LOCAL_WINS },
                        insideMargin = rowMargin,
                    )
                    RadioButtonPreference(
                        title = stringResource(R.string.koil_sync_reconcile_opt_cloud_title),
                        summary = if (st.localOnlyCount > 0) {
                            pluralStringResource(R.plurals.koil_sync_reconcile_opt_cloud_summary, st.localOnlyCount, st.localOnlyCount)
                        } else {
                            stringResource(R.string.koil_sync_reconcile_opt_cloud_summary_plain)
                        },
                        selected = choice == SyncReconcile.Mode.CLOUD_WINS,
                        onClick = { choice = SyncReconcile.Mode.CLOUD_WINS },
                        insideMargin = rowMargin,
                    )
                }
                // 底部留白：最后一行贴着导航栏不好点
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

/** 对账面板的一行说明（点号 + 一行字） */

@Composable
internal fun ReconcileLine(text: String) {
    Text(
        text = "· $text",
        fontSize = KOiLType.Body,
        lineHeight = KOiLLineHeight.LineEighteen,
        color = MiuixTheme.colorScheme.onBackgroundVariant,
        modifier = Modifier.padding(bottom = 4.dp),
    )
}
