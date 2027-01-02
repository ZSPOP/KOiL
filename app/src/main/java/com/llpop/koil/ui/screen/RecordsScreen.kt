package com.llpop.koil.ui.screen

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.animation.CapturedAnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.llpop.koil.util.AppClock
import com.llpop.koil.R
import com.llpop.koil.ui.component.CardItem
import com.llpop.koil.ui.component.groupedCardItems
import com.llpop.koil.ui.component.KOiLHorizontalDivider
import com.llpop.koil.ui.component.pageScrollModifiers
import com.llpop.koil.ui.component.KOiLScreenScaffold
import com.llpop.koil.ui.component.pageContentPadding
import com.llpop.koil.data.ocr.OcrBackfillDraft
import com.llpop.koil.domain.logic.ConsumptionStatus
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.ui.screen.records.RecordsViewModel
import com.llpop.koil.ui.theme.KOiLColors
import kotlin.math.abs
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassIconButton
import com.llpop.koil.ui.component.LocalWallpaperBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.component.KOiLListSheet
import com.llpop.koil.ui.component.blur.rememberBlurBackdrop
import com.llpop.koil.ui.component.KOiLSegmentedTabRow
import com.llpop.koil.ui.component.KOiLSpace
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.llpop.koil.ui.component.icons.KOiLIcons



