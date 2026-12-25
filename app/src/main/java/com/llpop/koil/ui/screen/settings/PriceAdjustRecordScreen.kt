package com.llpop.koil.ui.screen.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.ui.component.CardSegment
import com.llpop.koil.ui.component.KOiLHorizontalDivider
import com.llpop.koil.ui.component.KOiLSpace
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Years
import top.yukonga.miuix.kmp.icon.symbol.Location
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassIconDropdownMenu
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.basic.Icon
import com.llpop.koil.ui.component.swipeToSwitchTab
import com.llpop.koil.ui.component.BackNavigationIcon
import com.llpop.koil.ui.component.pageScrollModifiers
import com.llpop.koil.ui.component.KOiLScreenScaffold
import com.llpop.koil.ui.component.pageContentPadding
import com.llpop.koil.ui.component.blur.rememberBlurBackdrop
import com.llpop.koil.ui.component.gradeTabLabel
import com.llpop.koil.ui.component.provinceLabel
import org.koin.androidx.compose.koinViewModel
import com.llpop.koil.ui.component.rememberSnackbar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.SnackbarDuration
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.screen.formatNotice
import com.llpop.koil.ui.screen.noticeNeedsLongRead
import com.llpop.koil.ui.component.KOiLSegmentedTabRow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/**
 * Price detail page: province (dropdown) / grade switch → this year's cumulative change summary + price trend chart + adjustment timeline.
 * Entered from the settings page's "price database" card entry; back gesture / back button returns to the settings page.
 */
// Split into items: filter area / empty state / summary card / trend card / timeline card each become an item,
// no longer composed or drawn once scrolled out of the viewport (the page used to be one item, so Lazy virtualization was entirely lost)
private const val FILTER_KEY = "oil-price-detail-filter"
private const val EMPTY_KEY = "oil-price-detail-empty"
private const val SUMMARY_KEY = "oil-price-detail-summary"
private const val TREND_KEY = "oil-price-detail-trend"
private const val TIMELINE_KEY = "oil-price-detail-timeline"

