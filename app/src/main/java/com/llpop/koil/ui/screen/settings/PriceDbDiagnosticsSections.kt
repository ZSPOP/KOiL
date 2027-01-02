package com.llpop.koil.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.data.oil.OilPriceSourceSnapshot
import com.llpop.koil.data.oil.PriceDbOutcome
import com.llpop.koil.data.oil.PriceDbWriteSummary
import com.llpop.koil.ui.component.icons.KOiLIcons
import com.llpop.koil.util.AppClock
import com.llpop.koil.ui.component.KOiLGlassCapsule
import com.llpop.koil.ui.component.KOiLHorizontalDivider
import com.llpop.koil.ui.theme.KOiLColors
import com.llpop.koil.ui.theme.KOiLType
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.SinkFeedback
import top.yukonga.miuix.kmp.utils.pressable
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The diagnostics blocks inside the "price database" second-level page.
 *
 * Previously "adjustment records" and "diagnostics & sync" were two second-level pages, and the same library state had to be read in both;
 * now they are merged into one page, and this file provides only the four sections that page uses:
 * status header → source details → recent sync flows → recheck button.
 */

// ---- Status mapping: the same basis as the settings card's status line (red = not initialized / yellow = this window pending sync / green = up to date) ----

private fun statusColor(status: SettingsViewModel.PriceDbStatus): Color = when {
    status.total == 0 -> KOiLColors.Alert
    status.windowRecordMissing -> KOiLColors.OutcomeWarning
    else -> KOiLColors.PriceDown
}

@Composable
internal fun DiagnosticsStatusHeader(
    status: SettingsViewModel.PriceDbStatus,
    updating: Boolean,
    onRecheck: () -> Unit,
) {
    val tone = statusColor(status)
    // Single row: header on the left, action on the right. The header only says "recent sync" without a date — the date already appears on the page
    // in the flow rows, and a date on the header would make it unclear what each time refers to.
    // The conclusion is carried by colour (green = up to date / orange = pending update / red = not initialized): the left icon and the title text share that colour,
    // the colour appears only here, with no extra little lamp.
    // The header takes weight(1f), guaranteeing the right capsule always hugs the right edge.
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 13.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The icon slot is a fixed 22dp: the same width as the "latest price" fuel-pump icon, so the three cards' title text starts from the same x
        Box(modifier = Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = KOiLIcons.Schedule,
                contentDescription = null,
                // Same colour as the two cards' headers above (primary); the state is told only by the title text and the right button
                tint = MiuixTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.koil_pdb_diag_recent),
            fontSize = KOiLType.Title,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(10.dp))
        KOiLGlassCapsule(
            contentPadding = PaddingValues(horizontal = 11.dp, vertical = 6.dp),
            onClick = if (updating) null else onRecheck,
        ) {
            if (updating) {
                CircularProgressIndicator(
                    size = 12.dp,
                    strokeWidth = 1.5.dp,
                    colors = ProgressIndicatorDefaults.progressIndicatorColors(
                        foregroundColor = tone,
                        backgroundColor = Color.Transparent,
                    ),
                )
            } else {
                Icon(
                    imageVector = KOiLIcons.Refresh,
                    contentDescription = null,
                    // The whole recheck button follows the status colour: icon and text share it, read together with the left title
                    tint = tone,
                    modifier = Modifier.size(12.dp),
                )
            }
            Spacer(Modifier.width(5.dp))
            Text(
                text = stringResource(R.string.koil_pdb_diag_recheck),
                fontSize = KOiLType.CaptionLarge,
                fontWeight = FontWeight.Medium,
                color = tone.copy(alpha = if (updating) 0.6f else 1f),
                maxLines = 1,
            )
        }
    }
}

/** Last check moment → "MM-dd HH:mm"; 0 / negative (never checked) returns null, on which the caller omits the time. */
internal fun formatCheckedText(at: Long): String? {
    if (at <= 0) return null
    val dt = LocalDateTime.ofInstant(Instant.ofEpochMilli(at), ZoneId.systemDefault())
    return DateTimeFormatter.ofPattern("MM-dd HH:mm").format(dt)
}

