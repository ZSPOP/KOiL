package com.llpop.koil.ui.screen

import androidx.compose.animation.CapturedAnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.llpop.koil.R
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.domain.logic.RecordWithDerived
import com.llpop.koil.ui.component.BackNavigationIcon
import com.llpop.koil.ui.component.CardItem
import com.llpop.koil.ui.component.KOiLScreenScaffold
import com.llpop.koil.ui.component.KOiLSpace
import com.llpop.koil.ui.component.TopBarIconAction
import com.llpop.koil.ui.component.rememberSnackbar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.symbol.toImageVector
import com.llpop.koil.ui.component.LocalWallpaperBackdrop
import com.llpop.koil.ui.component.blur.rememberBlurBackdrop
import com.llpop.koil.ui.component.groupedCardItems
import com.llpop.koil.ui.component.icons.KOiLIcons
import com.llpop.koil.ui.component.pageContentPadding
import com.llpop.koil.ui.component.pageScrollModifiers
import com.llpop.koil.ui.screen.records.RecordsViewModel
import com.llpop.koil.ui.theme.KOiLColors
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

/**
 * Monthly fuel-spend detail: the month's total plus every record in it.
 *
 * Three entry points land here: the home current / previous month spend row, the data page's monthly index row, and the monthly report notification on the 1st.
 * Record cards reuse the data page's [RecordCard] entirely, and the interactions (tap to open detail, long-press to edit / delete) come over as they are;
 * edit and delete call [RecordsViewModel] directly, with no second save / validate implementation.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MonthDetailScreen(
    monthKey: String,
    onBack: () -> Unit,
) {
    val recordDao = koinInject<KOiLRecordDao>()
    val appSettings = koinInject<AppSettings>()
    // Parameterised construction: use viewModel(factory) rather than Koin's parameter injection,
    // so no DI declaration is added for a month; the key carries the month and switching months swaps the instance.
    val detailViewModel: MonthDetailViewModel = viewModel(key = "month-detail-$monthKey") {
        MonthDetailViewModel(recordDao, appSettings, monthKey)
    }
    // Edit / delete reuse the data page's ViewModel: it is a separate instance inside the NavBackStackEntry scope,
    // independent of the data page, yet validation / save / delete share exactly the same basis.
    val editViewModel: RecordsViewModel = koinViewModel()

    val uiState by detailViewModel.uiState.collectAsStateWithLifecycle()
    val dlg by editViewModel.dialogState.collectAsStateWithLifecycle()

    // Deletion-failure hint: the confirmation dialog was already closed on tap, so the page must give clear feedback on failure or the user simply thinks "it was not deleted"
    val snackbar = rememberSnackbar()
    // The wording is taken with stringResource during composition (a Configuration change invalidates correctly),
    // and rememberUpdatedState lets the resident collect use the latest copy rather than the snapshot taken at start.
    val deleteFailText by rememberUpdatedState(stringResource(R.string.koil_rec_delete_failed))
    LaunchedEffect(editViewModel) {
        editViewModel.deleteFail.collect { snackbar(deleteFailText) }
    }
    // The other outcome: the record is deleted but cloud sync never received the deletion marker, and the next sync may bring it back.
    // "Deletion failed" cannot be reused — that would make the user think it was not deleted and delete it again.
    val deleteSyncMarkFailText by rememberUpdatedState(stringResource(R.string.koil_rec_delete_sync_mark_failed))
    LaunchedEffect(editViewModel) {
        editViewModel.deleteSyncMarkFail.collect { snackbar(deleteSyncMarkFailText) }
    }

    val listState = rememberLazyListState()
    val backdrop = rememberBlurBackdrop()

    var moreMenuFor by remember { mutableStateOf<Long?>(null) }
    var actionRecord by remember { mutableStateOf<RecordWithDerived?>(null) }
    var actionRect by remember { mutableStateOf<Rect?>(null) }
    var pendingDelete by remember { mutableStateOf<RecordWithDerived?>(null) }

    val onMoreMenuCard = remember {
        { rec: RecordWithDerived ->
            if (moreMenuFor == rec.record.id) {
                moreMenuFor = null
                actionRecord = null
            } else {
                moreMenuFor = rec.record.id
                actionRecord = rec
            }
        }
    }
    val onActionRect = remember { { rect: Rect -> actionRect = rect } }

    KOiLScreenScaffold(
        title = stringResource(R.string.koil_md_title, monthTitle(monthKey)),
        // The wallpaper layer must be built and given a solid base here: this page is a NavDisplay secondary entry and is not
        // covered full-screen by the fixed wallpaper layer behind it (that belongs to the pager's content area), so inheriting it would leave the whole page blank and transparent.
        ownWallpaper = true,
        backdrop = backdrop,
        listState = listState,
        navigationIcon = { BackNavigationIcon(onClick = onBack) },
        // The back-entry entry point moves from the data page's fuelling-records row as a whole to this page's top bar: the icon button follows the official TopAppBar's
        // actions slot and Miuix IconButton (transparent base + 24dp line icon), the same form as the settings page's top bar.
        // The same component spec as the back button on the left (TopBarIconAction == BackNavigationIcon, one set of parameters),
        // with only the icon differing: touch area, top-bar material and press animation all come from GlassIconButton uniformly.
        actions = {
            TopBarIconAction(
                onClick = { editViewModel.openBackfill(monthKey) },
                imageVector = MiuixIcons.Symbol.Add.toImageVector(),
                contentDescription = stringResource(R.string.koil_rec_backfill),
            )
        },
        // The long-press menu's scrim must darken the whole screen (including the top bar), so it can only hang here
        aboveTopBarOverlay = {
            CapturedAnimatedVisibility(
                visible = moreMenuFor != null,
                enter = fadeIn(animationSpec = tween(150)),
                // Exit is not alpha-animated: this layer holds glass round buttons and an alpha change on the whole layer re-composites off-screen,
                // so glass sampling reads a blank for those one or two frames, felt as "a flash while the overlay retracts".
                // Removing it outright makes the scrim and the buttons vanish in the same frame, with no intermediate state to flash.
                exit = ExitTransition.None,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.40f))
                        // The scrim eats the tap itself but needs no indication: the system ripple on a full-screen scrim
                        // is a large white highlight spreading from the touch point, which reads as "a flash while retracting"
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            moreMenuFor = null
                            actionRecord = null
                            actionRect = null
                        },
                ) {
                    actionRect?.let { rect ->
                        val density = LocalDensity.current
                        val rowW = with(density) { 54.dp.toPx() * 2 + 28.dp.toPx() }
                        val rowH = with(density) { 54.dp.toPx() + 6.dp.toPx() + 16.dp.toPx() }
                        Row(
                            modifier = Modifier.offset {
                                IntOffset(
                                    (rect.center.x - rowW / 2).roundToInt(),
                                    (rect.center.y - rowH / 2).roundToInt(),
                                )
                            },
                            horizontalArrangement = Arrangement.spacedBy(28.dp),
                        ) {
                            LongPressCircleAction(
                                icon = KOiLIcons.Edit,
                                label = stringResource(R.string.koil_rec_edit),
                                color = if (LocalKOiLDarkTheme.current) KOiLColors.PrimaryDark else KOiLColors.Primary,
                                backdrop = LocalWallpaperBackdrop.current,
                            ) {
                                moreMenuFor = null
                                actionRecord?.let { editViewModel.startEdit(it.record) }
                                actionRecord = null
                                actionRect = null
                            }
                            LongPressCircleAction(
                                icon = KOiLIcons.Delete,
                                label = stringResource(R.string.koil_rec_delete),
                                color = KOiLColors.Danger,
                                backdrop = LocalWallpaperBackdrop.current,
                            ) {
                                val rec = actionRecord
                                moreMenuFor = null
                                actionRecord = null
                                actionRect = null
                                rec?.let { pendingDelete = it }
                            }
                        }
                    }
                }
            }
        },
    ) { innerPadding, _, scrollBehavior, _ ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .pageScrollModifiers(
                    enableScrollEndHaptic = true,
                    showTopAppBar = true,
                    topAppBarScrollBehavior = scrollBehavior,
                ),
            overscrollEffect = null,
            contentPadding = pageContentPadding(innerPadding, extraTop = 12.dp),
        ) {
            groupedCardItems(
                keyPrefix = "md_summary",
                outerBottomPadding = 12.dp,
                items = listOf(
                    CardItem("summary") {
                        MonthSummaryBar(
                            totalAmount = uiState.totalAmount,
                            count = uiState.records.size,
                            totalOil = uiState.totalOil,
                            totalDistance = uiState.totalDistance,
                        )
                    },
                ),
            )
            if (!uiState.loading && uiState.records.isEmpty()) {
                item(key = "md_empty") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(top = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.koil_md_empty),
                            fontSize = KOiLType.Body,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                        )
                    }
                }
            }
            itemsIndexed(items = uiState.records, key = { _, it -> it.record.id }) { _, record ->
                RecordCard(
                    record = record,
                    prevRecord = uiState.prevMap[record.record.id],
                    isInitial = uiState.prevMap[record.record.id] == null,
                    showMoreMenu = moreMenuFor == record.record.id,
                    onMoreMenu = onMoreMenuCard,
                    onRect = onActionRect,
                    recentAvg = uiState.recentAvgMap[record.record.id]?.first,
                    recentCount = uiState.recentAvgMap[record.record.id]?.second ?: 0,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
            }
        }
    }

    // Deletion confirmation (the same wording and button roles as the data page)
    pendingDelete?.let { rec ->
        com.llpop.koil.ui.component.KOiLGlassDialog(
            show = true,
            onDismissRequest = { pendingDelete = null },
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(R.string.koil_rec_delete_confirm_title),
                    fontSize = KOiLType.TitleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.onBackground,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.koil_rec_delete_confirm_sub),
                    fontSize = KOiLType.Body,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                Spacer(Modifier.height(20.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(KOiLSpace.GroupGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassDialogButton(
                        onClick = { pendingDelete = null },
                        modifier = Modifier.weight(1f),
                        role = GlassDialogButtonRole.Normal,
                    ) {
                        Text(
                            text = stringResource(R.string.koil_common_cancel),
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                    GlassDialogButton(
                        onClick = {
                            pendingDelete = null
                            editViewModel.deleteRecord(rec.record.id)
                        },
                        modifier = Modifier.weight(1f),
                        role = GlassDialogButtonRole.Primary,
                    ) {
                        Text(
                            text = stringResource(R.string.koil_rec_delete_confirm),
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                }
            }
        }
    }

    // Edit dialog: the same component and the same validation state as the data page
    if (dlg.showEditDialog) {
        EditRecordDialog(
            uiState = dlg,
            onMileageChange = editViewModel::setEditMileage,
            onOilAmountChange = editViewModel::setEditOilAmount,
            onActualAmountChange = editViewModel::setEditActualAmount,
            onGradeChange = editViewModel::setEditGrade,
            onProvinceChange = editViewModel::setEditProvince,
            onFullTankChange = editViewModel::setEditFullTank,
            onPayableChange = {},
            onSave = editViewModel::saveEdit,
            onDismiss = editViewModel::cancelEdit,
        )
    }

    // Back-entry sheet: the same component as the data page, with exactly the same state / validation / save basis
    RecordsBackfillSheet(dlg = dlg, viewModel = editViewModel)

}

/**
 * Monthly total: two columns, two rows, with identical type sizes at corresponding positions.
 *
 *  - top left "N records" / top right "X L in total"  — the same small tier (16sp SemiBold + onSurface)
 *  - bottom left the amount  / bottom right X km      — the same large tier (21sp Bold)
 *
 * Previously the left column was "grey label + 21sp blue" and the right column "15sp count + 11sp grey volume",
 * four blocks each with its own type tier and colour, reading as four unrelated pieces of text.
 */
@Composable
private fun MonthSummaryBar(
    totalAmount: Double,
    count: Int,
    totalOil: Double,
    totalDistance: Double,
) {
    val scheme = MiuixTheme.colorScheme
    val countText = pluralStringResource(R.plurals.koil_md_count, count, count)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = KOiLSpace.CardInset, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left column: N records / amount
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.koil_md_total) + " " + countText,
                fontSize = KOiLType.Title,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "¥${NumberFormat.moneyGrouped(totalAmount)}",
                fontSize = KOiLType.DisplayLarge,
                fontWeight = FontWeight.Bold,
                color = scheme.primary,
                maxLines = 1,
                softWrap = false,
            )
        }
        // Right column: X L in total / X km
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = stringResource(R.string.koil_md_oil_total, NumberFormat.fixedAtHundredth(totalOil)),
                fontSize = KOiLType.Title,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "${NumberFormat.grouped(totalDistance)} km",
                fontSize = KOiLType.DisplayLarge,
                fontWeight = FontWeight.Bold,
                color = scheme.onBackground,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
