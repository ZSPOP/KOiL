package com.llpop.koil.ui.screen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.data.oil.PriceDbOutcome
import com.llpop.koil.data.oil.PriceDbWriteFailureReason
import com.llpop.koil.data.oil.PriceDbWriteSummary
import com.llpop.koil.data.oil.Provinces
import com.llpop.koil.ui.component.KOiLFormSheet
import com.llpop.koil.ui.screen.settings.SettingsViewModel
import com.llpop.koil.ui.screen.settings.filterRecentSyncHistory
import com.llpop.koil.ui.theme.KOiLColors
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.ui.theme.KOiLType
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.SinkFeedback
import top.yukonga.miuix.kmp.utils.pressable
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Fixed lead column of a failed-province line: 42dp fits the three-character "not written" label at 12sp */
private val MissingLeadWidth = 42.dp

/** Up to this many provinces are spelled out by name; a longer list collapses into "%d provinces" */
private const val ProvinceNameLimit = 3

/** The expanded panel reaches this far past the content on each side, so the fill hugs the rows while the text stays put */
private val PanelOverhang = 10.dp

/** The expanded panel reaches this far above the first line and below the last detail line */
private val PanelVerticalOverhang = 6.dp

private val PanelCorner = 14.dp

/** Detail lines start here, i.e. 12dp inside the expanded panel */
private val DetailStart = 22.dp

/**
 * Scrollable glass bottom sheet listing the recent sync entries inside the seven-day retention window.
 *
 * Uses [KOiLFormSheet], the same glass bottom sheet as the diagnostic-report and crash-log sheets. Every entry shares one
 * first-line layout (time, title, and a right-aligned "status summary · source"), so a run with no writes and a run with
 * writes line up identically. Entries that carry a write scope, a failed province, an error detail, or a legacy note are
 * tappable as a whole row: there is no chevron, the press sinks through SinkFeedback like the statistics grid on the home
 * card, and an expanded row lights up while its detail unfolds below (see [SyncHistoryDetail]). The bottom action row
 * keeps the Miuix dialog convention: the dismissive action on the left, the clear-history action on the right as the
 * primary glass button.
 */