@Composable
internal fun DiagnosticsChannels(
    status: SettingsViewModel.PriceDbStatus,
    /**
     * Whether to draw the top divider. On the second-level page it is a standalone section and owns the line;
     * in the home page's merged card the section above (sync flows) already separates the two with its bottom line, so drawing one here would double it.
     */
    showDivider: Boolean = true,
) {
    // The two channels each read their own source code and date, so the criterion is no longer the same:
    // the anchor source governs "where the latest adjustment window comes from", which does not move before a new window, so only whether it hit matters;
    // the today-price source governs "today's oil price"; a date other than today means lagging, and no date means unavailable.
    // Previously both lamps only judged "is the name in the snapshot" — the name present with an old date still lit green, which called lagging normal.
    val today = remember { AppClock.today().toString() }
    val anchor = OilPriceSourceSnapshot.parse(status.lastSyncSources, OilPriceSourceSnapshot.KEY_ANCHOR)
    val live = OilPriceSourceSnapshot.parse(status.lastSyncSources, OilPriceSourceSnapshot.KEY_LIVE)
    // "Source" used to be its own card, three title rows + three capsules: inside the whole page it was the third parallel object,
    // and together with the blue button outside the card that was the source of the "hard-wired" feel. All it really answered was one sentence — do the two channels connect,
    // so it is compressed into one row at the card bottom, each source carrying its own lamp.
    // No repeated date: 11-27 is already in the header, and "updated today" is the same as "normal" said here.
    Column(modifier = Modifier.fillMaxWidth()) {
        if (showDivider) {
            KOiLHorizontalDivider(Modifier.padding(horizontal = 16.dp))
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 13.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChannelTag(
                name = stringResource(R.string.koil_pdb_ch_anchor),
                source = anchor.name,
                tone = if (anchor.isPresent) KOiLColors.PriceDown else KOiLColors.Alert,
                state = if (anchor.isPresent) stringResource(R.string.koil_pdb_ch_ok)
                else stringResource(R.string.koil_pdb_ch_off),
            )
            // It used to be a "·" between the two sources: at 13sp it is just an isolated little grey dot,
            // neither separating anything nor reading as clean text. Replaced by 12dp of whitespace.
            Spacer(Modifier.width(12.dp))
            // The live channel dates its payload with the window's effective day, so freshness is judged against
            // "today or the newest effective day the library holds" — not against today alone, which kept this lamp
            // amber for the whole month except the day the price took effect.
            val liveFresh = live.freshOn(
                today,
                status.latestSettledDate.takeIf { it.isNotBlank() },
                status.adjustWindowEffectiveDate,
            )
            // An old snapshot has no date segment (written as `todayprice:xxapi` before the upgrade): it is neither fresh nor lagging,
            // so it gets a neutral "not verified". After one "update now" the snapshot carries the date and this row joins the normal judgement.
            val liveDated = live.date != null
            val todayTone = when {
                !live.isPresent -> KOiLColors.Alert
                liveFresh -> KOiLColors.PriceDown
                !liveDated -> MiuixTheme.colorScheme.onBackgroundVariant
                else -> KOiLColors.OutcomeWarning
            }
            ChannelTag(
                name = stringResource(R.string.koil_pdb_ch_today),
                source = live.name,
                tone = todayTone,
                state = when {
                    !live.isPresent -> stringResource(R.string.koil_pdb_ch_off)
                    liveFresh -> stringResource(R.string.koil_pdb_ch_ok)
                    liveDated -> stringResource(R.string.koil_pdb_ch_lag)
                    else -> stringResource(R.string.koil_pdb_ch_unknown)
                },
            )
        }
    }
}

/**
 * One channel at the card bottom: 6dp lamp + role word + upstream code + status word.
 *
 * The lamp is a binary "up / down" signal; when normal it only anchors the row, and what really matters is the word on the right,
 * so on anomaly the word changes colour (lamp and word the same colour) rather than only a little dot glowing on a dark base — nearly invisible in dark mode.
 *
 * The code (xxapi / youjia) is one step below the role word with half the ink: it is a footnote on "who this role is connected to now",
 * and must not fight the status word. With no code (source unavailable or old snapshot) the whole segment is omitted, taking no width and leaving no gap.
 */
@Composable
private fun ChannelTag(name: String, source: String?, tone: Color, state: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(tone),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = name,
            fontSize = KOiLType.Body,
            color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.80f),
            maxLines = 1,
        )
        if (source != null) {
            Spacer(Modifier.width(3.dp))
            Text(
                text = stringResource(R.string.koil_pdb_ch_src_fmt, source),
                fontSize = KOiLType.CaptionLarge,
                color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.55f),
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(4.dp))
        Text(
            text = state,
            fontSize = KOiLType.Body,
            fontWeight = if (tone == KOiLColors.PriceDown) FontWeight.Normal else FontWeight.Medium,
            color = tone,
            maxLines = 1,
        )
    }
}

