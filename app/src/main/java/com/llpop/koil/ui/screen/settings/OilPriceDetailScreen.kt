package com.llpop.koil.ui.screen.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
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
import com.llpop.koil.ui.component.LocalOnGlassSurface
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
import com.llpop.koil.ui.component.gradeLabel
import com.llpop.koil.ui.component.provinceLabel
import com.llpop.koil.ui.theme.KOiLColors
import kotlin.math.roundToInt
import org.koin.androidx.compose.koinViewModel
import com.llpop.koil.ui.component.rememberSnackbar
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.SnackbarDuration
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.screen.formatNotice
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import com.llpop.koil.ui.component.KOiLSegmentedTabRow
import com.llpop.koil.ui.component.KOiLGlassCapsule
import com.llpop.koil.ui.component.rememberCapsuleBackdrop
import com.llpop.koil.ui.component.KOiLPillChevron
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/**
 * 油价明细页：省份（下拉）/油号切换 → 今年累计涨跌汇总 + 价格走势图 + 调价时间线。
 * 由设置页「油價數據庫」卡片入口进入；返回手势/返回按钮回到设置页。
 */
// 拆 item：筛选区 / 空态 / 汇总卡 / 走势卡 / 时间线卡各自成项，
// 滚出视口后不再组合与绘制（原先整页一个 item，Lazy 虚拟化完全失效）
private const val FILTER_KEY = "oil-price-detail-filter"
private const val EMPTY_KEY = "oil-price-detail-empty"
private const val SUMMARY_KEY = "oil-price-detail-summary"
private const val TREND_KEY = "oil-price-detail-trend"
private const val TIMELINE_KEY = "oil-price-detail-timeline"

