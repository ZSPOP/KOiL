package com.llpop.koil.ui.screen

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.llpop.koil.util.AppClock
import com.llpop.koil.R
import com.llpop.koil.ui.component.CardItem
import com.llpop.koil.ui.component.CardSegment
import com.llpop.koil.ui.component.groupedCardItems
import com.llpop.koil.ui.component.KOiLHorizontalDivider
import com.llpop.koil.ui.component.pageScrollModifiers
import com.llpop.koil.ui.component.KOiLScreenScaffold
import com.llpop.koil.ui.component.pageContentPadding
import com.llpop.koil.domain.logic.ConsumptionStatus
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.ui.screen.overview.OverviewViewModel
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
import com.llpop.koil.ui.component.FullTankSwitchRow
import com.llpop.koil.ui.component.KOiLDateField
import com.llpop.koil.ui.component.KOiLFormSheet
import com.llpop.koil.ui.component.KOiLListSheet
import com.llpop.koil.ui.component.blur.rememberBlurBackdrop
import com.llpop.koil.ui.component.KOiLGlassCapsule
import com.llpop.koil.ui.component.KOiLPillPlus
import com.llpop.koil.ui.component.KOiLSegmentedTabRow
import com.llpop.koil.ui.component.KOiLSpace
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.llpop.koil.ui.component.icons.KOiLIcons



