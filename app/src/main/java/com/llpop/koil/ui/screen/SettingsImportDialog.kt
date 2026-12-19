package com.llpop.koil.ui.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.llpop.koil.R
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.ui.screen.settings.SettingsViewModel
import com.llpop.koil.ui.component.KOiLGlassDialog
import com.llpop.koil.ui.theme.KOiLColors
import com.llpop.koil.ui.theme.KOiLType
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.component.KOiLSegmentedMaterial
import com.llpop.koil.ui.component.LocalPageBackdrop
import com.llpop.koil.ui.component.KOiLSegmentedTabRow
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/**
 * CSV import preview dialog (split out in M-07): four tabs valid/duplicate/conflict/error, nothing written to the database.
 * Moved out of the SettingsScreen main function wholesale, behaviour unchanged.
 *
 * Tabs and content are bound both ways: tapping a tab scrolls to that page, and dragging left / right in the content area writes back the current tab.
 * Inside each page is still a vertical scrolling list; horizontal gestures go to the pager and vertical to the list, so the two never fight over direction.
 */
@Composable
internal fun ImportPreviewDialog(viewModel: SettingsViewModel) {
    val importPreview by viewModel.importPreview.collectAsStateWithLifecycle()
    importPreview?.let { preview ->
        val tabs = listOf(
            stringResource(R.string.koil_import_tab_valid, preview.valid.size) to preview.valid,
            stringResource(R.string.koil_import_tab_dup, preview.duplicates.size) to preview.duplicates,
            stringResource(R.string.koil_import_tab_conflict, preview.mileageConflicts.size) to preview.mileageConflicts,
            stringResource(R.string.koil_import_tab_error, preview.errors.size) to preview.errors,
        )
        // The tabs carry the category name only: the official segmented control's left / right padding is a fixed constant, and text with "(19)"
        // would be cut short in the four-cell layout; the count is shown at the top of each page instead, losing no information
        val shortLabels = listOf(
            stringResource(R.string.koil_import_tab_short_valid),
            stringResource(R.string.koil_import_tab_short_dup),
            stringResource(R.string.koil_import_tab_short_conflict),
            stringResource(R.string.koil_import_tab_short_error),
        )
        val pagerState = rememberPagerState(initialPage = 0) { tabs.size }
        val scope = rememberCoroutineScope()
        // pagerState.currentPage only steps once past the midpoint, so reading it while dragging gives no continuous position;
        // adding currentPageOffsetFraction and rounding makes the tab highlight follow the finger continuously without waiting for release.
        val tabIndex by remember(pagerState) {
            computedStateOf {
                (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                    .roundToInt()
                    .coerceIn(0, tabs.lastIndex)
            }
        }
        KOiLGlassDialog(
            show = true,
            onDismissRequest = viewModel::dismissImportPreview,
            title = stringResource(R.string.koil_import_title),
        ) {
            Column {
                // The tab strip reuses the app's only segmented control: track material, edge, and the indicator's slide / follow / press
                // animations are the very same implementation as the overview and the price detail, with no second hand-drawn strip
                // Tapping a tab locks the selection to the target cell first: the indicator springs across as on the overview.
                // Feeding the pager's continuous offset directly would drag the indicator along after a tap,
                // which feels soft — not the feel a tap-to-jump deserves. On release (the pager stops) the follow value is handed back.
                var clickTarget by remember { mutableStateOf<Int?>(null) }
                val shownTabIndex = clickTarget ?: tabIndex
                LaunchedEffect(pagerState) {
                    snapshotFlow { pagerState.isScrollInProgress }.collect { scrolling ->
                        if (!scrolling) clickTarget = null
                    }
                }
                KOiLSegmentedTabRow(
                    tabs = shortLabels,
                    selectedIndex = shownTabIndex,
                    // The dialog panel uses the official dialog material and the controls follow that tier, otherwise they read one level brighter than the panel
                    material = KOiLSegmentedMaterial.Overlay,
                    // The sampling source is pinned to the dialog's "page composed layer" (already dimmed by DialogContentAlpha),
                    // exactly the layer the panel samples itself; the wallpaper layer would read brighter and bluer than the panel
                    backdrop = LocalPageBackdrop.current,
                    onSelect = { idx ->
                        clickTarget = idx
                        scope.launch { pagerState.animateScrollToPage(idx) }
                    },
                )
                Spacer(Modifier.height(8.dp))
                HorizontalPager(
                    state = pagerState,
                    beyondViewportPageCount = 1,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp),
                ) { page ->
                    val rows = tabs[page].second
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text(
                            text = tabs[page].first,
                            fontSize = KOiLType.Caption,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                        rows.forEach { r ->
                            // Four equal columns (weight) rather than fixed dp: the import preview is a row-by-row checking list,
                            // and with fixed column widths a larger system font or a six-digit distance wraps the numbers and misaligns the four columns,
                            // so the user misreads rows while checking. With weights every row's columns line up (no fifth column
                            // that stretches with content), text stays on one line, and error / conflict notes get their own line.
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = r.date,
                                        fontSize = KOiLType.BodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = MiuixTheme.colorScheme.onBackground,
                                        modifier = Modifier.weight(1.5f),
                                    )
                                    Text(
                                        text = "${r.mileage.toInt()}km",
                                        fontSize = KOiLType.CaptionLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                                        modifier = Modifier.weight(1.3f),
                                    )
                                    Text(
                                        text = "${NumberFormat.measure(r.oilAmount)}L",
                                        fontSize = KOiLType.CaptionLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = "¥${NumberFormat.money(r.actualAmount)}",
                                        fontSize = KOiLType.CaptionLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                                        modifier = Modifier.weight(1.2f),
                                    )
                                }
                                r.errorKey?.let { key ->
                                    Text(
                                        text = when (key) {
                                            "format_error" -> stringResource(R.string.koil_msg_format_error)
                                            "duplicate" -> stringResource(R.string.koil_msg_duplicate)
                                            else -> key
                                        },
                                        fontSize = KOiLType.Caption,
                                        color = KOiLColors.Alert,
                                        modifier = Modifier.padding(top = 2.dp),
                                    )
                                }
                                r.conflictKey?.let { key ->
                                    Text(
                                        text = when (key) {
                                            "lt_prev" -> stringResource(R.string.koil_msg_mileage_lt_prev, r.conflictArg)
                                            "gt_next" -> stringResource(R.string.koil_msg_mileage_gt_next, r.conflictArg)
                                            else -> key
                                        },
                                        fontSize = KOiLType.Caption,
                                        color = KOiLColors.AttentionDay,
                                        modifier = Modifier.padding(top = 2.dp),
                                    )
                                }
                            }
                        }
                        if (rows.isEmpty()) {
                            Text(
                                text = stringResource(R.string.koil_import_no_data),
                                fontSize = KOiLType.BodySmall,
                                color = MiuixTheme.colorScheme.onBackgroundVariant,
                                modifier = Modifier.padding(vertical = 20.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    GlassDialogButton(
                        onClick = viewModel::dismissImportPreview,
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
                        onClick = viewModel::confirmImport,
                        modifier = Modifier.weight(1f),
                        role = GlassDialogButtonRole.Normal,
                    ) {
                        Text(
                            text = stringResource(R.string.koil_import_confirm, preview.valid.size),
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                }
            }
        }
    }
}