private const val HISTORY_VISIBLE_MAX = 3

/**
 * The home card shows the latest three compact rows; when the seven-day history holds more than three entries,
 * a small bottom handle (the same 28x4dp affordance used by expandable record cards) signals that the area opens
 * the scrollable glass history dialog.
 */
internal const val HISTORY_VISIBLE_COMPACT = 3

@Composable
internal fun DiagnosticsHistory(
    entries: List<SettingsViewModel.SyncLogEntry>,
    visibleMax: Int = HISTORY_VISIBLE_MAX,
    /**
     * Whether to add a divider under the flows: in the merged card two sources follow below and must be cut off by a line;
     * on the second-level page a recheck button follows this section and closes on its own margin, so no line is needed.
     */
    bottomDivider: Boolean = false,
    showMoreHandle: Boolean = false,
    onOpenDetails: (() -> Unit)? = null,
) {
    val handleDescription = stringResource(R.string.koil_pdb_history_handle_desc)
    // The same press feedback as the 2027 adjustments grid above: the whole recent-flows block sinks slightly on press
    // (official SinkFeedback) instead of stacking a rectangular ripple over the rows.
    val historyInteraction = remember { MutableInteractionSource() }
    val historyPressFeedback = remember { SinkFeedback() }
    Column(modifier = Modifier.fillMaxWidth()) {
        KOiLHorizontalDivider(Modifier.padding(horizontal = 16.dp))
        // Line to content, row to row, content to line: only 8dp and 12dp remain in three places:
        // 8dp blank + each row's 4dp vertical padding = 12dp from line to text (the same step as the card's block spacing),
        // between the two rows 4+4 = 8dp (the same step as the gaps between the three pills).
        Spacer(Modifier.height(8.dp))
        if (entries.isEmpty()) {
            Text(
                text = stringResource(R.string.koil_pdb_diag_empty),
                fontSize = KOiLType.BodySmall,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        } else {
            // Show the last few one by one (without merging equal conclusions): the user wants the sense of "it really is running";
            // merging into "x5" saves rows but leaves a single record in the card, which hides that syncing is happening.
            // Each row splits into two columns: left "what was done" (checked up to which day, fetched, updated...), right "conclusion" hugging the right edge.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (onOpenDetails != null) {
                            Modifier
                                .semantics { contentDescription = handleDescription }
                                .pressable(
                                    interactionSource = historyInteraction,
                                    indication = historyPressFeedback,
                                    delay = null,
                                )
                                .clickable(
                                    interactionSource = historyInteraction,
                                    indication = null,
                                    onClick = onOpenDetails,
                                )
                        } else {
                            Modifier
                        },
                    ),
            ) {
                entries.take(visibleMax).forEach { entry ->
                    val dt = LocalDateTime.ofInstant(Instant.ofEpochMilli(entry.at), ZoneId.systemDefault())
                    val sides = historySides(entry.outcome, entry.source, entry.writeSummary)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = DateTimeFormatter.ofPattern("MM-dd HH:mm").format(dt),
                            fontSize = KOiLType.Body,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                            modifier = Modifier.width(80.dp),
                        )
                        Text(
                            text = sides.left,
                            fontSize = KOiLType.Body,
                            color = MiuixTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = sides.right,
                            fontSize = KOiLType.Body,
                            fontWeight = if (sides.attention) FontWeight.Medium else FontWeight.Normal,
                            color = sides.tone,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (showMoreHandle) {
                    Spacer(Modifier.height(3.dp))
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .width(28.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MiuixTheme.colorScheme.onBackground.copy(alpha = 0.15f)),
                    )
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
        if (bottomDivider) {
            // Symmetric with the top: the last row's 4dp padding + this 8dp = 12dp, then the line.
            Spacer(Modifier.height(8.dp))
            KOiLHorizontalDivider(Modifier.padding(horizontal = 16.dp))
        }
    }
}

/** A flow row split into two columns; [attention] makes "problem / changed" conclusions one step heavier than normal */
private data class HistorySides(val left: String, val right: String, val tone: Color, val attention: Boolean)

@Composable
private fun failedSuffix(count: Int): String =
    pluralStringResource(R.plurals.koil_pdb_hs_r_provinces_failed, count, count)

@Composable
private fun appendFailures(base: String, failed: Int): String =
    if (failed > 0) "$base · ${failedSuffix(failed)}" else base

@Composable
private fun writeSummaryText(summary: PriceDbWriteSummary): String? {
    val parts = buildList {
        if (summary.added > 0) add(stringResource(R.string.koil_pdb_hs_r_added_n, summary.added))
        if (summary.fixed > 0) add(stringResource(R.string.koil_pdb_hs_r_repaired_n, summary.fixed))
        if (summary.holding > 0) add(stringResource(R.string.koil_pdb_hs_r_holding_n, summary.holding))
    }
    val failed = summary.failedProvinces.size
    if (parts.isEmpty()) return if (failed > 0) failedSuffix(failed) else null
    return appendFailures(parts.joinToString(" · "), failed)
}

@Composable
private fun splitWriteSides(
    added: Int,
    fixed: Int,
    holding: Int,
    failed: Int,
    tone: Color,
    attention: Boolean,
    fallbackLeft: String,
    fallbackRight: String,
): HistorySides {
    val found = listOf(added, fixed, holding).count { it > 0 }
    if (found == 0) return HistorySides(fallbackLeft, appendFailures(fallbackRight, failed), tone, attention)
    val addedText = stringResource(R.string.koil_pdb_hs_r_added_n, added)
    val fixedText = stringResource(R.string.koil_pdb_hs_r_repaired_n, fixed)
    val holdingText = stringResource(R.string.koil_pdb_hs_r_holding_n, holding)
    return when {
        added > 0 && fixed == 0 && holding == 0 -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_added),
            appendFailures(stringResource(R.string.koil_pdb_hs_r_updated, added), failed),
            tone,
            attention,
        )
        fixed > 0 && added == 0 && holding == 0 -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_repaired),
            appendFailures(stringResource(R.string.koil_pdb_hs_r_repaired, fixed), failed),
            tone,
            attention,
        )
        holding > 0 && added == 0 && fixed == 0 -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_holding),
            appendFailures(stringResource(R.string.koil_pdb_hs_r_updated, holding), failed),
            tone,
            attention,
        )
        added > 0 && fixed > 0 && holding == 0 -> HistorySides(
            addedText,
            appendFailures(fixedText, failed),
            tone,
            attention,
        )
        added > 0 && holding > 0 && fixed == 0 -> HistorySides(
            addedText,
            appendFailures(holdingText, failed),
            tone,
            attention,
        )
        fixed > 0 && holding > 0 && added == 0 -> HistorySides(
            fixedText,
            appendFailures(holdingText, failed),
            tone,
            attention,
        )
        else -> HistorySides(
            "$addedText · $fixedText",
            appendFailures(holdingText, failed),
            tone,
            attention,
        )
    }
}