/**
 * 总览页（对齐 Web 手机端）
 * - 六指标 2×2 网格（带图标 + 较上期）
 * - 趋势分析：双轴折线图（左轴油耗 L/100km，右轴成本 元/km）
 * - 异常卡（空态 + 右上"N 次加油"徽标）
 * - 加油历史：按月分组 + 三段式记录卡（胶囊/区间/核心三栏带环比/次要三栏）
 * - 左滑出操作（编辑蓝 / 删除红）+ 右下角返回顶部
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OverviewScreen(
    modifier: Modifier = Modifier,
    bottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
    onNavigateToAdd: (() -> Unit)? = null,
    /** 点月度索引行：进入该月明细（入参 yyyy-MM） */
    onOpenMonth: (String) -> Unit = {},
    viewModel: OverviewViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // 弹窗独立状态流——弹窗输入只重组弹窗，不牵动列表/四宫格/趋势图
    val dlg by viewModel.dialogState.collectAsStateWithLifecycle()
    // 全页用 LazyColumn 惰性渲染，历史记录只组合可见项；不需要按月手动分页（visibleMonths）
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showBackToTop by remember { mutableStateOf(false) }
    // 滚到底（列表无法继续前滚）时按钮不收起，而是降到半透明仍可点：
    // 末卡右下角的金额/单价不会被实心圆盖住，用户又保留一键回顶
    val atListBottom by remember(listState) { computedStateOf { !listState.canScrollForward } }
    // 异常卡点击 → 异常明细弹窗
    var showAbnormalDetail by remember { mutableStateOf(false) }


    // snapshotFlow 监听 LazyList 滚动位置，仅在"是否显示返回顶部"翻转时更新状态，
    // 不用 LaunchedEffect(scrollState.value) 每次像素变化都触发。
    LaunchedEffect(listState) {
        snapshotFlow {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 300
        }
            .distinctUntilChanged()
            .collect { showBackToTop = it }
    }

    // 年份 → 月份两级分组，只在 records 变化时重算，不每次重组都 groupBy。
    // take(4)/take(7) 而非 substring：CSV/备份/历史数据可能混入短日期或空串，
    // substring 会在组合期抛异常，导致总览页稳定复现地崩溃且用户无法自行恢复。
    // 年份按字符串倒序排（yyyy 字典序等同时间序），空串/短日期排到最后。
    val yearGroups = remember(uiState.records) {
        uiState.records
            .groupBy { it.record.reoilDate.take(4) }
            .map { (yearKey, yearRecords) ->
                yearKey to yearRecords.groupBy { it.record.reoilDate.take(7) }.toList()
            }
            .sortedByDescending { it.first }
    }
    // 默认只展开今年（月索引一屏铺不下两年），用户点过的年份显式记 override；
    // 页面级状态，不跨会话持久化——每次进总览都回到「今年展开、往年收起」这个默认。
    val currentYearKey = remember { AppClock.today().year.toString() }
    val yearExpandOverride = remember { mutableStateMapOf<String, Boolean>() }
    fun isYearExpanded(yearKey: String) = yearExpandOverride[yearKey] ?: (yearKey == currentYearKey)
    // 趋势图以摘要卡内 sparkline 呈现，不设油号筛选胶囊——进入页面统一回「全部」
    LaunchedEffect(Unit) {
        if (uiState.trendGrade != "all") viewModel.setTrendGrade("all")
    }

    val rangeLabels = listOf(
        "all" to stringResource(R.string.koil_range_all),
        "year" to stringResource(R.string.koil_range_year),
        "6m" to stringResource(R.string.koil_range_6m),
        "3m" to stringResource(R.string.koil_range_3m),
    )


    val pageBackdrop = rememberBlurBackdrop()
    KOiLScreenScaffold(
        title = stringResource(R.string.koil_ov_title),
        modifier = modifier,
        backdrop = pageBackdrop,
        listState = listState,
        // 返回顶部按钮放在覆盖层：这层在 backdrop 录制树之外，采样 overlayBackdrop
        // （壁纸 + 内容 + 顶栏三层合并）。放在 content 里的话按钮落在 pageBackdrop
        // 录制树内部，采自己那层会崩，只能传 null —— 玻璃就退化成填充 + 描边了。
        overlay = { overlayBackdrop, _, _ ->
            Box(Modifier.fillMaxSize()) {
                // 返回顶部按钮——图标化 + 淡入缩放动效 + 智能回顶。
                // 竖直位置 = 底栏留白 + 16.dp（按钮 44dp），滚到底时降到 alpha 0.4（仍可点）。
                // 智能回顶：可见项序号 > 60 时先 scrollToItem 瞬移到近顶，再短动画收尾到 0。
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
                            // 官方单折线朝上箭头 PageUp：回顶用单折线，
                            // ExpandLess 是「收起」的双折线，做回顶读起来是折叠控件
                            imageVector = KOiLIcons.PageUp,
                            contentDescription = stringResource(R.string.koil_back_to_top),
                            // 淡出压图标色，不压整个按钮：Modifier.alpha() 会给玻璃按钮开一层离屏
                            // 缓冲区，模糊采样与描边在这个矩形图层里合成，底下就露出一块方形灰底
                            // （只有滚到底变 0.4 时才出现）。与补录面板 ✕/✓ 同一条绘制路径。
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
            // 底部留白走 contentPadding；横向边距由卡片组件自己给（与添加页、设置页同一种写法）
            // bottom 只留底栏槽高，与添加页、设置页一致
            overscrollEffect = null,
            contentPadding = pageContentPadding(innerPadding, extraBottom = bottomPadding),
        ) {

            // 范围筛选器：卡片外的独立一行，横向 12dp 与卡片外边距对齐，玻璃材质不变
            item(key = "ov_range") {
                val rangeIndex = rangeLabels.indexOfFirst { it.first == uiState.range }.coerceAtLeast(0)
                KOiLSegmentedTabRow(
                    tabs = rangeLabels.map { it.second },
                    selectedIndex = rangeIndex,
                    onSelect = { idx -> viewModel.setRange(rangeLabels[idx].first) },
                    // 采样口径与分组玻璃卡片一致：只采壁纸层；壁纸关时退薄纱轨道，
                    // 不回落到页面录制层（这一行就在那层内部，采自己会重影/异常）
                    backdrop = LocalWallpaperBackdrop.current,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                )
            }

            // 六指标 / 走势图：一组一卡
            groupedCardItems(
                keyPrefix = "ov_summary",
                outerBottomPadding = 12.dp,
                items = listOf(
                    CardItem("summary") {
                        SummaryGrid(
                    uiState = uiState,
                    // 无异常时把「油耗稳定」并进摘要卡底部，不单占一张卡
                    stableNote = if (uiState.abnormalRecords.isEmpty()) {
                        stringResource(
                            when (uiState.range) {
                                "year" -> R.string.koil_ov_stable_year
                                "6m" -> R.string.koil_ov_stable_6m
                                "3m" -> R.string.koil_ov_stable_3m
                                else -> R.string.koil_ov_stable_all
                            }
                        )
                    } else {
                        null
                    },
                        )
                    },
                ),
            )

            // 异常卡：只有真有异常才占位；整卡可点击查看明细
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

            // 「加油记录」卡：与首页「上次加油」同构——一张卡里左标题、右玻璃胶囊。
            // 标题不再裸放在页面上，和下面的月度索引读成一组：卡是组的头，索引行是组的内容。
            item(key = "history-header") {
                CardSegment(
                    isFirst = true,
                    isLast = true,
                    glass = true,
                    outerBottomPadding = 12.dp,
                    // 与上方「异常油耗记录」卡等高：异常卡内容两行（14sp 标题 + 11sp 说明）≈35dp、
                    // 内距 16dp，总高 67dp；这张只有一行标题，用同样的 16dp 内距 + 35dp 最小行高
                    // 把两块卡的行高节奏对齐（不再靠 12dp 内距压扁）。
                    insidePadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.heightIn(min = 35.dp),
                    ) {
                        Icon(
                            // 官方列表 ListView（三点 + 三线）：这张卡是下面月度索引这一组的表头，
                            // 列表符号说明「下面是一份清单」；不用折叠/方向类图标（会以为能展开）
                            imageVector = KOiLIcons.ListView,
                            contentDescription = null,
                            tint = MiuixTheme.colorScheme.onBackgroundVariant,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.koil_ov_history),
                            fontSize = KOiLType.Title,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.onBackground,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                        )
                        // 与上方「查看明细」同一枚品牌蓝玻璃胶囊：叠 12% 主色从玻璃卡里拉出来
                        KOiLGlassCapsule(
                            tint = KOiLColors.Primary.copy(alpha = 0.12f),
                            fallbackColor = KOiLColors.Primary.copy(alpha = 0.12f),
                            // 左右同内距：加号是自绘折线，没有网格留白，12/12 才是视觉居中
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            onClick = { viewModel.openBackfill() },
                        ) {
                            // 自绘加号：与管理 ⌄、详细 › 共用同一条 1.4dp 圆头笔画，
                            // 官方 Add 的 2px 粗线在小尺寸下明显更重
                            KOiLPillPlus(tint = KOiLColors.Primary)
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = stringResource(R.string.koil_ov_backfill),
                                fontSize = KOiLType.BodySmall,
                                fontWeight = FontWeight.Medium,
                                color = KOiLColors.Primary,
                            )
                        }
                    }
                }
            }
            // 加油历史 = 月度索引：一行一个月，点进去才是该月每一笔。
            // 逐笔记录搬到月度明细页（/Route.MonthDetail），这里不再渲染记录卡：
            // 两处同时摆同一份流水，改动和口径都要维护两遍。
            // 索引行数很少（一年 12 行），全量交给 LazyColumn 惰性渲染即可，不做分页。
            if (uiState.records.isEmpty()) {
                item { EmptyHistoryBox(onAddClick = onNavigateToAdd) }
            } else {
                yearGroups.forEach { (yearKey, months) ->
                    item(key = "year-$yearKey") {
                        YearHeaderRow(
                            yearKey = yearKey,
                            summary = yearSummaryText(months.flatMap { it.second }),
                            expanded = isYearExpanded(yearKey),
                            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                            onToggle = { yearExpandOverride[yearKey] = !isYearExpanded(yearKey) },
                        )
                    }
                    if (isYearExpanded(yearKey)) {
                        items(items = months, key = { "month-${it.first}" }) { (monthKey, monthRecords) ->
                            MonthIndexRow(
                                monthKey = monthKey,
                                summary = monthSummaryText(monthRecords),
                                modifier = Modifier.padding(bottom = 12.dp),
                                onClick = { onOpenMonth(monthKey) },
                            )
                        }
                    }
                }
            }
        }

    }
    }

    // 异常明细弹层（有异常时点异常卡拉起）：从玻璃弹窗换成底部弹层——明细条数不定，
    // 弹层里内容区自己滚、底部「关闭」钉住，长列表不用把整页撑到顶；偏差取绝对值。
    // 弹层由 MainScreen 的根宿主渲染、在页面录制层之外，采样源直接用外层的整页 backdrop，
    // 这里不需要再补一份 CompositionLocal。
    if (showAbnormalDetail && uiState.abnormalRecords.isNotEmpty()) {
        KOiLListSheet(
            show = true,
            onDismissRequest = { showAbnormalDetail = false },
            title = stringResource(R.string.koil_ov_abnormal_detail_title, uiState.abnormalRecords.size),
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
            // 面板 insideMargin 为 0，横向内距由内容块自己给；末行不画分隔线
            Column(Modifier.fillMaxWidth().padding(horizontal = KOiLSpace.CardInset)) {
                uiState.abnormalRecords.forEachIndexed { index, d ->
                    val rec = d.record
                    val isHigh = d.consumptionStatus == ConsumptionStatus.HIGH
                    val accentColor = if (isHigh) KOiLColors.AttentionDay else KOiLColors.NeutralAmber
                    val statusTxt = stringResource(
                        if (isHigh) R.string.koil_ov_abnormal_high else R.string.koil_ov_abnormal_low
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

    // 补录弹窗（source=backfill_modal）
    if (dlg.showBackfillDialog) {
        KOiLFormSheet(
            show = true,
            onDismissRequest = viewModel::cancelBackfill,
            title = stringResource(R.string.koil_ov_backfill_title),
            // header 右槽的勾等同底部储存，可用条件与储存按钮完全同一套判据
            onConfirm = viewModel::saveBackfill,
            confirmEnabled = dlg.backfillReady && !dlg.isSavingBackfill,
        ) {
            Column {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)) {
                // 加油省份（与设置页同款下拉列表）
                ProvinceSelectField(province = dlg.backfillProvince, onProvinceChange = viewModel::setBackfillProvince)
                Spacer(Modifier.height(14.dp))
                // 第一行：日期（日历可改）+ 油号（联动当日参考单价）
                Row(verticalAlignment = Alignment.Top) {
                    KOiLDateField(modifier = Modifier.weight(1f), date = dlg.backfillDate, recordDates = dlg.backfillRecordDates, onDateSelected = viewModel::setBackfillDate)
                    Spacer(Modifier.width(14.dp))
                    GradePriceSelect(
                        grade = dlg.backfillGrade,
                        price = dlg.backfillReferencePrice,
                        onGradeSelected = viewModel::setBackfillGrade,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(14.dp))
                // 选日期后该区间可输入里程范围提示（日期行与里程行之间）
                if (dlg.backfillRangeMin != null || dlg.backfillRangeMax != null) {
                    MileageRangeHint(
                        rangeMin = dlg.backfillRangeMin,
                        rangeMax = dlg.backfillRangeMax,
                    )
                    Spacer(Modifier.height(14.dp))
                }
                // 第二行：里程 + 加油量（图标/红色错误态对齐首页录入卡）
                Row {
                    EditField(
                        label = stringResource(R.string.koil_add_field_mileage),
                        icon = KOiLIcons.Speed,
                        value = dlg.backfillMileage,
                        onValueChange = viewModel::setBackfillMileage,
                        keyboardType = KeyboardType.Number,
                        error = dlg.backfillMileageConflictType.isNotBlank() || dlg.backfillSameDayExists,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(14.dp))
                    EditField(
                        label = stringResource(R.string.koil_add_field_oil_amount),
                        icon = KOiLIcons.WaterDrop,
                        value = dlg.backfillOilAmount,
                        onValueChange = viewModel::setBackfillOilAmount,
                        keyboardType = KeyboardType.Decimal,
                        error = dlg.backfillOverTank,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(14.dp))
                // 第三行：应付（只读自动计算）+ 实付（对齐首页录入卡）
                Row {
                    EditField(
                        label = stringResource(R.string.koil_add_field_payable),
                        icon = KOiLIcons.Payable,
                        value = dlg.backfillPayableAmount,
                        onValueChange = {},
                        keyboardType = KeyboardType.Decimal,
                        readOnly = true,
                        // 应付未计算（油量/参考价缺失）时显示占位
                        placeholder = stringResource(R.string.koil_ov_payable_pending),
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(14.dp))
                    EditField(
                        label = stringResource(R.string.koil_add_field_actual),
                        icon = KOiLIcons.IncomeReceipt,
                        value = dlg.backfillActualAmount,
                        onValueChange = viewModel::setBackfillActualAmount,
                        keyboardType = KeyboardType.Decimal,
                        error = dlg.backfillDeviationExceeded || dlg.backfillOverPayable,
                        modifier = Modifier.weight(1f),
                    )
                }
                }
                // 满箱标记（跳枪）：补录历史记录同样可标，默认勾选；整行铺满弹窗宽。
                // 块模型：上方 12dp = ①「上一字段 → 块上缘」，由上面字段容器的 bottom 12dp 承担
                //（不另加 Spacer——原块外上距是容器底距 13 与 Spacer 12 叠加的 25dp，现收敛到 12；
                // 实测字段底→标题顶 34dp，改后约 21–24dp，含行内留白）；
                // 块内上距 8dp 在行内；bottomInset 维持默认 8dp → 高亮停在块下缘，
                // 块下缘 → 下方内容块的 16dp 由下面 Column 的 top 16dp 在高亮之外补。
                FullTankSwitchRow(
                    checked = dlg.backfillIsFullTank,
                    onCheckedChange = viewModel::setBackfillFullTank,
                )
                // 跳枪行下方间距按「块是否真的渲染」分配：是否绘制只由下面两个谓词决定，
                // 卡片和提示条内部不再各判一次（否则改一处忘另一处就会「留了空档但没内容」）。
                // top 16dp = 块模型 ③「块下缘 → 下方内容块」，在高亮之外（弹窗高亮停在块下缘）。
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp)) {
                    val hasSummary = hasPaymentSummary(
                        dlg.backfillPayableAmount.toDoubleOrNull(),
                        dlg.backfillActualAmount.toDoubleOrNull(),
                        dlg.backfillOilAmount.toDoubleOrNull(),
                        dlg.backfillReferencePrice,
                    )
                    val hasHint = hasPrecheckHint(
                        beforeFirst = dlg.backfillBeforeFirst,
                        sameDayExists = dlg.backfillSameDayExists,
                        mileageConflictType = dlg.backfillMileageConflictType,
                        deviationExceeded = dlg.backfillDeviationExceeded,
                        overPayable = dlg.backfillOverPayable,
                        overTank = dlg.backfillOverTank,
                        ready = dlg.backfillReady,
                    )
                    // 实付综合信息块（对齐 Web PaymentSummaryCard：优惠概览/实际单价/参考价对比）
                    if (hasSummary) {
                        PaymentSummaryCard(
                            payable = dlg.backfillPayableAmount.toDoubleOrNull(),
                            actual = dlg.backfillActualAmount.toDoubleOrNull(),
                            fuelAmount = dlg.backfillOilAmount.toDoubleOrNull(),
                            referencePrice = dlg.backfillReferencePrice,
                        )
                        // 只有卡片真的画过，这段 8dp 才需要存在
                        if (hasHint) Spacer(Modifier.height(8.dp))
                    }
                    if (hasHint) {
                        // 补录校验提示（用户确认规则：日期边界/重复/里程链/偏差A+B/实付>应付/油箱容量）
                        BackfillPrecheckHint(
                            beforeFirst = dlg.backfillBeforeFirst,
                            sameDayExists = dlg.backfillSameDayExists,
                            mileageConflictType = dlg.backfillMileageConflictType,
                            mileageConflictDate = dlg.backfillMileageConflictDate,
                            mileageConflictValue = dlg.backfillMileageConflictValue,
                            deviationPct = dlg.backfillDeviationPct,
                            deviationExceeded = dlg.backfillDeviationExceeded,
                            overPayable = dlg.backfillOverPayable,
                            overTank = dlg.backfillOverTank,
                            tankCapacity = dlg.backfillTankCapacity,
                            ready = dlg.backfillReady,
                            readyText = stringResource(R.string.koil_ov_bf_ready),
                        )
                    }
                    // 保存失败提示（如唯一约束冲突等）
                    if (dlg.saveError) {
                        Spacer(Modifier.height(8.dp))
                        SaveErrorHint()
                    }
                    // 这 20dp 是「内容块 → 按钮行」的间距：有块真的渲染才画。空态时块下缘
                    // 已由上方列的 top 16dp 撑到位（块模型 ③），再加 20dp 就变成 36dp——
                    // 正是开发者最初抱怨的松散值，条件化后空态 = 16dp，与定稿图一致。
                    if (hasSummary || hasHint || dlg.saveError) {
                        Spacer(Modifier.height(20.dp))
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        GlassDialogButton(
                            onClick = viewModel::cancelBackfill,
                            modifier = Modifier.weight(1f),
                            role = GlassDialogButtonRole.Normal,
                        ) {
                            Text(
                                text = stringResource(R.string.koil_common_cancel),
                                style = MiuixTheme.textStyles.button,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        GlassDialogButton(
                            onClick = viewModel::saveBackfill,
                            modifier = Modifier.weight(1f),
                            enabled = dlg.backfillReady && !dlg.isSavingBackfill,
                            // Primary 角色 = 主色底：录满才亮起，与原来「蓝色可保存」的语义一致
                            role = GlassDialogButtonRole.Primary,
                        ) {
                            Text(
                                text = stringResource(R.string.koil_common_save),
                                style = MiuixTheme.textStyles.button,
                            )
                        }
                    }
                }
            }
        }
    }
}