@Composable
internal fun SyncHistoryDialog(
    show: Boolean,
    onDismissRequest: () -> Unit,
    entries: List<SettingsViewModel.SyncLogEntry>,
    onClearHistory: () -> Unit,
) {
    if (!show) return
    val recent = remember(entries) {
        filterRecentSyncHistory(entries).sortedByDescending { it.at }
    }
    val zone = remember { ZoneId.systemDefault() }
    val timeFormatter = remember { DateTimeFormatter.ofPattern("HH:mm") }
    val dateFormatter = remember { DateTimeFormatter.ofPattern("MM-dd") }
    KOiLFormSheet(
        show = true,
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.koil_pdb_history_title),
        bottomAction = {
            if (recent.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    GlassDialogButton(
                        onClick = onDismissRequest,
                        modifier = Modifier.weight(1f),
                        role = GlassDialogButtonRole.Normal,
                    ) {
                        Text(
                            text = stringResource(R.string.koil_common_close),
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                    GlassDialogButton(
                        onClick = onClearHistory,
                        modifier = Modifier.weight(1f),
                        role = GlassDialogButtonRole.Primary,
                    ) {
                        Text(
                            text = stringResource(R.string.koil_pdb_history_clear),
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                }
            } else {
                GlassDialogButton(
                    onClick = onDismissRequest,
                    modifier = Modifier.fillMaxWidth(),
                    role = GlassDialogButtonRole.Normal,
                ) {
                    Text(
                        text = stringResource(R.string.koil_common_close),
                        style = MiuixTheme.textStyles.button,
                    )
                }
            }
        },
    ) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(
                text = stringResource(R.string.koil_pdb_history_subtitle, recent.size),
                fontSize = KOiLType.BodySmall,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            Spacer(Modifier.height(10.dp))
            if (recent.isEmpty()) {
                Text(
                    text = stringResource(R.string.koil_pdb_history_empty),
                    fontSize = KOiLType.Body,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            } else {
                var lastDate: String? = null
                recent.forEach { entry ->
                    val dateTime = Instant.ofEpochMilli(entry.at).atZone(zone)
                    val dateText = dateFormatter.format(dateTime)
                    if (dateText != lastDate) {
                        Spacer(Modifier.height(if (lastDate == null) 6.dp else 18.dp))
                        DateHeader(dateText)
                        lastDate = dateText
                    }
                    SyncHistoryEntryRow(
                        entry = entry,
                        timeText = timeFormatter.format(dateTime),
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun DateHeader(date: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = date,
            fontSize = KOiLType.BodySmall,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
        )
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .background(MiuixTheme.colorScheme.onBackground.copy(alpha = 0.06f)),
        )
    }
}

@Composable
private fun SyncHistoryEntryRow(
    entry: SettingsViewModel.SyncLogEntry,
    timeText: String,
) {
    val outcome = entry.outcome
    val summary = entry.writeSummary
    val summaryText = entrySummary(entry)
    val source = entry.source?.takeIf { it.isNotBlank() }
    val hasDetails = hasDetailContent(entry)
    val variant = MiuixTheme.colorScheme.onBackgroundVariant
    val sourceLabel = stringResource(R.string.koil_pdb_detail_lbl_source)
    val rightText = if (summaryText == null && source == null) {
        null
    } else {
        buildAnnotatedString {
            if (summaryText != null) {
                withStyle(SpanStyle(color = summaryText.second)) {
                    append(summaryText.first)
                }
            }
            if (source != null) {
                if (summaryText != null) {
                    withStyle(SpanStyle(color = variant.copy(alpha = 0.55f))) {
                        append(" · ")
                    }
                }
                withStyle(SpanStyle(color = variant)) {
                    append(sourceLabel)
                    append(" ")
                    append(source)
                }
            }
        }
    }
    var expanded by remember(entry.at, entry.source) { mutableStateOf(false) }
    val rowInteraction = remember { MutableInteractionSource() }
    val rowPressFeedback = remember { SinkFeedback() }
    // An expanded entry becomes one soft panel wrapping the header row and its detail lines: the fill alone says
    // "this block is open" (there is no chevron anymore), and the panel — not a band under a floating row — is what
    // grows when the detail unfolds. The fill fades in/out slightly faster than the content unfolds so it never flashes.
    val panelFill by animateColorAsState(
        targetValue = if (expanded) MiuixTheme.colorScheme.onBackground.copy(alpha = 0.05f) else Color.Transparent,
        animationSpec = tween(durationMillis = 140),
        label = "sync-history-panel-fill",
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            // Drawn behind the whole block (header + detail) and reaching 10dp past the content on each side;
            // drawing instead of padding keeps the text column identical on expanded and collapsed rows.
            // The panel is drawn on the outer container, outside the size-animation layer: that layer clips its
            // content while it animates, which would cut the overhang off for the duration of every unfold.
            .drawBehind {
                if (panelFill.alpha > 0f) {
                    val dx = PanelOverhang.toPx()
                    val dy = PanelVerticalOverhang.toPx()
                    drawRoundRect(
                        color = panelFill,
                        topLeft = Offset(-dx, -dy),
                        size = Size(size.width + dx * 2f, size.height + dy * 2f),
                        cornerRadius = CornerRadius(PanelCorner.toPx()),
                    )
                }
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // The detail block changes the sheet's height through a spring instead of the default linear expand:
                // the rows below glide up and down with the unfolding content, settling in about 220ms.
                .animateContentSize(animationSpec = spring(dampingRatio = 0.82f, stiffness = 400f)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (hasDetails) {
                            // Same press feedback as the 2027 adjustments grid: the whole row sinks through the
                            // official SinkFeedback (no rectangular ripple) and toggles on click with a null indication.
                            Modifier
                                .pressable(
                                    interactionSource = rowInteraction,
                                    indication = rowPressFeedback,
                                    delay = null,
                                )
                                .clickable(
                                    interactionSource = rowInteraction,
                                    indication = null,
                                ) { expanded = !expanded }
                        } else {
                            Modifier
                        },
                    )
                    .padding(vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(entryAccent(entry)),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = timeText,
                    fontSize = KOiLType.BodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = variant,
                    modifier = Modifier.width(40.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = detailTitle(outcome),
                    fontSize = KOiLType.BodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (rightText != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = rightText,
                        fontSize = KOiLType.BodySmall,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }
            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn(animationSpec = tween(durationMillis = 160)),
                exit = fadeOut(animationSpec = tween(durationMillis = 90)),
            ) {
                SyncHistoryDetail(entry = entry)
            }
        }
    }
}

/**
 * The unfolded block answers one question: what did this run touch, and did anything fail.
 *
 * It deliberately carries no numbers of its own. The only count of an entry lives in the first line ("4 rows added"),
 * because the stored breakdown has two marginal totals (per grade and per province) that describe the same batch from
 * two angles: printed side by side they read like two separate writes and invite the reader to add them up.
 */
@Composable
private fun SyncHistoryDetail(entry: SettingsViewModel.SyncLogEntry) {
    val variant = MiuixTheme.colorScheme.onBackgroundVariant
    val summary = entry.writeSummary
    val failures = summary?.failedProvinces.orEmpty()
    val errorDetail = when (val outcome = entry.outcome) {
        is PriceDbOutcome.FetchFailed -> outcome.detail.takeIf { it.isNotBlank() }
        is PriceDbOutcome.Failed -> outcome.detail.takeIf { it.isNotBlank() }
        else -> null
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            // 22dp from the content edge = 12dp inside the panel that reaches 10dp past it on the left
            .padding(start = DetailStart, end = 2.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (errorDetail != null) {
            Text(
                text = stringResource(R.string.koil_pdb_detail_lbl_error) + " " + errorDetail,
                fontSize = KOiLType.BodySmall,
                lineHeight = KOiLLineHeight.LineSeventeen,
                color = KOiLColors.OutcomeWarning,
            )
        }
        if (summary != null && summary.total > 0) {
            CoverageLine(summary = summary, variant = variant)
        }
        // One line per failure reason: provinces sharing a reason are listed together instead of repeating the reason
        failures.groupBy { it.reason }.forEach { (reason, affected) ->
            MissingLine(
                provinces = affected.map { provinceName(it.province) }.joinToString("·"),
                reason = failureReason(reason),
                variant = variant,
            )
        }
        if (showsLegacyNote(entry)) {
            Text(
                text = stringResource(R.string.koil_pdb_detail_legacy),
                fontSize = KOiLType.BodySmall,
                lineHeight = KOiLLineHeight.LineSeventeen,
                color = variant,
            )
        }
    }
}

/**
 * The write scope of a run: which provinces were written and which grades are covered, e.g.
 * "Guangdong · 92#·95#·98#·0#" or "31 provinces · 92#·95#·98#·0#". No counts: see [SyncHistoryDetail].
 */
@Composable
private fun CoverageLine(summary: PriceDbWriteSummary, variant: Color) {
    val provinces = summary.byProvince.map { provinceName(it.province) }
    val provinceText = when {
        provinces.isEmpty() -> null
        provinces.size <= ProvinceNameLimit -> provinces.joinToString("·")
        else -> stringResource(R.string.koil_pdb_detail_scope_provinces, provinces.size)
    }
    val gradesText = summary.byGrade.joinToString("·") { "${it.grade}#" }
    val text = buildAnnotatedString {
        if (provinceText != null) append(provinceText)
        if (gradesText.isNotEmpty()) {
            if (provinceText != null) {
                withStyle(SpanStyle(color = variant.copy(alpha = 0.45f))) { append(" · ") }
            }
            withStyle(SpanStyle(color = variant.copy(alpha = 0.72f))) { append(gradesText) }
        }
    }
    Text(
        text = text,
        fontSize = KOiLType.BodySmall,
        lineHeight = KOiLLineHeight.LineSeventeen,
        color = MiuixTheme.colorScheme.onBackground,
    )
}

/** One row of provinces that could not be written, plus the localized reason for that whole group. */
@Composable
private fun MissingLine(provinces: String, reason: String, variant: Color) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            text = stringResource(R.string.koil_pdb_detail_not_written),
            fontSize = KOiLType.BodySmall,
            lineHeight = KOiLLineHeight.LineSeventeen,
            color = variant.copy(alpha = 0.72f),
            maxLines = 1,
            modifier = Modifier.width(MissingLeadWidth),
        )
        Text(
            text = provinces,
            fontSize = KOiLType.BodySmall,
            lineHeight = KOiLLineHeight.LineSeventeen,
            color = KOiLColors.OutcomeWarning,
            maxLines = 2,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = reason,
            fontSize = KOiLType.BodySmall,
            lineHeight = KOiLLineHeight.LineSeventeen,
            color = KOiLColors.OutcomeWarning,
            maxLines = 1,
            modifier = Modifier.padding(start = 10.dp),
        )
    }
}

/** Whether the entry has anything to unfold: a write scope, a failed province, an error text or the legacy note. */
private fun hasDetailContent(entry: SettingsViewModel.SyncLogEntry): Boolean {
    val error = when (val outcome = entry.outcome) {
        is PriceDbOutcome.FetchFailed -> outcome.detail.isNotBlank()
        is PriceDbOutcome.Failed -> outcome.detail.isNotBlank()
        else -> false
    }
    val summary = entry.writeSummary
    val wrote = summary != null && (summary.total > 0 || summary.failedProvinces.isNotEmpty())
    return error || wrote || showsLegacyNote(entry)
}
private fun showsLegacyNote(entry: SettingsViewModel.SyncLogEntry): Boolean {
    if (entry.writeSummary != null) return false
    val outcome = entry.outcome ?: return false
    return outcome is PriceDbOutcome.Updated || outcome is PriceDbOutcome.RepairedOnly ||
        outcome is PriceDbOutcome.Stranded
}

@Composable
private fun entryAccent(entry: SettingsViewModel.SyncLogEntry): Color {
    val outcome = entry.outcome
    val summary = entry.writeSummary
    return when {
        summary?.failedProvinces?.isNotEmpty() == true -> KOiLColors.OutcomeWarning
        outcome is PriceDbOutcome.Updated -> {
            if (outcome.legacy && outcome.failedProvinces > 0) KOiLColors.OutcomeWarning else KOiLColors.PriceDown
        }
        outcome is PriceDbOutcome.RepairedOnly -> KOiLColors.PriceDown
        outcome is PriceDbOutcome.FetchFailed ||
            outcome is PriceDbOutcome.Failed ||
            outcome == PriceDbOutcome.NoProvince ||
            outcome is PriceDbOutcome.SourceLagging ||
            outcome is PriceDbOutcome.Stranded ||
            outcome is PriceDbOutcome.UnchangedUnconfirmed -> KOiLColors.OutcomeWarning
        else -> MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.35f)
    }
}

@Composable
private fun entrySummary(entry: SettingsViewModel.SyncLogEntry): Pair<String, Color>? {
    val outcome = entry.outcome
    val summary = entry.writeSummary
    val failed = summary?.failedProvinces?.size ?: 0
    val failedSuffix = if (failed > 0) {
        pluralStringResource(R.plurals.koil_pdb_hs_r_provinces_failed, failed, failed)
    } else {
        null
    }
    val accent = if (failed > 0) KOiLColors.OutcomeWarning else KOiLColors.PriceDown
    if (summary != null && summary.total > 0) {
        val counts = compactBreakdown(summary.added, summary.fixed, summary.holding)
        return (if (failedSuffix != null) "$counts · $failedSuffix" else counts) to accent
    }
    if (summary != null && (outcome is PriceDbOutcome.Updated || outcome is PriceDbOutcome.RepairedOnly)) {
        return failedSuffix?.let { it to KOiLColors.OutcomeWarning }
            ?: (stringResource(R.string.koil_pdb_detail_no_writes) to MiuixTheme.colorScheme.onBackgroundVariant)
    }
    val variant = MiuixTheme.colorScheme.onBackgroundVariant
    return when (outcome) {
        is PriceDbOutcome.SourceLagging -> {
            (stringResource(R.string.koil_pdb_detail_lbl_lag_date) + " " + outcome.date) to KOiLColors.OutcomeWarning
        }
        is PriceDbOutcome.WindowDay -> {
            (stringResource(R.string.koil_pdb_detail_lbl_window_date) + " " + outcome.date) to variant
        }
        is PriceDbOutcome.Unchanged -> {
            (stringResource(R.string.koil_pdb_detail_lbl_checked_date) + " " + outcome.date) to variant
        }
        is PriceDbOutcome.UnchangedUnconfirmed -> {
            (stringResource(R.string.koil_pdb_detail_lbl_checked_date) + " " + outcome.date) to KOiLColors.OutcomeWarning
        }
        is PriceDbOutcome.Stranded -> {
            val parts = mutableListOf<String>()
            if (summary == null && outcome.inserted > 0) {
                parts += stringResource(R.string.koil_pdb_hs_r_holding_n, outcome.inserted)
            }
            parts += stringResource(R.string.koil_pdb_detail_lbl_stranded_date) + " " + outcome.date
            parts.joinToString(" · ") to KOiLColors.OutcomeWarning
        }
        is PriceDbOutcome.RepairedOnly -> if (summary == null) {
            stringResource(R.string.koil_pdb_hs_r_repaired_n, outcome.repaired) to KOiLColors.PriceDown
        } else {
            null
        }
        is PriceDbOutcome.Updated -> if (outcome.legacy) {
            val text = if (outcome.failedProvinces > 0) {
                stringResource(
                    R.string.koil_pdb_outcome_updated_partial,
                    outcome.records,
                    outcome.failedProvinces,
                )
            } else {
                stringResource(R.string.koil_pdb_outcome_updated, outcome.records)
            }
            text to if (outcome.failedProvinces > 0) KOiLColors.OutcomeWarning else KOiLColors.PriceDown
        } else {
            null
        }
        PriceDbOutcome.NoNewRecords -> stringResource(R.string.koil_pdb_hs_r_new) to variant
        else -> null
    }
}

@Composable
private fun detailTitle(outcome: PriceDbOutcome?): String = when (outcome) {
    null -> stringResource(R.string.koil_pdb_detail_title_unknown)
    PriceDbOutcome.Busy -> stringResource(R.string.koil_pdb_detail_title_busy)
    PriceDbOutcome.AutoUpdateOff -> stringResource(R.string.koil_pdb_detail_title_auto_off)
    is PriceDbOutcome.Throttled -> stringResource(R.string.koil_pdb_detail_title_throttled)
    PriceDbOutcome.NoProvince -> stringResource(R.string.koil_pdb_detail_title_no_province)
    is PriceDbOutcome.FetchFailed, is PriceDbOutcome.Failed -> stringResource(R.string.koil_pdb_detail_title_failed)
    is PriceDbOutcome.SourceLagging -> stringResource(R.string.koil_pdb_detail_title_source_lagging)
    is PriceDbOutcome.WindowDay -> stringResource(R.string.koil_pdb_detail_title_window_day)
    is PriceDbOutcome.UnchangedUnconfirmed -> stringResource(R.string.koil_pdb_detail_title_unconfirmed)
    is PriceDbOutcome.Stranded -> stringResource(R.string.koil_pdb_detail_title_stranded)
    is PriceDbOutcome.Unchanged -> stringResource(R.string.koil_pdb_detail_title_unchanged)
    is PriceDbOutcome.RepairedOnly -> stringResource(R.string.koil_pdb_detail_title_repaired)
    PriceDbOutcome.AlreadyAdjusted -> stringResource(R.string.koil_pdb_detail_title_already)
    is PriceDbOutcome.Updated -> stringResource(R.string.koil_pdb_detail_title_updated)
    PriceDbOutcome.NoNewRecords -> stringResource(R.string.koil_pdb_detail_title_checked)
}

@Composable
private fun compactBreakdown(added: Int, fixed: Int, holding: Int): String {
    // Every count carries its unit ("4 rows added" / "added 4 rows"), so the first line reads on its own without
    // guessing what the number counts. Plurals keep English grammatical at quantity 1.
    val parts = buildList {
        if (added > 0) {
            add(pluralStringResource(R.plurals.koil_pdb_detail_cnt_added, added, added))
        }
        if (fixed > 0) {
            add(pluralStringResource(R.plurals.koil_pdb_detail_cnt_fixed, fixed, fixed))
        }
        if (holding > 0) {
            add(pluralStringResource(R.plurals.koil_pdb_detail_cnt_holding, holding, holding))
        }
    }
    return parts.joinToString(" · ")
}

@Composable
private fun provinceName(code: String): String =
    if (code in Provinces.ALL) stringResource(Provinces.labelRes(code)) else code

@Composable
private fun failureReason(reason: String): String = when (reason) {
    PriceDbWriteFailureReason.EMPTY_SOURCE -> stringResource(R.string.koil_pdb_fail_reason_empty_source)
    PriceDbWriteFailureReason.EXCEPTION -> stringResource(R.string.koil_pdb_fail_reason_exception)
    else -> reason
}
