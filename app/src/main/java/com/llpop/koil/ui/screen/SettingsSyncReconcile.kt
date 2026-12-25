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
 * The first-pairing reconcile panel (PR ②).
 *
 * Each option's wording states its consequence ("N cloud-only rows will disappear") instead of making the user work out what "cloud wins" means;
 * the last two are destructive and pop a second confirmation — an overwrite cannot be undone, and one more tap is cheaper than one loss.
 *

 * **Only one overlay is rendered at a time**: the reconcile panel / second confirmation / "cloud backup unreadable" are mutually exclusive.
 * Two KOiLGlassDialogs with show=true stack two scrims, which looks like dialogs on dialogs.
 */
@Composable
internal fun SyncReconcileDialog(viewModel: SyncViewModel) {
    val preview by viewModel.reconcile.collectAsStateWithLifecycle()
    val corrupt by viewModel.reconcileCorrupt.collectAsStateWithLifecycle()
    var pendingDestructive by remember { mutableStateOf<SyncReconcile.Mode?>(null) }
    // Smart casts do not work through delegated properties, so a local snapshot is taken first for the when branches (read in the same frame, the same decision as before)
    val reconcilePreview = preview

    when {
        // ① The cloud copy is unreadable: say only that no data was touched, and put the overwrite entry in a secondary position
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

        // ② Destructive second confirmation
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

        // ③ The reconcile panel itself: a bottom sheet (GlassBottomSheet) + three radios
        // It used to be a small centred dialog with three full-width long-sentence buttons, wrapping to two lines and leaving an orphan word;
        // with the official RadioButtonPreference, "which one" and "what follows" split into title and subtitle,
        // a destructive action is selected first and then confirmed with the tick at the top right, with ② still behind it.
        reconcilePreview != null -> {
            val st = reconcilePreview.stats
            // Defaults to the safest "merge"; reset whenever reconciling again (a new preview)
            var choice by remember(reconcilePreview) { mutableStateOf(SyncReconcile.Mode.MERGE) }
            // The tick and the bottom button do the same thing, extracted once
            val applyChoice: () -> Unit = {
                // Merge is safe and runs directly; the other two pop ② to state exactly what is lost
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
                // As the official demo: one full-width primary button pinned at the bottom that does not scroll away with the content.
                // The official GlassDialogButton rather than a hand-drawn Box: 50dp height, 16dp corners,
                // text via textStyles.button, exactly the spec of other dialogs' confirm keys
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
                // -- The statistic block: how many locally / how many in the cloud, and where the difference is --
                // Made into one GlassCard (the official demo uses this combination): the three lines were bare on the page
                // and blurred into the first radio option below, making "this is the current state" indistinguishable from "this is an option"
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    // The row padding comes from the content; the card lays no default on top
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
                // The three options go into one GlassCard: grouped by card material, no dividers
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    insideMargin = PaddingValues(0.dp),
                ) {
                    val rowMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                    // The recommended option comes first: choosing the first line without opening details is the safest
                    RadioButtonPreference(
                        title = stringResource(R.string.koil_sync_reconcile_opt_merge_title),
                        // With zero rows do not say "adds 0 rows" — the subtitle must read on its own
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
                // Bottom padding: the last row sits against the navigation bar and is awkward to tap
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

/** One explanatory line of the reconcile panel (a bullet + one sentence) */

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
