package com.llpop.koil.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.llpop.koil.R
import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.ui.component.fontScaled
import com.llpop.koil.ui.component.KOiLGlassDialog
import com.llpop.koil.ui.component.KOiLHorizontalDivider
import com.llpop.koil.ui.screen.settings.SettingsUiState
import com.llpop.koil.ui.screen.settings.DiagnosticsChannels
import com.llpop.koil.ui.screen.settings.DiagnosticsHistory
import com.llpop.koil.ui.screen.settings.DiagnosticsStatusHeader
import com.llpop.koil.ui.screen.settings.HISTORY_VISIBLE_COMPACT
import com.llpop.koil.ui.screen.settings.SettingsViewModel
import com.llpop.koil.ui.theme.KOiLColors
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.SinkFeedback
import top.yukonga.miuix.kmp.utils.pressable
import com.llpop.koil.util.AppClock
import com.llpop.koil.util.PRICE_DB_STALE_DAYS
import com.llpop.koil.util.dataAgeDays
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.ui.component.icons.KOiLIcons

/**
 * Direction of the small corner badge on the period count: pure visual hint, not part of any statistic.
 * The value only comes from the current window ([SettingsViewModel.PriceDbStatus.windowStranded] / adjustWindowDelta).
 */
private enum class PdbTrend { UP, DOWN, FLAT }

/**
 * The "historical oil-price database" card (split out as M-07): library status, seed / top-up progress, manual update, auto-update switch.
 * Moved wholesale out of SettingsScreen's main function, behaviour unchanged.
 */