/**
 * Records page (aligned with the web mobile version)
 * - six metrics in a 2×2 grid (with icons + vs last period)
 * - trend analysis: a dual-axis line chart (left axis fuel economy L/100km, right axis cost per km)
 * - anomaly card (empty state + an "N fuellings" badge at the top right)
 * - fuelling history: grouped by month + the three-part record card (capsule / range / core three columns with month-over-month / secondary three columns)
 * - swipe left for actions (edit blue / delete red) + a back-to-top button at the bottom right
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RecordsScreen(
    modifier: Modifier = Modifier,
    bottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
    onNavigateToAdd: (() -> Unit)? = null,
    /** Tap the monthly index row: open that month's detail (argument yyyy-MM) */
    onOpenMonth: (String) -> Unit = {},
    /** One-shot OCR handoff consumed when this page is ready to open the backfill sheet. */
    backfillRequest: OcrBackfillDraft? = null,
    onBackfillRequestConsumed: () -> Unit = {},
    viewModel: RecordsViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // A separate dialog state flow — dialog input only recomposes the dialog, never the list / grid / trend chart
    val dlg by viewModel.dialogState.collectAsStateWithLifecycle()

    LaunchedEffect(backfillRequest) {
        val request = backfillRequest ?: return@LaunchedEffect
        viewModel.openBackfill(ocrPrefill = request)
        onBackfillRequestConsumed()
    }

    // The whole page renders lazily through a LazyColumn and only visible history items compose; no manual per-month paging (visibleMonths) is needed
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showBackToTop by remember { mutableStateOf(false) }
    // At the bottom (when the list can no longer scroll forward) the button does not retract but drops to semi-transparent and stays tappable:
    // the amount / unit price at the last card's bottom right is not covered by a solid circle, and the user keeps one-tap return to the top
    val atListBottom by remember(listState) { computedStateOf { !listState.canScrollForward } }
    // Tapping the anomaly card → the anomaly detail dialog
    var showAbnormalDetail by remember { mutableStateOf(false) }


    // snapshotFlow watches the LazyList scroll position and updates state only when "show back to top" flips,
    // rather than LaunchedEffect(scrollState.value) firing on every pixel change.
    LaunchedEffect(listState) {
        snapshotFlow {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 300
        }
            .distinctUntilChanged()
            .collect { showBackToTop = it }
    }

    // Two-level grouping year → month, recomputed only when records change, not groupBy on every recomposition.
    // take(4)/take(7) rather than substring: CSV / backup / legacy data may contain short dates or empty strings,
    // and substring would throw during composition, reliably crashing the overview page in a way the user cannot recover from themselves.
    // Years are sorted by string descending (yyyy lexicographic order equals chronological order), with empty / short dates last.
    val yearGroups = remember(uiState.records) {
        uiState.records
            .groupBy { it.record.reoilDate.take(4) }
            .map { (yearKey, yearRecords) ->
                yearKey to yearRecords.groupBy { it.record.reoilDate.take(7) }.toList()
            }
            .sortedByDescending { it.first }
    }
    // Only the current year is expanded by default (the month index does not fit two years on a screen); years the user tapped are recorded as explicit overrides;
    // page-level state, not persisted across sessions — every visit starts at "this year expanded, previous years collapsed".
    val currentYearKey = remember { AppClock.today().year.toString() }
    val yearExpandOverride = remember { mutableStateMapOf<String, Boolean>() }
    fun isYearExpanded(yearKey: String) = yearExpandOverride[yearKey] ?: (yearKey == currentYearKey)
    // The trend renders as a sparkline inside the summary card, with no grade filter capsules — the page always opens on "all"
    LaunchedEffect(Unit) {
        if (uiState.trendGrade != "all") viewModel.setTrendGrade("all")
    }

    val rangeLabels = listOf(
        "3m" to stringResource(R.string.koil_rec_range_3m),
        "6m" to stringResource(R.string.koil_rec_range_6m),
        "year" to stringResource(R.string.koil_rec_range_year),
        "all" to stringResource(R.string.koil_rec_range_all),
    )


    val pageBackdrop = rememberBlurBackdrop()
    KOiLScreenScaffold(
        title = stringResource(R.string.koil_nav_records),
        modifier = modifier,
        backdrop = pageBackdrop,
        listState = listState,
        // The back-to-top button sits in the overlay: that layer is outside the backdrop recording tree and samples overlayBackdrop
        // (wallpaper + content + top bar, three layers composed). Placed in content, the button would be inside the pageBackdrop
        // recording tree and sampling its own layer crashes, so null can only be passed — and the glass degrades to a fill + edge.
        overlay = { overlayBackdrop, _, _ ->
            Box(Modifier.fillMaxSize()) {
                // Back-to-top button — icon form + fade / scale animation + smart scrolling.
                // Vertical position = bottom bar padding + 16.dp (the button is 44dp); at the bottom it drops to alpha 0.4 (still tappable).
                // Smart scrolling: with the visible item index > 60 it first scrollToItem near the top, then finishes with a short animation to 0.
                CapturedAnimatedVisibility(
                    visible = showBackToTop,
                    enter = fadeIn() + scaleIn(initialScale = 0.6f),
                    exit = fadeOut() + scaleOut(targetScale = 0.6f),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = bottomPadding + 16.dp),
                ) {
                    GlassIconButton(
                        onClick = {
                            scope.launch {
                                if (listState.firstVisibleItemIndex > 60) {
                                    listState.scrollToItem(60)
                                }
                                listState.animateScrollToItem(0)
                            }
                        },
                        backdrop = overlayBackdrop,
                        size = 44.dp,
                    ) {
                        Icon(
                            // The official single-chevron upward PageUp: a single chevron for returning to the top,
                            // while ExpandLess is the two-chevron collapse glyph and reads as a fold control when used for scroll-to-top
                            imageVector = KOiLIcons.PageUp,
                            contentDescription = stringResource(R.string.koil_back_to_top),
                            // Fading dims the icon colour rather than the whole button: Modifier.alpha() gives the glass button an off-screen
                            // buffer, and blur sampling plus the edge composite inside that rectangular layer, exposing a square grey base
                            // (only visible when it drops to 0.4 at the bottom). The same draw path as the back-entry panel's ✕/✓.
                            tint = MiuixTheme.colorScheme.onSurface.copy(
                                alpha = if (atListBottom) 0.4f else 1f,
                            ),
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }
        },
    ) { innerPadding, topPadding, scrollBehavior, pageBackdrop ->
        Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .pageScrollModifiers(
                    enableScrollEndHaptic = true,
                    showTopAppBar = true,
                    topAppBarScrollBehavior = scrollBehavior,
                ),
            // Bottom padding goes through contentPadding; horizontal margins come from the card component itself (the same idiom as the add and settings pages)
            // bottom takes only the bottom bar slot height, consistent with the add and settings pages
            overscrollEffect = null,
            contentPadding = pageContentPadding(innerPadding, extraBottom = bottomPadding),
        ) {

            // The range filter: its own row outside the card, 12dp horizontally to line up with the cards' outer margin, glass material unchanged
            item(key = "ov_range") {
                val rangeIndex = rangeLabels.indexOfFirst { it.first == uiState.range }.coerceAtLeast(0)
                KOiLSegmentedTabRow(
                    tabs = rangeLabels.map { it.second },
                    selectedIndex = rangeIndex,
                    onSelect = { idx -> viewModel.setRange(rangeLabels[idx].first) },
                    // The sampling basis matches grouped glass cards: only the wallpaper layer is sampled; with the wallpaper off it falls back to the gauze track
                    // and never to the page recording layer (this row lives inside that layer, and sampling itself would ghost or break)
                    backdrop = LocalWallpaperBackdrop.current,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                )
            }

            // Six metrics / trend: one card per group
            groupedCardItems(
                keyPrefix = "ov_summary",
                outerBottomPadding = 12.dp,
                items = listOf(
                    CardItem("summary") {
                        SummaryGrid(
                    uiState = uiState,
                    // Without anomalies "fuel economy is stable" folds into the summary card's bottom rather than taking a card of its own
                    stableNote = if (uiState.abnormalRecords.isEmpty()) {
                        stringResource(
                            when (uiState.range) {
                                "year" -> R.string.koil_rec_stable_year
                                "6m" -> R.string.koil_rec_stable_6m
                                "3m" -> R.string.koil_rec_stable_3m
                                else -> R.string.koil_rec_stable_all
                            }
                        )
                    } else {
                        null
                    },
                        )
                    },
                ),
            )

            // The anomaly card: it only takes place when anomalies really exist; the whole card is tappable to see details
            if (uiState.abnormalRecords.isNotEmpty()) {
                groupedCardItems(
                    keyPrefix = "ov_abnormal",
                    outerBottomPadding = 12.dp,
                        items = listOf(
                        CardItem("abnormal") {
                            AbnormalAlertCard(
                        count = uiState.abnormalRecords.size,
                        peakConsumption = uiState.abnormalRecords.mapNotNull { it.oilConsumption }.maxOrNull(),
                        latestConsumption = uiState.abnormalRecords
                            .maxByOrNull { it.record.reoilDate }?.oilConsumption,
                                onClick = { showAbnormalDetail = true },
                            )
                        },
                    ),
                )
            }

            // Fuelling history = the monthly index: one row per month, and tapping in reaches each record of that month.
            // Per-record rows have moved to the month detail page (/Route.MonthDetail) and record cards are no longer rendered here:
            // two places showing the same ledger would need both the changes and the basis maintained twice.
            // A year group is one lazy item: it is one card (parent row + embedded month rows), and splitting it into items
            // could not rebuild the same container base and 10dp row gaps. A year is at most 12 rows, so composing it as one item is acceptable.
            if (uiState.records.isEmpty()) {
                item { EmptyHistoryBox(onAddClick = onNavigateToAdd) }
            } else {
                yearGroups.forEach { (yearKey, months) ->
                    item(key = "year-$yearKey") {
                        YearGroupCard(
                            yearKey = yearKey,
                            totalDistanceKm = months.sumOf { group ->
                                group.second.sumOf { it.distance ?: 0.0 }
                            },
                            totalAmount = months.sumOf { group ->
                                group.second.sumOf { it.record.actualAmount }
                            },
                            expanded = isYearExpanded(yearKey),
                            modifier = Modifier.padding(bottom = 12.dp),
                            onToggle = {
                                yearExpandOverride[yearKey] = !isYearExpanded(yearKey)
                            },
                        ) {
                            months.forEach { (monthKey, monthRecords) ->
                                MonthIndexRow(
                                    monthKey = monthKey,
                                    summary = monthSummaryText(monthRecords),
                                    modifier = Modifier.padding(bottom = 10.dp),
                                    onClick = { onOpenMonth(monthKey) },
                                )
                            }
                        }
                    }
                }
            }
        }

    }
    }

    // Anomaly detail sheet (opened by tapping the anomaly card): switched from a glass dialog to a bottom sheet — the number of detail rows varies,
    // the sheet scrolls its own content and pins "close" at the bottom, so a long list need not push the whole page to the top; deviation uses the absolute value.
    // The sheet is rendered by MainScreen's root host, outside the page recording layer, and samples the outer whole-page backdrop directly,
    // so no extra CompositionLocal is needed here.
    if (showAbnormalDetail && uiState.abnormalRecords.isNotEmpty()) {
        KOiLListSheet(
            show = true,
            onDismissRequest = { showAbnormalDetail = false },
            title = stringResource(R.string.koil_rec_abnormal_detail_title, uiState.abnormalRecords.size),
            maxContentHeight = 480.dp,
            footer = {
                GlassDialogButton(
                    onClick = { showAbnormalDetail = false },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Normal,
                ) {
                    Text(
                        text = stringResource(R.string.koil_common_close),
                        style = MiuixTheme.textStyles.button,
                    )
                }
            },
        ) {
            // The panel's insideMargin is 0 and horizontal padding comes from the content block itself; no divider on the last row
            Column(Modifier.fillMaxWidth().padding(horizontal = KOiLSpace.CardInset)) {
                uiState.abnormalRecords.forEachIndexed { index, d ->
                    val rec = d.record
                    val isHigh = d.consumptionStatus == ConsumptionStatus.HIGH
                    val accentColor = if (isHigh) KOiLColors.AttentionDay else KOiLColors.NeutralAmber
                    val statusTxt = stringResource(
                        if (isHigh) R.string.koil_rec_abnormal_high else R.string.koil_rec_abnormal_low
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = rec.reoilDate.takeLast(5),
                            fontSize = KOiLType.Body,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.onBackground,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "${rec.oilGrade ?: "-"}#",
                            fontSize = KOiLType.CaptionLarge,
                            fontWeight = FontWeight.Medium,
                            color = KOiLColors.Primary,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = "${NumberFormat.measure(d.oilConsumption ?: 0.0)} L/100km",
                            fontSize = KOiLType.Body,
                            fontWeight = FontWeight.Bold,
                            color = MiuixTheme.colorScheme.onBackground,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "$statusTxt ${NumberFormat.pct(abs(d.deviationPct))}%",
                            fontSize = KOiLType.CaptionLarge,
                            fontWeight = FontWeight.Medium,
                            color = accentColor,
                        )
                    }
                    if (index < uiState.abnormalRecords.lastIndex) {
                        KOiLHorizontalDivider(Modifier.padding(vertical = 8.dp))
                    }
                }
            }
        }
    }

    // Back-entry dialog (source=backfill_modal)
    RecordsBackfillSheet(dlg = dlg, viewModel = viewModel)
}