/**
 * The conclusion text of a flow row: each must fit on one row, so the short [koil_pdb_hs_*] set is used,
 * not the card face's full sentences (those carry notes like "(non-adjustment day, held)", which wrap into two rows at once).
 * The date keeps only MM-DD: the year already appeared in "version", repeating it row by row carries no information.
 */
@Composable
private fun historySides(
    outcome: PriceDbOutcome?,
    source: String? = null,
    summary: PriceDbWriteSummary? = null,
): HistorySides {
    val normal = MiuixTheme.colorScheme.onBackgroundVariant
    val good = KOiLColors.PriceDown
    val warn = KOiLColors.OutcomeWarning
    val failed = summary?.failedProvinces?.size ?: 0
    val summaryText = summary?.let { writeSummaryText(it) }
    return when (outcome) {
        null -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_ok),
            stringResource(R.string.koil_pdb_hs_r_new), normal, false,
        )
        PriceDbOutcome.Busy -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_busy),
            stringResource(R.string.koil_pdb_hs_r_busy), normal, false,
        )
        PriceDbOutcome.AutoUpdateOff -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_auto_off),
            stringResource(R.string.koil_pdb_hs_r_auto_off), normal, false,
        )
        is PriceDbOutcome.Throttled -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_throttle),
            stringResource(R.string.koil_pdb_hs_r_throttle, outcome.hours), normal, false,
        )
        PriceDbOutcome.NoProvince -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_locate),
            stringResource(R.string.koil_pdb_hs_r_no_province), warn, true,
        )
        is PriceDbOutcome.FetchFailed, is PriceDbOutcome.Failed -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_fetch),
            stringResource(R.string.koil_pdb_hs_r_failed), warn, true,
        )
        is PriceDbOutcome.SourceLagging -> HistorySides(
            // With a source code write it directly (youjia / xxapi); the generic "data source"
            // only says "one channel did not update", never which one - and that channel is exactly what the user must judge.
            source?.let { stringResource(R.string.koil_pdb_hs_l_lagging_source, it) }
                ?: stringResource(R.string.koil_pdb_hs_l_source),
            summaryText ?: if (outcome.repaired > 0) {
                stringResource(R.string.koil_pdb_hs_r_repaired_n, outcome.repaired)
            } else {
                stringResource(R.string.koil_pdb_hs_r_lag)
            },
            warn, true,
        )
        is PriceDbOutcome.UnchangedUnconfirmed -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_confirm),
            summaryText ?: appendFailures(stringResource(R.string.koil_pdb_hs_r_unconfirmed), failed),
            warn, true,
        )
        is PriceDbOutcome.WindowDay -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_window, outcome.date.takeLast(5)),
            summaryText ?: appendFailures(stringResource(R.string.koil_pdb_hs_r_window), failed),
            normal, false,
        )
        is PriceDbOutcome.Stranded -> {
            val right = when {
                summary != null && summary.total > 0 -> summaryText ?: stringResource(R.string.koil_pdb_hs_r_stranded)
                outcome.inserted > 0 -> stringResource(R.string.koil_pdb_hs_r_holding_n, outcome.inserted)
                else -> stringResource(R.string.koil_pdb_hs_r_stranded)
            }
            HistorySides(
                stringResource(R.string.koil_pdb_hs_l_stranded, outcome.date.takeLast(5)),
                right,
                warn,
                true,
            )
        }
        is PriceDbOutcome.Unchanged -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_checked, outcome.date.takeLast(5)),
            summaryText ?: appendFailures(stringResource(R.string.koil_pdb_hs_r_unchanged), failed),
            normal, false,
        )
        is PriceDbOutcome.RepairedOnly -> if (summary != null && summary.total > 0) {
            splitWriteSides(
                added = summary.added,
                fixed = summary.fixed,
                holding = summary.holding,
                failed = failed,
                tone = good,
                attention = true,
                fallbackLeft = stringResource(R.string.koil_pdb_hs_l_repaired),
                fallbackRight = stringResource(R.string.koil_pdb_hs_r_repaired, outcome.repaired),
            )
        } else {
            HistorySides(
                stringResource(R.string.koil_pdb_hs_l_repaired),
                stringResource(R.string.koil_pdb_hs_r_repaired, outcome.repaired), good, true,
            )
        }
        PriceDbOutcome.AlreadyAdjusted -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_already),
            summaryText ?: appendFailures(stringResource(R.string.koil_pdb_hs_r_already), failed),
            good, true,
        )
        is PriceDbOutcome.Updated -> if (outcome.legacy) {
            HistorySides(
                stringResource(R.string.koil_pdb_hs_l_updated),
                if (outcome.failedProvinces > 0) {
                    pluralStringResource(
                        R.plurals.koil_pdb_hs_r_updated_partial,
                        outcome.failedProvinces,
                        outcome.records,
                        outcome.failedProvinces,
                    )
                } else {
                    stringResource(R.string.koil_pdb_hs_r_updated, outcome.records)
                },
                good, true,
            )
        } else {
            splitWriteSides(
                added = summary?.added ?: outcome.added,
                fixed = summary?.fixed ?: outcome.fixed,
                holding = summary?.holding ?: outcome.holding,
                failed = if (summary != null) failed else outcome.failedProvinces,
                tone = good,
                attention = true,
                fallbackLeft = stringResource(R.string.koil_pdb_hs_l_updated),
                fallbackRight = stringResource(R.string.koil_pdb_hs_r_updated, outcome.records),
            )
        }
        PriceDbOutcome.NoNewRecords -> HistorySides(
            stringResource(R.string.koil_pdb_hs_l_ok),
            appendFailures(stringResource(R.string.koil_pdb_hs_r_new), failed), normal, false,
        )
    }
}