@Composable
internal fun PriceDbSection(
    viewModel: SettingsViewModel,
    uiState: SettingsUiState,
    /** When non-empty the right column's Record capsule is clickable: opens the price-adjustment record (detail) page. The settings page does not pass it, keeping it read-only. */
    onOpenRecords: (() -> Unit)? = null,
    /**
     * The trio passed by the home page when merging its "recent sync" card into this one: the card header (icon + title + recheck)
     * sits on top of the card, and the last two flows plus the two sources hang under the status row.
     * With all three left at default (the settings page does not pass them) this card is pixel-identical to before the merge.
     */
    syncHistory: List<SettingsViewModel.SyncLogEntry> = emptyList(),
    syncUpdating: Boolean = false,
    onRecheckSync: (() -> Unit)? = null,
) {
        // Merged mode: as long as the recheck entry is given it draws in merged form (then the header always exists).
        // An empty flow still keeps the header and both dividers, otherwise a whole chunk suddenly goes missing.
        val mergedSync = onRecheckSync != null
        // ===== Historical oil-price database (Web large-card layout) =====
            val priceDbStatus by viewModel.priceDbStatus.collectAsStateWithLifecycle()
            // The centred "net change this year" dialog popped by tapping the grid's main block
            var showYearAdjustDialog by remember { mutableStateOf(false) }
            // During a top-up, progress refreshes every 3 seconds (was 1). The ViewModel only recomputes when the row count changes,
            // and provinces that are "already covered, skipped" write nothing → progress sits on one number and looks stuck.
            // 3 s is enough to see it move; the ViewModel also guards against re-entry, so a timed-out query does not pile up.
            LaunchedEffect(priceDbStatus.seedState) {
                if (priceDbStatus.seedState == OilPriceDbSyncer.SeedState.RUNNING) {
                    while (true) {
                        delay(3000)
                        viewModel.loadPriceDbStatus()
                    }
                }
            }
            // —— This row (countdown + last check) shares one clock ——
            // Self-driven: it used to be computed once per recomposition, so sitting on the settings page across midnight never flipped to "open".
            // It starts only when the row has a next window day, sleeping to the next whole minute before updating (this is a 12sp subtitle,
            // its shortest step being "Y min"; a per-second tick would recompose 60 times a minute without changing a pixel).
            // Assign only after truncating to the minute: otherwise value is a new full-precision object every time and even identical adjacent minutes recompose.
            // Suspended while the page is invisible (Home pressed / backgrounded), no spinning in the background — bound to STARTED, not the composition.
            val lifecycleOwner = LocalLifecycleOwner.current
            val tickNow: java.time.LocalDateTime? =
                if (priceDbStatus.nextAdjustWindowDate != null) {
                    produceState(
                        initialValue = AppClock.nowLocal().withSecond(0).withNano(0),
                        key1 = priceDbStatus.nextAdjustWindowDate,
                    ) {
                        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                            // Align once on returning to the foreground: the block was cancelled during STOPPED and value froze at the moment of leaving;
                            // without an assignment first, "open" would show 0~60 s late.
                            value = AppClock.nowLocal().withSecond(0).withNano(0)
                            while (true) {
                                delay(60_000L - AppClock.millis() % 60_000L)
                                // Snapped to the whole minute: cross-midnight checks are equivalent (deadline is 00:00:00)
                                value = AppClock.nowLocal().withSecond(0).withNano(0)
                            }
                        }
                    }.value
                } else null
            val nowLocal = tickNow ?: AppClock.nowLocal()
            // todayLocal lets the progress bar compute "how far it has gone"

            // To the next window: the window day takes effect at 24:00 → the target is midnight after the window day
            // The full sentence is produced here (rather than a duration fed into a template): when the window has passed, that sentence must not carry
            // the "next adjustment date" prefix, otherwise it reads "next adjustment date — this window is already open", contradicting itself.
            val countdownText: String? = run {
                val d = priceDbStatus.nextAdjustWindowDate
                    ?: // No window ≥ today is known (the API archive has expired and the calendar has nothing for next year): close the segment with the
                    // "already open, awaiting release" sentence instead of going blank, and only when a window has in fact passed. Never a derived date.
                    return@run if (priceDbStatus.adjustWindowDate != null) {
                        stringResource(R.string.koil_pdb_countdown_passed)
                    } else {
                        null
                    }
                val target = runCatching { java.time.LocalDate.parse(d) }.getOrNull() ?: return@run null
                val deadline = target.plusDays(1).atStartOfDay()
                val now = nowLocal
                when {
                    // The effective moment has passed: the source has not rolled to the next window day yet, stop pushing "tonight 24:00" as a lie
                    !now.isBefore(deadline) -> stringResource(R.string.koil_pdb_countdown_passed)
                    // The three languages' "tonight 24:00 …" texts are each complete sentences, emitted as-is;
                    // feeding them into the countdown template would read "Next price change in Price change tonight at 24:00"
                    target == now.toLocalDate() -> stringResource(R.string.koil_pdb_countdown_today)
                    else -> {
                        val totalMin = java.time.Duration.between(now, deadline)
                            .toMinutes().coerceAtLeast(0)
                        val days = totalMin / (24 * 60)
                        val hours = (totalMin % (24 * 60)) / 60
                        val mins = totalMin % 60
                        val dur = when {
                            days > 0 -> stringResource(R.string.koil_pdb_dur_dh, days.toInt(), hours.toInt())
                            hours > 0 -> stringResource(R.string.koil_pdb_dur_hm, hours.toInt(), mins.toInt())
                            else -> stringResource(R.string.koil_pdb_dur_m, mins.toInt())
                        }
                        // Duration only: the absolute date is already written in full on the home page's price-forecast card header, repeating it here
                        // would push the status row's right segment against the card edge.
                        stringResource(R.string.koil_pdb_countdown, dur)
                    }
                }
            }

            // —— Status line (three states) + progress ——
            // Green = data is up to date; yellow = this window has a new adjustment the library does not have yet (pending sync / top-up); red = library not initialized.
            // Stranded runs its own green text: being stranded is not a "new adjustment", and "up to date" must not swallow that conclusion.
            val w1EffectiveShort: String = priceDbStatus.adjustWindowEffectiveDate?.takeLast(5)
                ?: priceDbStatus.adjustWindowDate?.takeLast(5) ?: ""
            // The library's own newest effective day. This, not the window calendar, is what "up to date" may be claimed from:
            // the window date comes from the schedule, so a library that failed to sync for weeks still produced a green "up to date".
            // Settled only: a future-dated row the source pre-announced (next window) would otherwise clamp the age to 0 and make
            // a library that has missed a whole cycle read as current.
            val latestSettled = priceDbStatus.latestSettledDate.ifBlank { priceDbStatus.latestDate }
            val latestShort = latestSettled.takeLast(5)
            val ageDays = dataAgeDays(nowLocal.toLocalDate(), latestSettled)
            val strandedKeptDate = priceDbStatus.strandedKeptDate
            val stateRed = priceDbStatus.total == 0
            val stateAmber = !stateRed && priceDbStatus.windowRecordMissing
            // Severe before mild: a stranded round still writes its effective day, so a newest row two weeks old means a whole
            // cycle is missing, which outranks "this window's change is not synced yet" — both are amber, only one line fits.
            val staleAge = ageDays?.takeIf { it >= PRICE_DB_STALE_DAYS }
            val stateStale = !stateRed && staleAge != null
            val stateColor = when {
                stateRed -> KOiLColors.Alert
                stateStale || stateAmber -> KOiLColors.OutcomeWarning
                else -> PriceDownColor
            }
            val stateText: String = when {
                stateRed -> stringResource(R.string.koil_pdb_state_empty)
                // The condition is spelled out here (rather than reusing stateStale) so that staleAge smart-casts to Int
                !stateRed && staleAge != null -> pluralStringResource(
                    R.plurals.koil_pdb_state_stale,
                    staleAge,
                    latestShort.ifBlank { "—" },
                    staleAge,
                )
                stateAmber -> stringResource(R.string.koil_pdb_state_pending, w1EffectiveShort.ifBlank { "—" })
                priceDbStatus.windowStranded ->
                    stringResource(R.string.koil_pdb_state_stranded, strandedKeptDate ?: w1EffectiveShort)
                // Green only when the library can back it up: the date shown is the newest row, falling back to the window day
                // solely for a library whose date could not be parsed, which the stale branch above never covered.
                latestShort.isNotBlank() || w1EffectiveShort.isNotBlank() ->
                    stringResource(R.string.koil_pdb_state_fresh, latestShort.ifBlank { w1EffectiveShort })
                else -> stringResource(R.string.koil_pdb_not_checked)
            }
            // Progress = previous window effective → next window effective. If either end lacks a date, draw no bar (text only);
            // drawing a full bar from a guessed date is more of a lie than drawing nothing.
            val progressFraction: Float? = run {
                val start = priceDbStatus.adjustWindowEffectiveDate
                    ?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
                    ?: return@run null
                val next = priceDbStatus.nextAdjustWindowDate
                    ?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
                    ?: return@run null
                val end = next.plusDays(1)
                val totalMs = java.time.temporal.ChronoUnit.MILLIS
                    .between(start.atStartOfDay(), end.atStartOfDay())
                if (totalMs <= 0) return@run null
                val doneMs = java.time.temporal.ChronoUnit.MILLIS
                    .between(start.atStartOfDay(), nowLocal)
                (doneMs.toDouble() / totalMs).coerceIn(0.0, 1.0).toFloat()
            }

            // Vertical spacing between blocks in the card: taken straight from the official row's vertical insideMargin (12dp),
            // rather than inventing another number. That way the block spacing shares its source with the gaps between the official rows "auto-update" / "API",
            // so the card has only one row rhythm and no section is loose while another is tight.
            val rowGap = with(androidx.compose.ui.platform.LocalDensity.current) {
                BasicComponentDefaults.InsideMargin.calculateTopPadding()
            }
            // The pill height is derived from this old fixed value: (150 − 2×8)/3 ≈ 44.67dp,
            // pixel-identical to a single item in the "latest price" card's right column. The upper block no longer consumes it (cardMainHeight decides now),
            // so it is kept only as "the base of that original geometry"; do not use it to compute the whole card height.
            val CardGridHeight = 150.dp
            // Row spacing inside the grid: the finalized mock is 7dp. It is one step tighter than the card's block spacing (12dp),
            // so the gaps between the three capsules are not stretched apart — after tightening the capsules get taller: that is "narrower gaps", not "taller blocks".
            // The left main block's three rows use the same value, the two side slots stay equal height and the rows do not misalign.
            val gridGap = 7.dp
            // The upper block ("2026 adjustments + 23") takes its height from content and no longer stretches to 150dp:
            // the left column's two rows take 41dp (the glyph height of 46sp digits), 18dp padding above and below → 77dp.
            // 65dp (12dp above and below) looked almost edge-to-edge on device, too tight; the original 97.3dp left 28dp empty on both sides.
            // 77 is the step between them, and still not the same height as the "latest price" card's right column —
            // the two cards' grids were never the same thing (one 1+3 vertical, one 1+3 horizontal), so they need not both reach 150.
            val cardMainHeight = fontScaled(77.dp)
            Column {
                // Card header after merging "recent sync": the former standalone card's header row plus the line under it move to the card top,
                // so every section of this card uses the same divider grammar (one line under the header, one under status→flow, one under flow→sources).
                if (mergedSync) {
                    DiagnosticsStatusHeader(
                        status = priceDbStatus,
                        updating = syncUpdating,
                        onRecheck = onRecheckSync,
                    )
                    KOiLHorizontalDivider(Modifier.padding(horizontal = 16.dp))
                }
                // Bottom padding equals the card's block spacing: the distance from the button to the last row = the button's distance to the block above,
                // so the card bottom never has the "button stuck on the corner" feel.
                // The merged version's bottom holds the two sources (with their own 13dp bottom padding); 12dp is not added here, or the source row sits too loose from the card bottom.
                Column(
                    modifier = Modifier.padding(
                        start = 16.dp,
                        end = 16.dp,
                        bottom = if (mergedSync) 0.dp else rowGap,
                    ),
                ) {
                    // —— Completeness gap hint (provinces not fully covered by top-up, red warning) ——
                    // Requires total > 0 — when the library is completely empty the grid already reads 0 and "database (to be checked)",
                    // and piling on "31 provinces not fully fetched" would flash for the first seconds after a fresh install with duplicated information.
                    if (priceDbStatus.incompleteProvinceCount > 0 && priceDbStatus.total > 0) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = pluralStringResource(R.plurals.koil_pdb_incomplete, priceDbStatus.incompleteProvinceCount, priceDbStatus.incompleteProvinceCount),
                            fontSize = KOiLType.BodySmall,
                            color = KOiLColors.Alert,
                        )
                        // Wording by real top-up state — not a constant "topping up in the background, auto-refresh when done",
                        // because once the retry budget is exhausted nothing is running, and constant text makes the user wait on a fake progress.
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = when (priceDbStatus.seedState) {
                                OilPriceDbSyncer.SeedState.RUNNING -> stringResource(
                                    R.string.koil_pdb_seeding_progress,
                                    priceDbStatus.seedDone,
                                    priceDbStatus.seedTotal,
                                )
                                OilPriceDbSyncer.SeedState.WAITING -> stringResource(R.string.koil_pdb_seeding_waiting)
                                OilPriceDbSyncer.SeedState.GAVE_UP ->
                                    if (priceDbStatus.seedFailedCount > 0) {
                                        pluralStringResource(R.plurals.koil_pdb_seeding_failed, priceDbStatus.seedFailedCount, priceDbStatus.seedFailedCount)
                                    } else {
                                        stringResource(R.string.koil_pdb_seeding)
                                    }
                                else -> stringResource(R.string.koil_pdb_seeding)
                            },
                            fontSize = KOiLType.CaptionLarge,
                            color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.8f),
                        )
                    }
                    // The grid's top padding from the card top uses rowGap (12dp): on device the block top to card top measured ≈13dp
                    // (1dp card stroke + 12dp), the same step as the header container's top=13dp, so no separate number is needed.
                    // Do not lower it further — at 8dp the block almost sits on the card's rounded top, tighter than the header.
                    Spacer(Modifier.height(rowGap))

                    // —— Statistics: one main block above, three below ——
                    // Layout: the upper block spans the width telling "this year's harvest" (two description rows on the left + 46sp period count on the right),
                    // the three equal-width capsules below tell "coverage" horizontally. The home page's latest-price card is "main left, three right",
                    // this card becomes "main above, three below"; the two cards no longer share one skeleton;
                    // the capsules' height, padding and corners still derive from that card's right column, no second set of dimensions introduced.
                    // Total height no longer reaches 150dp: upper block 65dp by content + 8dp gap + three bars 44.67dp ≈ 118dp.
                    // The gap is 8dp, the same value as the two gaps between the three horizontal bars, so the block has only one gap size.
                    val gridInteraction = remember { MutableInteractionSource() }
                    val gridPressFeedback = remember { SinkFeedback() }
                    // Row 2: only "which months are covered" + "how many periods this year".
                    // The year is carried by row 1 (2026 adjustments) and the collected period count by the big number on the right;
                    // writing them again here would read as two sets of numbers (2026 twice, 24 twice).
                    val monthNum: (String) -> String = { it.takeLast(2).trimStart('0').ifBlank { "0" } }
                    val sameYear = priceDbStatus.mainFirstMonth.take(4) == priceDbStatus.mainLastMonth.take(4)
                    val spanLabel = when {
                        // Same year: both ends keep only the month (Jan → Dec)
                        priceDbStatus.mainWindowTotal > 0 && sameYear -> pluralStringResource(
                            R.plurals.koil_pdb_main_span,
                            priceDbStatus.mainWindowTotal,
                            monthNum(priceDbStatus.mainFirstMonth),
                            monthNum(priceDbStatus.mainLastMonth),
                            priceDbStatus.mainWindowTotal,
                        )
                        // Cross-year: both ends write the full year, never trimmed to "Dec → Jan" which reverses the order
                        priceDbStatus.mainWindowTotal > 0 -> pluralStringResource(
                            R.plurals.koil_pdb_main_span_cross,
                            priceDbStatus.mainWindowTotal,
                            priceDbStatus.mainFirstMonth,
                            priceDbStatus.mainLastMonth,
                            priceDbStatus.mainWindowTotal,
                        )
                        sameYear -> stringResource(
                            R.string.koil_pdb_main_span_short,
                            monthNum(priceDbStatus.mainFirstMonth),
                            monthNum(priceDbStatus.mainLastMonth),
                        )
                        else -> stringResource(
                            R.string.koil_pdb_main_span_cross_short,
                            priceDbStatus.mainFirstMonth,
                            priceDbStatus.mainLastMonth,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(cardMainHeight)
                            // Press feedback: the official SinkFeedback (the whole block sinks slightly), not a self-drawn scale.
                            // The same pressable primitive as the site-wide CardSegment / glass capsule;
                            // clickable's indication must be null, otherwise a second system ripple is stacked on.
                            //
                            // Order: pressable must come before clip. pressable adds a graphicsLayer scale to the block;
                            // with clip outside it that layer re-clips by its own rectangle and the press turns into a square (measured on device).
                            // With clip inside, the press always stays rounded.
                            .pressable(
                                interactionSource = gridInteraction,
                                indication = gridPressFeedback,
                                delay = null,
                            )
                            .clip(RoundedCornerShape(14.dp))
                            .background(MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.055f))
                            // The whole block is data display, a tap should not pop anything (mis-tap cost too high):
                            // changed to "long-press shows the net change this year", and pressable's Sink feedback stays.
                            .combinedClickable(
                                interactionSource = gridInteraction,
                                indication = null,
                                onLongClickLabel = stringResource(R.string.koil_pdb_year_dialog_open),
                                onLongClick = { showYearAdjustDialog = true },
                                onClick = {},
                            )
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Left: two description rows. Row 1 is the year basis, row 2 merges the "start / end months"
                        // formerly pinned at both ends and "collected N/M" into one sentence — the vertical layout has no third row slot,
                        // so the two pieces must share a row, otherwise the upper block gains a row and the total height breaks.
                        // The left column's two rows are glued to the glyph of "23", not its line box: the number is 46sp with a 60dp line height,
                        // the glyph leaves about 9.5dp blank above and below inside the box. If the column height were 60dp, SpaceBetween would only push
                        // the rows to that line box's edges, and visually each row shrinks inward, looking aligned to the middle of 23
                        // — that is why neither the top nor the bottom was glued before.
                        // So the column height takes the glyph height ≈ 41dp (60 − 2×9.5), and each row's line height equals its font size
                        // (the line box no longer exceeds the glyph by half a line): row 1's glyph top then really presses on 23's glyph top,
                        // and row 2's glyph bottom really presses on 23's glyph bottom.
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .height(fontScaled(41.dp)),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = KOiLIcons.Schedule,
                                    contentDescription = null,
                                    tint = KOiLColors.Primary,
                                    modifier = Modifier.size(14.dp),
                                )
                                // The icon shape itself has some whitespace inside its 14dp box; laid out at the nominal 6dp
                                // it visually reads as 10dp apart, so it is reduced to 3dp: glyph edge to text edge about 6dp.
                                Spacer(Modifier.width(3.dp))
                                Text(
                                    text = if (priceDbStatus.mainPeriods > 0) {
                                        stringResource(R.string.koil_pdb_main_label_year, priceDbStatus.mainYear)
                                    } else {
                                        stringResource(R.string.koil_pdb_main_label_plain)
                                    },
                                    fontSize = KOiLType.BodySmall,
                                    // Line height reduced to the font size: the line box no longer exceeds the glyph by half a line, row 1's top is the text top.
                                    lineHeight = KOiLType.BodySmall,
                                    // Row 1 is the "year basis" title position, in primary text colour; row 2 is the supplementary note,
                                    // left at onBackgroundVariant. With both rows the same grey there is only a size difference, no hierarchy.
                                    color = MiuixTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                )
                            }
                            Text(
                                text = if (priceDbStatus.mainPeriods <= 0) {
                                    stringResource(R.string.koil_pdb_main_empty)
                                } else {
                                    spanLabel
                                },
                                fontSize = KOiLType.CaptionLarge,
                                // As the row above: line height = font size, so row 2's bottom is the text bottom.
                                lineHeight = KOiLType.CaptionLarge,
                                color = MiuixTheme.colorScheme.onBackgroundVariant,
                                maxLines = 1,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        // Right: the period count (the number and the period word share one baseline: two SpanStyles in one Text;
                        // with two Texts each carrying its own size / line height the glyph bottoms differ by a few dp, which on device reads as the period word dropping).
                        val numberColor = MiuixTheme.colorScheme.onBackground
                        val unitColor = MiuixTheme.colorScheme.onBackgroundVariant
                        val unit = stringResource(R.string.koil_pdb_period_unit)
                        // The badge reflects only "this window's actual direction", sharing its basis with the status row below:
                        // stranded = really stranded (the library's record for that window is marked isStranded);
                        // delta = the gap between this window's 92# and the previous non-stranded record. When the previous record is missing, draw nothing rather than showing flat.
                        val trend: PdbTrend? = when {
                            priceDbStatus.windowRecordMissing -> null
                            priceDbStatus.windowStranded -> PdbTrend.FLAT
                            else -> {
                                val d = priceDbStatus.adjustWindowDelta
                                when {
                                    d == null -> null
                                    d > 1e-6 -> PdbTrend.UP
                                    d < -1e-6 -> PdbTrend.DOWN
                                    else -> PdbTrend.FLAT
                                }
                            }
                        }
                        val trendColor: androidx.compose.ui.graphics.Color? = when (trend) {
                            PdbTrend.UP -> KOiLColors.PriceUp
                            PdbTrend.DOWN -> KOiLColors.PriceDown
                            PdbTrend.FLAT -> unitColor
                            null -> null
                        }
                        // The triangle is pure visual; the screen reader must read the direction word, otherwise only "24 periods" remains
                        val trendA11y: String? = when (trend) {
                            PdbTrend.UP -> pluralStringResource(
                                R.plurals.koil_pdb_main_a11y_up,
                                priceDbStatus.mainPeriods,
                                priceDbStatus.mainPeriods,
                            )
                            PdbTrend.DOWN -> pluralStringResource(
                                R.plurals.koil_pdb_main_a11y_down,
                                priceDbStatus.mainPeriods,
                                priceDbStatus.mainPeriods,
                            )
                            PdbTrend.FLAT -> pluralStringResource(
                                R.plurals.koil_pdb_main_a11y_flat,
                                priceDbStatus.mainPeriods,
                                priceDbStatus.mainPeriods,
                            )
                            null -> null
                        }
                        // The number and the period word share a baseline, but are split into two Texts: the badge must be drawn above the period word;
                        // if it still hung behind the number like a superscript character, it would take horizontal space and squeeze the whole 24 left by 42px,
                        // and the horizontal line would seem to hover over the period word's head (rather than on 24's right shoulder).
                        Row(
                            modifier = if (trendA11y != null) {
                                Modifier.clearAndSetSemantics { contentDescription = trendA11y }
                            } else {
                                Modifier
                            },
                        ) {
                            Text(
                                text = priceDbStatus.mainPeriods.toString(),
                                fontSize = KOiLType.DisplayXXLarge,
                                fontWeight = FontWeight.SemiBold,
                                // 46sp number with letter spacing tightened by 0.8sp: a three-digit period count must fit the fixed-width block
                                letterSpacing = (-0.8).sp,
                                color = numberColor,
                                // Line height given as the glyph's real height (a 46sp system font line height is about 60sp);
                                // below that Text still takes the line height and clips the glyph bottom.
                                lineHeight = KOiLLineHeight.LineSixty,
                                maxLines = 1,
                                modifier = Modifier.alignByBaseline(),
                            )
                            Text(
                                text = unit,
                                fontSize = KOiLType.Subtitle,
                                // Line height reduced to the font size: the layout box no longer exceeds the glyph by half a line, so the badge's landing point is easy to compute
                                lineHeight = KOiLType.Subtitle,
                                color = unitColor,
                                maxLines = 1,
                                modifier = Modifier
                                    .alignByBaseline()
                                    .padding(start = 4.dp)
                                    .then(
                                        if (trendColor == null) Modifier else Modifier.drawWithContent {
                                            drawContent()
                                            val cx = size.width / 2f
                                            // The 24 glyph is about 41dp high and the period word about 14dp (measured 123 / 48px on a 3.5x screen),
                                            // half their difference is about 11dp — the badge lands at the midpoint of "the part where the number exceeds the word".
                                            val cy = -11.dp.toPx()
                                            when (trend) {
                                                PdbTrend.UP, PdbTrend.DOWN -> {
                                                    val hw = 4.dp.toPx()
                                                    val hh = 3.5.dp.toPx()
                                                    val path = Path().apply {
                                                        if (trend == PdbTrend.UP) {
                                                            moveTo(cx, cy - hh)
                                                            lineTo(cx + hw, cy + hh)
                                                            lineTo(cx - hw, cy + hh)
                                                        } else {
                                                            moveTo(cx, cy + hh)
                                                            lineTo(cx + hw, cy - hh)
                                                            lineTo(cx - hw, cy - hh)
                                                        }
                                                        close()
                                                    }
                                                    drawPath(path, trendColor)
                                                }
                                                else -> drawRect(
                                                    color = trendColor,
                                                    topLeft = Offset(cx - 4.dp.toPx(), cy - 0.75.dp.toPx()),
                                                    size = Size(8.dp.toPx(), 1.5.dp.toPx()),
                                                )
                                            }
                                        },
                                    ),
                            )
                        }
                    }

                    // The gap from the upper block to the three bars uses the same value as the two gaps between them (8dp):
                    // of the block's three gap kinds only 8dp remains, reading as "one block above + a row of three cells" rather than four loose blocks.
                    Spacer(Modifier.height(8.dp))

                    // —— The three below: equal-width horizontal, bar height the exact same geometry as the home page's right column ——
                    // height (150 − 2×8)/3 ≈ 44.67dp, gap 8dp, pixel-identical to the "latest price" card's right column;
                    // one horizontal, one vertical, same bar height, so the two cards share the same vertical rhythm.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height((fontScaled(CardGridHeight) - fontScaled(16.dp)) / 3),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StatPillItem(
                            icon = KOiLIcons.Location,
                            label = stringResource(R.string.koil_pdb_provinces),
                            value = priceDbStatus.provinceCount,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                        StatPillItem(
                            icon = KOiLIcons.FuelPump,
                            label = stringResource(R.string.koil_pdb_grades),
                            value = priceDbStatus.gradeCount,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                        StatPillItem(
                            icon = KOiLIcons.Data,
                            label = stringResource(R.string.koil_pdb_records),
                            value = priceDbStatus.total,
                            onClick = onOpenRecords,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }

                    Spacer(Modifier.height(rowGap))

                    // —— Progress bar + status line (the dot colour is the status colour) ——
                    if (progressFraction != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.13f)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(progressFraction)
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(KOiLColors.Primary),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(stateColor),
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = stateText,
                            fontSize = KOiLType.BodySmall,
                            fontWeight = FontWeight.Medium,
                            color = stateColor,
                            maxLines = 1,
                            // English runs much longer than Chinese on this row; clipping mid-glyph reads as broken text,
                            // an ellipsis at least says the sentence continues.
                            overflow = TextOverflow.Ellipsis,
                            // Fills the remaining width: only then can the right segment reach the card's content right padding,
                            // aligning with the right capsule's right end. With fill=false the left text took only its own width,
                            // and the remaining blank was counted into the right segment's "column", so the right segment was always short.
                            modifier = Modifier.weight(1f),
                        )
                        // On a narrow screen (360dp) the two segments crowd: the left has priority to keep the status conclusion,
                        // and gives way to the status text before the whole countdown sentence may wrap (that is how weight fill=false is used).
                        // The right side mirrors the left: the same dot, but in primary colour — the left dot tells "data health" (green / yellow / red),
                        // the right one only says "the next adjustment is a schedule"; the two meanings do not share one colour.
                        if (countdownText != null) {
                            Spacer(Modifier.width(8.dp))
                            // The right segment is no longer given column weight: it closes on its content width, its right edge being the Row's right edge.
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(KOiLColors.Primary),
                                )
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    text = countdownText,
                                    fontSize = KOiLType.CaptionLarge,
                                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.End,
                                )
                            }
                        }
                    }

                    // Row 1 (window conclusion) and row 2 (countdown + last check) have been folded into the status line and the "diagnostics & sync" page:
                    // the card face keeps only one conclusion + one countdown, avoiding three places on one screen saying "is the data fresh".

                    // —— Row 3: last check conclusion (failures only) ——
                    // "Last check 21:44" alone does not tell what happened: stored, stranded, source lagging and skipped,
                    // or plainly failed. But the normal "stored / no change / stranded" is already expressed by rows 1 + 2; repeating it
                    // is just noise; the skipped / doubtful kinds (source lagging, possible no change, window day) only say "nothing was done this time",
                    // their conclusion already lands on the next card's "verification skipped · time", so the card face no longer takes a row.
                    // So only failures stay here (amber ⚠): a failure needs the user (change network, retry later),
                    // a skip is the system having handled it, nothing for the user. Normally two rows, a third appears only on real errors.
                    val lastOutcome = priceDbStatus.lastOutcome
                    val presentation = lastOutcome?.let { presentOutcome(it) }
                    if (presentation != null && presentation.tier == OutcomeTier.WARNING && presentation.text != null) {
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = KOiLIcons.Warning,
                                contentDescription = null,
                                tint = KOiLColors.OutcomeWarning,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = presentation.text,
                                fontSize = KOiLType.BodySmall,
                                lineHeight = KOiLLineHeight.LineFifteen,
                                color = KOiLColors.OutcomeWarning,
                            )
                        }
                    }
                    // Leave one block gap between the status row and the line below: a line glued to text looks like an underline,
                    // only after 12dp blank does it read as "the next section starts", the same rhythm as the standalone card's line under the header.
                    if (mergedSync) {
                        Spacer(Modifier.height(rowGap))
                    }
                }
                // —— The merged lower half: last two flows → one divider → two sources ——
                // Both sections bring their own horizontal 16dp, so they hang outside the inner layer (already carrying 16dp padding).
                // One line above and below the flows: above separates them from the status row, below from the sources, so the three sections are flush peers.
                if (mergedSync) {
                    DiagnosticsHistory(
                        entries = syncHistory,
                        visibleMax = HISTORY_VISIBLE_COMPACT,
                        bottomDivider = true,
                    )
                    DiagnosticsChannels(priceDbStatus, showDivider = false)
                }
            }
            // The annual change popped by tapping the grid: the official centred form (largeScreen = true → scale fade-in, screen-centred).
            // The content is only two segments, no title and no buttons needed — tap the scrim or use the back gesture to dismiss.
            if (showYearAdjustDialog) {
                KOiLGlassDialog(
                    show = true,
                    onDismissRequest = { showYearAdjustDialog = false },
                    largeScreen = true,
                ) {
                    MainYearAdjustContent(priceDbStatus)
                }
            }
}

/**
 * The lower half of the "price database" row, its own card: diagnostics entry + auto-update.
 *
 * Kept apart from the data card because the two things differ in nature: above is "the data in the library", here is "how to maintain it";
 * crammed into one card, scrolling to the bottom would suggest the grid, buttons and switches are the same layer of information.
 */