@Composable
fun OilPriceDetailScreen(
    onBack: () -> Unit,
    /** 宽屏设置双栏的右栏用法：只影响横向 insets，不影响底材 —— 本页任何场景都是纯 surface */
    embedded: Boolean = false,
    viewModel: OilPriceDetailViewModel = koinViewModel(),
    /** 下拉刷新后重读库状态（诊断卡已上移首页，这里只借它刷一次快照） */
    settingsViewModel: SettingsViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val surfaceColor = MiuixTheme.colorScheme.surface
    val backdrop = rememberBlurBackdrop()

    val listState = rememberLazyListState()
    // 省份 / 年份筛选：按钮自身就是弹出锚点，菜单从按钮的圆角形状长成面板，
    // 收起时反向收回按钮（共享元素形变）。
    // 锚点同时承载按钮的玻璃材质：展开时材质与图标交给弹层，不需要额外淡出动画。
    var showProvincePopup by remember { mutableStateOf(false) }
    var showYearPopup by remember { mutableStateOf(false) }
    val provinceAnchor = rememberGlassPopupAnchor()
    val yearAnchor = rememberGlassPopupAnchor()
    val scope = rememberCoroutineScope()

    // 本页不画壁纸、也没有任何壁纸开关：恒定关闭壁纸绘制并铺 surface 底。
    // 顶栏与卡片的玻璃只采本页这层纯 surface，页面上不存在动态成分。
KOiLScreenScaffold(
    // 合并页：库状态 / 来源 / 同步流水与调价明细在同一个页面，标题取整块数据的位置名
    // 页面只剩调价明细：标题按内容叫「調價記錄」；省份 / 年份挪到顶栏右侧两颗图标按钮
    title = stringResource(R.string.koil_pdb_detail_title),
    ownWallpaper = true,
    // 双栏从栏：横向只吃 End 侧安全区（与关于页 embedded 同口径）
    startAlreadyReserved = embedded,
    backdrop = backdrop,
    listState = listState,
    navigationIcon = { BackNavigationIcon(onClick = onBack) },
    actions = {
        // GlassIconButton + glassPopupAnchor(cornerRadius = ButtonSize/2)，
        // 图标上再挂 glassPopupAnchorContent，按钮玻璃与菜单面板在开合时交接。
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
        // 年份：没有年份可选时不出入口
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
    // 两个菜单挂在顶栏之上的整页覆盖槽位：同样压在顶栏之上，不会被顶栏裁剪。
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
                                // 数据键是中文省名（DB 主键），这里只换显示名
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
    // —— 明细页整体滚动容器（LazyColumn + contentPadding 页面骨架）——
    // 筛选区 / 汇总卡 / 走势卡 / 时间线卡各为一个 item：滚出视口即停止
    // 组合与绘制，纵向滑动只承担进入视口的那部分。
    // 下拉刷新：包住整页列表（官方用法：contentPadding 与列表同值；
    // app bar 的滚动连接由 pageScrollModifiers 负责，不再重复喂给 PullToRefresh）
    val detailContentPadding = pageContentPadding(innerPadding, extraTop = 12.dp)

    val detailRefreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val detailRefreshNotice by viewModel.refreshNotice.collectAsStateWithLifecycle()
    val detailSnackbar = rememberSnackbar(
        duration = SnackbarDuration.Long,
        withDismissAction = true,
    )
    // formatNotice 是 @Composable（内部 stringResource），必须在组合期解析，不能放进副作用
    val detailRefreshText = detailRefreshNotice?.let { notice ->
        notice.key?.let { formatNotice(it, notice.args) }
    }
    LaunchedEffect(detailRefreshNotice) {
        if (detailRefreshNotice != null) {
            if (detailRefreshText != null) detailSnackbar(detailRefreshText)
            viewModel.consumeRefreshNotice()
        }
    }
    // 刷新提示的四段文案跟随应用语言：库默认是硬编码英文
    val refreshTexts = listOf(
        stringResource(R.string.koil_ptr_pull),
        stringResource(R.string.koil_ptr_release),
        stringResource(R.string.koil_ptr_refreshing),
        stringResource(R.string.koil_ptr_done),
    )
    // 刷新指示器由库按「自身容器宽度」居中，容器必须是内容区而不是整屏：
    // 这一页在宽屏单栏时内容要让开侧栏（contentPadding 的 start 就是让位宽度），
    // 指示器容器不跟着让位，就会被整屏居中、视觉上偏左半个让位宽度。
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
            // 录制层由 KOiLScreenScaffold 的外层 Box 统一挂载；这里再挂一次同一个
            // backdrop 会造成绘制期重入 record → "Recording currently in progress" 闪退
            .pageScrollModifiers(
                enableScrollEndHaptic = true,
                showTopAppBar = true,
                topAppBarScrollBehavior = scrollBehavior,
            ),
        // 下拉刷新自己接管 overScroll，列表侧关掉，避免两层回弹
        overscrollEffect = null,
        // 横向边距由四张卡的 outerHorizontalPadding(12dp) 承担；
        // 顶部在顶栏下方再让 12dp 呼吸（extraTop），随顶栏折叠联动
        contentPadding = verticalPadding,
    ) {
        // —— 调价记录（诊断与同步卡已上移首页）——
        item(key = FILTER_KEY) {
        Column(modifier = Modifier.fillMaxWidth()) {

        // —— 油号分段（省份 / 年份选择已移到顶栏右侧两个图标按钮）——

        // —— 油号用官方 GlassSegmentedTabRow（一条轨道 + 轨道内指示块滑动）——
        // 分段控件的索引与回调在数据不变时保持同一实例，
        // 避免 TabRow 每次重组都收到新 lambda 而整段重组
        val gradeIndex = remember(state.grades, state.grade) {
            state.grades.indexOf(state.grade).coerceAtLeast(0)
        }
        val onGradeSelect: (Int) -> Unit = remember(state.grades) {
            { idx: Int -> viewModel.selectGrade(state.grades[idx]) }
        }
        // 全 App 唯一分段控件：与数据总览、导入页签同一套材质、描边、按压与滑动动画
        KOiLSegmentedTabRow(
            tabs = state.grades.map { gradeLabel(it) },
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
        // 轨道与下方卡片之间留白：玻璃轨道贴边会显得和卡片粘在一起
        Spacer(Modifier.height(12.dp))
        }

        if (state.items.isEmpty()) {
            item(key = EMPTY_KEY) {
            // —— 空态 ——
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
            // —— 涨跌汇总卡：两行（最新价与净涨跌 / 调价次数统计）合成一段卡片 ——
            // 别再拆成上下两段：分段拼接会在接缝处漏出一条贯穿卡片全宽的浅线
            // （两段各自 squircleSurface 抗锯齿的结果），它盖住真正的分割线，
            // 看起来就像「分割线顶到了卡片两边」。合并成单段后接缝不存在，
            // 分割线按行内边距内缩，与单元格文字左右对齐。
            CardSegment(
                isFirst = true,
                isLast = true,
                outerBottomPadding = 12.dp,
                glass = true,
            ) {
                // 水平内距交给容器（与数据页一致）：线本身不写水平内距，跟着容器走
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = KOiLSpace.CardInset),
                ) {
                    // —— 第一行：最新价格（前，大号突出）+ 今年净涨跌（后）——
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
                            value = if (state.netChange >= 0) {
                                stringResource(R.string.koil_pdb_net_up, state.netChange)
                            } else {
                                stringResource(R.string.koil_pdb_net_down, -state.netChange)
                            },
                            valueColor = if (state.netChange >= 0) UpColor else DownColor,
                        )
                    }
                    // 两格（最新价 / 净涨跌）与三格（上调 / 下调 / 搁浅）之间的分割线：
                    // 水平内缩由上面的 Column 给（与数据页的分割线同一套用法）。
                    KOiLHorizontalDivider()
                    // —— 第二行：上调次数 / 下调次数 / 搁浅次数 ——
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
            // —— 价格走势图（套圆角卡片，与汇总卡视觉统一）——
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
            // —— 调价时间线（最新在上）——
            // 左轨道（涨红/跌绿/搁浅空心灰 + 淡色竖线串起节奏），
            // 右侧每行一条贯穿全宽的幅度导轨（彩段长度 = |幅度| / 区间最大幅度），
            // 避免「只有两行文字、中间一大片空」。
            val timeline = remember(state.items) { state.items.asReversed() }
            // 归一化基准：当前筛选区间的最大单次幅度。取不到时退化为 1 元，
            // 避免全 0 导致除零（coerceAtLeast 兜底）。
            val maxAbsDiff = remember(timeline) {
                timeline.maxOfOrNull { kotlin.math.abs(it.diff ?: 0.0) }
                    ?.coerceAtLeast(0.01) ?: 1.0
            }
            // 时间线整体作为一段卡片：组底距挂在 CardSegment 上，
            // 末项换成别的内容也不会丢
            CardSegment(
                isFirst = true,
                isLast = true,
                outerBottomPadding = 12.dp,
                // 明细行本来就是「上下两行信息 + 一条导轨」的紧凑排布，容器内距太小的时候
                // 首行几乎贴着卡顶、读起来像被裁掉一截。12 → 16 仍然偏近，这一档给到 20dp：
                // 首行「¥8.04」上方留出与卡顶同口径的一档呼吸，和卡内行距同一节奏。
                insidePadding = PaddingValues(horizontal = 16.dp, vertical = 20.dp),
                // 与上方两张卡统一走全站玻璃参数；模糊/壁纸关闭或不支持 RuntimeShader 时回落实色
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

