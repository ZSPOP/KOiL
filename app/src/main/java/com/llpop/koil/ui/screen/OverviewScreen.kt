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

            // 加油历史 = 月度索引：一行一个月，点进去才是该月每一笔。
            // 逐笔记录搬到月度明细页（/Route.MonthDetail），这里不再渲染记录卡：
            // 两处同时摆同一份流水，改动和口径都要维护两遍。
            // 年份组整体作为一个 lazy item：它是一张卡（父行 + 内嵌月份行），拆成多个 item
            // 就拼不回同一个容器底与 10dp 的行缝。一年最多 12 行，item 内部一次组合可接受。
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
    OverviewBackfillSheet(dlg = dlg, viewModel = viewModel)
}
