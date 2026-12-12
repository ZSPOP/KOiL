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
import com.llpop.koil.ui.screen.overview.OverviewViewModel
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
 * 月度油费明细：某个月的合计 + 该月每一笔。
 *
 * 三个入口落到这里：首页本月/上月油费栏、数据页月度索引行、每月 1 日的油费月报通知。
 * 记录卡片完全复用数据页的 [RecordCard]，交互（点开明细、长按编辑/删除）也原样带过来；
 * 编辑与删除直接调 [OverviewViewModel]，不另写一套保存/校验逻辑。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MonthDetailScreen(
    monthKey: String,
    onBack: () -> Unit,
) {
    val recordDao = koinInject<KOiLRecordDao>()
    val appSettings = koinInject<AppSettings>()
    // 带参构造：用 viewModel(factory) 而不是 Koin 的带参注入，
    // 避免为一个月加一条 DI 声明；key 带上月份，切月即换实例。
    val detailViewModel: MonthDetailViewModel = viewModel(key = "month-detail-$monthKey") {
        MonthDetailViewModel(recordDao, appSettings, monthKey)
    }
    // 编辑/删除复用数据页那套 ViewModel：NavBackStackEntry 作用域内是独立实例，
    // 与数据页互不影响，但校验/保存/删除口径完全一致。
    val editViewModel: OverviewViewModel = koinViewModel()

    val uiState by detailViewModel.uiState.collectAsStateWithLifecycle()
    val dlg by editViewModel.dialogState.collectAsStateWithLifecycle()

    // 删除失败提示：确认弹窗点击时已先关闭，失败后页面得给一次明确反馈，否则用户只会觉得"没删掉"
    val snackbar = rememberSnackbar()
    // 文案在组合期用 stringResource 取（Configuration 变化会正确失效），
    // rememberUpdatedState 让常驻的 collect 用到最新一份，而不是启动时那一次快照。
    val deleteFailText by rememberUpdatedState(stringResource(R.string.koil_ov_delete_failed))
    LaunchedEffect(editViewModel) {
        editViewModel.deleteFail.collect { snackbar(deleteFailText) }
    }
    // 另一类结果：记录已经删了，但云同步没收到删除标记，下次同步可能把它恢复回来。
    // 不能复用「删除失败」——那会让用户以为没删掉、又去删一次。
    val deleteSyncMarkFailText by rememberUpdatedState(stringResource(R.string.koil_ov_delete_sync_mark_failed))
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
        // 必须自建壁纸层并铺实底：本页是 NavDisplay 的二级 entry，背后没有被
        // 固定壁纸层整屏覆盖（那是 pager 的内容区），改成继承后整页会露成空白透明。
        ownWallpaper = true,
        backdrop = backdrop,
        listState = listState,
        navigationIcon = { BackNavigationIcon(onClick = onBack) },
        // 补录入口从数据页「加油记录」那一行整体搬到本页顶栏：图标按钮照官方 TopAppBar
        // 的 actions 槽与 Miuix IconButton（透明底 + 24dp 线条图标），与设置页顶栏同一形态。
        // 与左侧返回按钮同一个组件规格（TopBarIconAction == BackNavigationIcon 同一套参数），
        // 左右只有图标不同：触摸区、顶栏材质、按压动画都由 GlassIconButton 统一给出。
        actions = {
            TopBarIconAction(
                onClick = { editViewModel.openBackfill() },
                imageVector = MiuixIcons.Symbol.Add.toImageVector(),
                contentDescription = stringResource(R.string.koil_ov_backfill),
            )
        },
        // 长按菜单的遮罩要压暗整屏（含顶栏），只能挂在这里
        aboveTopBarOverlay = {
            CapturedAnimatedVisibility(
                visible = moreMenuFor != null,
                enter = fadeIn(animationSpec = tween(150)),
                // 退出不做透明度动画：这一层里是玻璃圆按钮，整层 alpha 变化会重新离屏合成，
                // 玻璃采样在那一两帧读到的是一片空白，观感就是「收浮层时闪一下」。
                // 直接摘除，遮罩与按钮同一帧消失，没有中间态可闪。
                exit = ExitTransition.None,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.40f))
                        // 遮罩自己吃掉点击，但不要 indication：系统 ripple 在整屏遮罩上
                        // 是从点击点扩散的一大片白高亮，看起来就是「收起时闪一下」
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
                                label = stringResource(R.string.koil_ov_edit),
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
                                label = stringResource(R.string.koil_ov_delete),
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

    // 删除确认（与数据页同一套文案与按钮角色）
    pendingDelete?.let { rec ->
        com.llpop.koil.ui.component.KOiLGlassDialog(
            show = true,
            onDismissRequest = { pendingDelete = null },
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(R.string.koil_ov_delete_confirm_title),
                    fontSize = KOiLType.TitleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.onBackground,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.koil_ov_delete_confirm_sub),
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
                            text = stringResource(R.string.koil_ov_delete_confirm),
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                }
            }
        }
    }

    // 编辑弹窗：复用数据页同一个组件与同一套校验状态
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

    // 补录弹窗：与数据页同一个组件，状态/校验/保存口径完全一致
    OverviewBackfillSheet(dlg = dlg, viewModel = editViewModel)

}

/**
 * 月度合计：左右两列、上下两行，对应位置的字号完全一致。
 *
 *  - 左上「合计 N 笔」 / 右上「共 X L」   —— 同一档小字（16sp SemiBold + onSurface）
 *  - 左下 金额大字        / 右下 X km     —— 同一档大字（21sp Bold）
 *
 * 原先左列是「灰标 + 21sp 蓝字」、右列是「15sp 笔数 + 11sp 灰油量」，
 * 左右上下四块各自一套字级与颜色，读起来是四段互不相干的字。
 */
@Composable
private fun MonthSummaryBar(
    totalAmount: Double,
    count: Int,
    totalOil: Double,
    totalDistance: Double,
) {
    val scheme = MiuixTheme.colorScheme
    val countText = stringResource(R.string.koil_md_count, count)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = KOiLSpace.CardInset, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 左列：合计 N 笔 / 金额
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
        // 右列：共 X L / X km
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