@Composable
fun PriceAdjustRecordScreen(
    onBack: () -> Unit,
    /** Right-column usage of the two-column wide-screen setting: only affects horizontal insets, not the underlay — this page is pure surface in every case */
    embedded: Boolean = false,
    viewModel: PriceAdjustRecordViewModel = koinViewModel(),
    /** Re-read the library status after pull to refresh (the diagnostics card has moved to the home page, this only borrows it for one snapshot refresh) */
    settingsViewModel: SettingsViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val surfaceColor = MiuixTheme.colorScheme.surface
    val backdrop = rememberBlurBackdrop()

    val listState = rememberLazyListState()
    // Province / year filters: the button itself is the popup anchor, the menu grows from the button's rounded shape into a panel,
    // and retracts back into the button when closing (a shared-element morph).
    // The anchor also carries the button's glass material: when expanded the material and icon are handed to the popup, no extra fade-out needed.
    var showProvincePopup by remember { mutableStateOf(false) }
    var showYearPopup by remember { mutableStateOf(false) }
    val provinceAnchor = rememberGlassPopupAnchor()
    val yearAnchor = rememberGlassPopupAnchor()
    val scope = rememberCoroutineScope()

    // This page paints no wallpaper and has no wallpaper switch: wallpaper drawing is always off and a surface base is laid down.
    // The top bar and the cards' glass only sample this page's pure surface; no dynamic element exists on the page.
KOiLScreenScaffold(
    // Merged page: library status / sources / sync flows and the adjustment details sat on one page, and the title took the block's position name
    // Now only the adjustment details remain: the title follows the content as "adjustment records"; province / year move to two icon buttons at the top bar's right
    title = stringResource(R.string.koil_pdb_detail_title),
    ownWallpaper = true,
    // Two-column right column: only the End safe area is taken horizontally (the same basis as the about page's embedded mode)
    startAlreadyReserved = embedded,
    backdrop = backdrop,
    listState = listState,
    navigationIcon = { BackNavigationIcon(onClick = onBack) },
    actions = {
        // GlassIconButton + glassPopupAnchor(cornerRadius = ButtonSize/2),
        // glassPopupAnchorContent is attached on the icon too, so the button's glass and the menu panel hand over when opening and closing.
        GlassIconButton(
            onClick = { showProvincePopup = true },
            modifier = Modifier.glassPopupAnchor(
                anchor = provinceAnchor,
                cornerRadius = GlassTopAppBarDefaults.ButtonSize / 2,
            ),
        ) {
            Icon(
                imageVector = MiuixIcons.Symbol.Location.toImageVector(),
                contentDescription = stringResource(R.string.koil_detail_pick_province),
                tint = MiuixTheme.colorScheme.onSurface,
                modifier = Modifier
                    .size(28.dp)
                    .glassPopupAnchorContent(provinceAnchor),
            )
        }
        // Year: no entry when there is no selectable year
        if (state.years.isNotEmpty()) {
            GlassIconButton(
                onClick = { showYearPopup = true },
                modifier = Modifier.glassPopupAnchor(
                    anchor = yearAnchor,
                    cornerRadius = GlassTopAppBarDefaults.ButtonSize / 2,
                ),
            ) {
                Icon(
                    imageVector = MiuixIcons.Symbol.Years.toImageVector(),
                    contentDescription = stringResource(R.string.koil_detail_pick_year),
                    tint = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .size(28.dp)
                        .glassPopupAnchorContent(yearAnchor),
                )
            }
        }
    },
    // The two menus hang in the full-page overlay slot above the top bar: also above it, never clipped by it.
    aboveTopBarOverlay = {
        Box(modifier = Modifier.fillMaxSize()) {
            GlassIconDropdownMenu(
                show = showProvincePopup,
                onDismissRequest = { showProvincePopup = false },
                anchor = provinceAnchor,
                anchorContent = {
                    Icon(
                        imageVector = MiuixIcons.Symbol.Location.toImageVector(),
                        contentDescription = null,
                        tint = MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier.size(28.dp),
                    )
                },
                entries = listOf(
                    DropdownEntry(
                        items = state.provinces.map { p ->
                            DropdownItem(
                                text = provinceLabel(p),
                                selected = p == state.province,
                                // The data key is the Chinese province name (DB primary key), only the display name is swapped here
                                onClick = { viewModel.selectProvince(p) },
                            )
                        },
                    ),
                ),
                backdrop = backdrop,
            )
            GlassIconDropdownMenu(
                show = showYearPopup,
                onDismissRequest = { showYearPopup = false },
                anchor = yearAnchor,
                anchorContent = {
                    Icon(
                        imageVector = MiuixIcons.Symbol.Years.toImageVector(),
                        contentDescription = null,
                        tint = MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier.size(28.dp),
                    )
                },
                entries = listOf(
                    DropdownEntry(
                        items = state.years.map { y ->
                            DropdownItem(
                                text = stringResource(R.string.koil_detail_year, y),
                                selected = y == state.year,
                                onClick = { viewModel.selectYear(y) },
                            )
                        },
                    ),
                ),
                backdrop = backdrop,
            )
        }
    },
) { innerPadding, topPadding, scrollBehavior, _ ->
    // —— The detail page's whole scroll container (LazyColumn + contentPadding page skeleton) ——
    // Filter area / summary card / trend card / timeline card each an item: scrolled out of the viewport stops
    // composing and drawing, vertical scrolling only handles the part entering the viewport.
    // Pull to refresh: wraps the whole page list (official usage: contentPadding the same as the list;
    // the app bar's scroll connection is handled by pageScrollModifiers, not fed to PullToRefresh a second time)
    val detailContentPadding = pageContentPadding(innerPadding, extraTop = 12.dp)

    val detailRefreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val detailRefreshNotice by viewModel.refreshNotice.collectAsStateWithLifecycle()
    // Duration follows the outcome (noticeNeedsLongRead): a failure or a count worth reading stays 10s with the ×,
    // "nothing new" is an acknowledgement and goes in 4s
    val detailSnackbar = rememberSnackbar()
    val detailSnackbarLong = rememberSnackbar(
        duration = SnackbarDuration.Long,
        withDismissAction = true,
    )
    // formatNotice is @Composable (uses stringResource inside), so it must be resolved during composition, not in a side effect
    val detailRefreshText = detailRefreshNotice?.let { notice ->
        notice.key?.let { formatNotice(it, notice.args) }
    }
    LaunchedEffect(detailRefreshNotice) {
        val notice = detailRefreshNotice
        if (notice != null) {
            val text = detailRefreshText
            if (text != null) {
                if (noticeNeedsLongRead(notice.key ?: "")) detailSnackbarLong(text) else detailSnackbar(text)
            }
            viewModel.consumeRefreshNotice()
        }
    }
    // The refresh notice's four texts follow the app language: the library defaults to hard-coded English
    val refreshTexts = listOf(
        stringResource(R.string.koil_ptr_pull),
        stringResource(R.string.koil_ptr_release),
        stringResource(R.string.koil_ptr_refreshing),
        stringResource(R.string.koil_ptr_done),
    )
    // The refresh indicator is centred by the library on "its own container width", so the container must be the content area, not the whole screen:
    // on the wide screen's single column this page's content makes way for the side rail (contentPadding's start is that width),
    // and if the indicator container does not make way too, it gets centred on the whole screen and looks half a rail width to the left.
    val layoutDirection = LocalLayoutDirection.current
    val horizontalPadding = PaddingValues(
        start = detailContentPadding.calculateLeftPadding(layoutDirection),
        end = detailContentPadding.calculateRightPadding(layoutDirection),
    )
    val verticalPadding = PaddingValues(
        top = detailContentPadding.calculateTopPadding(),
        bottom = detailContentPadding.calculateBottomPadding(),
    )
    PullToRefresh(
        isRefreshing = detailRefreshing,
        onRefresh = { viewModel.refresh { settingsViewModel.loadPriceDbStatus() } },
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontalPadding),
        contentPadding = verticalPadding,
        refreshTexts = refreshTexts,
    ) {
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            // The recording layer is mounted by KOiLScreenScaffold's outer Box; mounting the same
            // backdrop again here re-enters record during drawing → "Recording currently in progress" crash
            .pageScrollModifiers(
                enableScrollEndHaptic = true,
                showTopAppBar = true,
                topAppBarScrollBehavior = scrollBehavior,
            ),
    // Pull to refresh takes over overScroll itself, so it is turned off on the list side, avoiding two bounce layers
        overscrollEffect = null,
    // The horizontal margins come from the four cards' outerHorizontalPadding(12dp);
    // the top breathes another 12dp under the top bar (extraTop), linked with the top bar collapsing
        contentPadding = verticalPadding,
    ) {
    // —— Adjustment records (the diagnostics & sync card has moved to the home page) ——
        item(key = FILTER_KEY) {
        Column(modifier = Modifier.fillMaxWidth()) {

    // —— Grade segments (province / year selection has moved to the two icon buttons on the top bar's right) ——

    // —— Grade uses the official GlassSegmentedTabRow (one track + an indicator sliding inside it) ——
    // The segmented control's index and callbacks keep the same instance while the data is unchanged,
    // avoiding TabRow receiving a new lambda on every recomposition and recomposing the whole segment
        val gradeIndex = remember(state.grades, state.grade) {
            state.grades.indexOf(state.grade).coerceAtLeast(0)
        }
        val onGradeSelect: (Int) -> Unit = remember(state.grades) {
            { idx: Int -> viewModel.selectGrade(state.grades[idx]) }
        }
    // The app's only segmented control: the same material, stroke, press and slide animation as the data overview and the import tabs
        KOiLSegmentedTabRow(
            tabs = state.grades.map { gradeTabLabel(it) },
            selectedIndex = gradeIndex,
            onSelect = onGradeSelect,
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .swipeToSwitchTab(
                    tabCount = state.grades.size,
                    selectedIndex = gradeIndex,
                    onSelect = onGradeSelect,
                    itemSpacing = 5.dp,
                ),
        )
        }
    // Whitespace between the track and the card below: a glass track hugging the edge looks glued to the card
        Spacer(Modifier.height(12.dp))
        }

        if (state.items.isEmpty()) {
            item(key = EMPTY_KEY) {
        // —— Empty state ——
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 60.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.koil_pdb_detail_empty),
                    fontSize = KOiLType.BodyLarge,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            }
            }
        } else {
            item(key = SUMMARY_KEY) {
        // —— Rise / drop summary card: two rows (latest price and net change / adjustment counts) merged into one segment ——
    // Do not split it into two segments again: a spliced segment leaks a pale line across the card width at the seam
    // (the result of each segment's own squircleSurface anti-aliasing), covering the real divider,
    // so it looks like "the divider reaches both card edges". Merged into one segment the seam does not exist,
    // and the divider is inset by the row padding, left and right aligned with the cell text.
            CardSegment(
                isFirst = true,
                isLast = true,
                outerBottomPadding = 12.dp,
                glass = true,
            ) {
        // Horizontal padding is left to the container (the same as the data page): the line itself carries none and follows the container
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = KOiLSpace.CardInset),
                ) {
            // —— First row: latest price (front, large and prominent) + this year's net change (behind) ——
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                    ) {
                        SummaryCell(
                            modifier = Modifier.weight(1f),
                            label = stringResource(R.string.koil_pdb_latest_price),
                            value = state.latestPrice?.let { "¥${NumberFormat.measure(it)}" } ?: "--",
                            valueColor = MiuixTheme.colorScheme.onBackground,
                        )
                        SummaryCell(
                            modifier = Modifier.weight(1f),
                            label = stringResource(R.string.koil_pdb_net_change),
                            value = if (!state.statisticsComplete) {
                                stringResource(R.string.koil_pdb_stats_pending)
                            } else if (state.netChange >= 0) {
                                stringResource(R.string.koil_pdb_net_up, state.netChange)
                            } else {
                                stringResource(R.string.koil_pdb_net_down, -state.netChange)
                            },
                            valueColor = if (!state.statisticsComplete) {
                                MiuixTheme.colorScheme.onBackgroundVariant
                            } else if (state.netChange >= 0) {
                                UpColor
                            } else {
                                DownColor
                            },
                        )
                    }
            // The divider between the two cells (latest price / net change) and the three cells (up / down / stranded):
            // the horizontal inset is given by the Column above (the same usage as the data page's divider).
                    KOiLHorizontalDivider()
            // —— Second row: number of rises / number of drops / number of stranded windows ——
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                    ) {
                        SummaryCell(
                            modifier = Modifier.weight(1f),
                            label = stringResource(R.string.koil_pdb_up_count),
                            value = stringResource(R.string.koil_pdb_count_times, state.upCount),
                            valueColor = UpColor,
                        )
                        SummaryCell(
                            modifier = Modifier.weight(1f),
                            label = stringResource(R.string.koil_pdb_down_count),
                            value = stringResource(R.string.koil_pdb_count_times, state.downCount),
                            valueColor = DownColor,
                        )
                        SummaryCell(
                            modifier = Modifier.weight(1f),
                            label = stringResource(R.string.koil_pdb_stranded_count),
                            value = stringResource(R.string.koil_pdb_count_times, state.strandedCount),
                            valueColor = MiuixTheme.colorScheme.onBackgroundVariant,
                        )
                    }
                }
            }
            }

            item(key = TREND_KEY) {
    // —— Price trend chart (in a rounded card, visually unified with the summary card) ——
            CardSegment(
                isFirst = true,
                isLast = true,
                outerBottomPadding = 12.dp,
                glass = true,
            ) {
                PriceTrendCanvas(
                    items = state.items,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                )
            }
            }

            item(key = TIMELINE_KEY) {
    // —— Adjustment timeline (newest on top) ——
    // Left rail (rise red / drop green / stranded hollow grey + a pale vertical line tying the rhythm together),
    // each row on the right has a magnitude rail across the full width (coloured length = |magnitude| / the largest magnitude in the range),
    // avoiding "two text rows with a big blank in the middle".
            val timeline = remember(state.items) { state.items.asReversed() }
    // Normalization base: the largest single magnitude in the current filter range. When unavailable it falls back to 1 yuan,
    // avoiding all-zero division by zero (coerceAtLeast as the guard).
            val maxAbsDiff = remember(timeline) {
                timeline.maxOfOrNull { kotlin.math.abs(it.diff ?: 0.0) }
                    ?.coerceAtLeast(0.01) ?: 1.0
            }
    // The whole timeline is one card segment: the group's bottom gap hangs on CardSegment,
    // so it is not lost when the last item becomes other content
            CardSegment(
                isFirst = true,
                isLast = true,
                outerBottomPadding = 12.dp,
        // The detail row is already a compact "two text rows + one rail" layout; with too small a container padding
        // the first row almost touches the card top and reads as clipped. 12 → 16 was still close, this step goes to 20dp:
        // above the first row "¥8.04" a same-step breathing room as the card top, in the same rhythm as the card's row spacing.
                insidePadding = PaddingValues(horizontal = 16.dp, vertical = 20.dp),
        // Uses the site-wide glass parameters like the two cards above; falls back to a solid when blur / wallpaper is off or RuntimeShader is unsupported
                glass = true,
            ) {
                timeline.forEachIndexed { idx, row ->
                    AdjustTimelineItem(
                        item = row,
                        isLatest = idx == 0,
                        isLast = idx == timeline.lastIndex,
                        maxAbsDiff = maxAbsDiff,
                    )
                }
            }
            }
        }

        item {
            Spacer(
                Modifier
                    .height(24.dp)
                    .navigationBarsPadding()
            )
        }
    }
}
    }
}

