package com.llpop.koil.ui.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults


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
            val presentation = rememberPriceDbPresentation(priceDbStatus)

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
                    PdbIncompleteHint(priceDbStatus)
                    // The grid's top padding from the card top uses rowGap (12dp): on device the block top to card top measured ≈13dp
                    // (1dp card stroke + 12dp), the same step as the header container's top=13dp, so no separate number is needed.
                    // Do not lower it further — at 8dp the block almost sits on the card's rounded top, tighter than the header.
                    Spacer(Modifier.height(rowGap))

                    PdbStatsGrid(
                        status = priceDbStatus,
                        mainBlockHeight = cardMainHeight,
                        onOpenRecords = onOpenRecords,
                        onLongPress = { showYearAdjustDialog = true },
                    )

                    // The gap from the upper block to the three bars uses the same value as the two gaps between them (8dp):
                    // of the block's three gap kinds only 8dp remains, reading as "one block above + a row of three cells" rather than four loose blocks.
                    Spacer(Modifier.height(8.dp))

                    PdbStatPills(
                        status = priceDbStatus,
                        pillHeight = (fontScaled(CardGridHeight) - fontScaled(16.dp)) / 3,
                        onOpenRecords = onOpenRecords,
                    )

                    Spacer(Modifier.height(rowGap))

                    PdbStatusLine(
                        progressFraction = presentation.progressFraction,
                        stateColor = presentation.stateColor,
                        stateText = presentation.stateText,
                        countdownText = presentation.countdownText,
                    )

                    PdbLastOutcomeRow(priceDbStatus)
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