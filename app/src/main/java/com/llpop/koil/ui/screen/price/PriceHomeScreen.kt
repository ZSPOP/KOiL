package com.llpop.koil.ui.screen.price

import android.Manifest
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.key
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.llpop.koil.R
import com.llpop.koil.data.location.LocationHelper
import com.llpop.koil.data.oil.ForecastDirection
import com.llpop.koil.data.oil.forecastDirection
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.ui.component.CardItem
import com.llpop.koil.ui.component.GlassPopupOverlay
import com.llpop.koil.ui.component.KOiLGlassCapsule
import com.llpop.koil.ui.component.KOiLGlassDialog
import com.llpop.koil.ui.component.KOiLHorizontalDivider
import com.llpop.koil.ui.component.KOiLPillChevron
import com.llpop.koil.ui.component.KOiLScreenScaffold
import com.llpop.koil.ui.component.KOiLSpace
import com.llpop.koil.ui.component.blur.rememberBlurBackdrop
import com.llpop.koil.ui.component.groupedCardItems
import com.llpop.koil.ui.component.icons.KOiLIcons
import com.llpop.koil.ui.component.pageContentPadding
import com.llpop.koil.ui.component.pageScrollModifiers
import com.llpop.koil.ui.component.provinceLabel
import com.llpop.koil.ui.component.rememberCapsuleBackdrop
import com.llpop.koil.ui.component.rememberPopupBackdrop
import com.llpop.koil.ui.component.rememberSnackbar
import com.llpop.koil.ui.screen.add.AddUiState
import com.llpop.koil.ui.screen.add.AddViewModel
import com.llpop.koil.ui.screen.PROVINCES
import com.llpop.koil.ui.screen.formatNotice
import com.llpop.koil.ui.screen.settings.SettingsUiState
import com.llpop.koil.ui.screen.PriceDbSection
import com.llpop.koil.ui.screen.settings.SettingsViewModel

import com.llpop.koil.ui.theme.KOiLColors
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.llpop.koil.ui.component.fontScaled
import org.koin.androidx.compose.koinViewModel
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Location
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 油价页（P2 位置迁移）：只承载原首页的「最新油价卡」，卡片内部样式与行为保持原样。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun PriceHomeScreen(
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
    /** 点资料库卡右列「記錄」胶囊：打开调价记录（明细）页 */
    onOpenRecords: (() -> Unit)? = null,
    viewModel: AddViewModel = koinViewModel(),
    /** 库状态/流水/重新校验：与设置页、明细页同一份（Activity 域单例） */
    settingsViewModel: SettingsViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pdbUpdating by settingsViewModel.priceDbUpdating.collectAsStateWithLifecycle()
    // 流水单独订阅：写完立刻上屏，不等重字段快照重读
    val pdbHistory by settingsViewModel.syncHistory.collectAsStateWithLifecycle()
    /** 资料库数据卡要用同一份 SettingsUiState（自动更新开关等） */
    val pdbUiState: SettingsUiState by settingsViewModel.uiState.collectAsStateWithLifecycle()
    // 一次性反馈统一走全局 Snackbar（挂在根宿主，切页不丢）
    val snackbar = rememberSnackbar()
    val exportNotice by settingsViewModel.exportMessage.collectAsStateWithLifecycle()
    val exportText = exportNotice.key?.let { formatNotice(it, exportNotice.args) }
    LaunchedEffect(exportNotice) {
        if (exportText != null) {
            snackbar(exportText)
            settingsViewModel.clearExportMessage()
        }
    }

    val locationHelper = org.koin.compose.koinInject<LocationHelper>()
    // 定位权限提醒弹窗显隐
    val showPermissionDialog = remember { mutableStateOf(false) }
    val locateToast = uiState.locateMessage?.let {
        stringResource(R.string.koil_add_locate_switched, it)
    }
    LaunchedEffect(uiState.locateMessage, locateToast) {
        if (locateToast != null) {
            snackbar(locateToast)
            viewModel.clearLocateMessage()
        }
    }
    // 首次打开：未授权定位时自动弹出定位权限提醒引导（仅一次，之后由用户主动点击定位按钮）
    val settings = org.koin.compose.koinInject<AppSettings>()
    LaunchedEffect(Unit) {
        if (!locationHelper.hasPermission() && !settings.hasPromptedLocation.first()) {
            settings.setHasPromptedLocation(true)
            showPermissionDialog.value = true
        }
    }
    val locationPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions(),
    ) { permissions ->
        val granted = permissions.entries.any { it.value }
        if (granted) viewModel.locateProvince()
    }

    val listState = rememberLazyListState()
    val pageBackdrop = rememberBlurBackdrop()
    KOiLScreenScaffold(
        title = stringResource(R.string.koil_app_name),
        modifier = modifier,
        backdrop = pageBackdrop,
        listState = listState,
        actions = {
            // 定位入口上移到顶栏，与「調價記錄」页那枚同形态（GlassIconButton + 28dp 定位符号）；
            // 卡头那枚小 chip 随之删掉，卡头只剩标题与省份胶囊。动作不变：有权限直接定位，
            // 无权限先弹引导。
            GlassIconButton(
                onClick = {
                    if (locationHelper.hasPermission()) {
                        viewModel.locateProvince()
                    } else {
                        showPermissionDialog.value = true
                    }
                },
            ) {
                Icon(
                    imageVector = MiuixIcons.Symbol.Location.toImageVector(),
                    contentDescription = stringResource(R.string.koil_add_locate_cd),
                    tint = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.size(28.dp),
                )
            }
        },
    ) { innerPadding, topPadding, scrollBehavior, pageBackdrop ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .pageScrollModifiers(
                    enableScrollEndHaptic = true,
                    showTopAppBar = true,
                    topAppBarScrollBehavior = scrollBehavior,
                )
                .imePadding(),
            overscrollEffect = null,
            contentPadding = pageContentPadding(innerPadding, extraBottom = bottomPadding),
        ) {
            // 油价四宫格：一组一卡
            groupedCardItems(
                keyPrefix = "price_oilPrice",
                outerBottomPadding = 12.dp,
                items = listOf(
                    CardItem("oilPrice") {
                        OilPriceCard(
                            uiState = uiState,
                            onProvinceSelect = viewModel::setProvince,
                            backdrop = pageBackdrop,
                        )
                    },
                ),
            )

            // 调价预测卡：窗口日 + 建议 + 机制预测 + 数据时点，独立成卡
            if (uiState.showPriceAdjust && uiState.nextAdjustDate != null) {
                groupedCardItems(
                    keyPrefix = "price_forecast",
                    outerBottomPadding = 12.dp,
                    items = listOf(CardItem("forecast") { PriceForecastCard(uiState) }),
                )
            }

            // 油价资料库数据卡（原设置页「油價資料庫」首卡）：「最近同步」卡头 + 年度宫格
            // （期数/省份/油号/记录数）+ 状态行 + 最近两条流水 + 两个源。
            // 原来卡头与流水是单独一张卡，这里并成一张 —— 两段讲的是同一件事（这个库新不新），
            // 分成两张卡只是多一层卡头、卡缝，读起来要跨条缝才能对上「最新」和「几时核的」。
            groupedCardItems(
                keyPrefix = "price_pricedb",
                items = listOf(
                    CardItem("pricedb") {
                        PriceDbSection(
                            viewModel = settingsViewModel,
                            uiState = pdbUiState,
                            onOpenRecords = onOpenRecords,
                            syncHistory = pdbHistory,
                            syncUpdating = pdbUpdating,
                            onRecheckSync = { settingsViewModel.checkPriceDbNow() },
                        )
                    },
                ),
            )

        }
    }

    // 定位权限提醒弹窗（未授权时点击定位按钮弹出，去授权→拉起系统权限请求）
    if (showPermissionDialog.value) {
        PermissionDialog(
            onGrant = {
                showPermissionDialog.value = false
                locationPermissionLauncher.launch(
                    // 省份级反查只需要 COARSE；Manifest 也只声明了它。
                    arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                )
            },
            onDismiss = { showPermissionDialog.value = false },
        )
    }
}

// ===== 定位权限提醒弹窗 =====
@Composable
private fun PermissionDialog(
    onGrant: () -> Unit,
    onDismiss: () -> Unit,
) {
    KOiLGlassDialog(
        show = true,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.koil_add_loc_permission_title),
    ) {
        Column {
            Text(
                text = stringResource(R.string.koil_add_loc_permission_message),
                fontSize = KOiLType.Body,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(KOiLSpace.GroupGap),
            ) {
                GlassDialogButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Normal,
                ) {
                    Text(
                        text = stringResource(R.string.koil_add_loc_cancel),
                        style = MiuixTheme.textStyles.button,
                    )
                }
                GlassDialogButton(
                    onClick = onGrant,
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Normal,
                ) {
                    Text(
                        text = stringResource(R.string.koil_add_loc_grant),
                        style = MiuixTheme.textStyles.button,
                    )
                }
            }
        }
    }
}

// ===== 油价卡头部的迷你胶囊按钮 =====
// ===== 油价四宫格卡 =====
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OilPriceCard(
    uiState: AddUiState,
    onProvinceSelect: (String) -> Unit,
    backdrop: LayerBackdrop?,
) {
    val showProvincePicker = remember { mutableStateOf(false) }
    var provinceBounds by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    // 展开时胶囊随面板淡出（与调价记录页 DropdownPill 同手感）；淡出期间改走兜底实底，
    // 不走玻璃：同屏挂上 GlassDropdownPopup 后，这枚胶囊的 glassPanel 会把壁纸层采成黑色
    // （模糊关掉即消失），所以只在完全收起（alpha 归 1）时用玻璃。
    val provincePillAppear by animateFloatAsState(
        targetValue = if (showProvincePicker.value) 0f else 1f,
        animationSpec = tween(180),
        label = "homeProvincePillAppear",
    )
    val provincePillBackdrop = rememberCapsuleBackdrop(provincePillAppear)
    // 主题感知配色：深色下用柔和亮蓝主色 + 蓝色柔光容器底（避免亮色调 PrimaryContainer 发白突兀），浅色保持原样
    // 主题是设置项（跟随系统/浅色/深色）：必须读实际生效值，读系统值会在手动主题下反色
    val dark = LocalKOiLDarkTheme.current
    val accent = MiuixTheme.colorScheme.primary            // 深色=#0A84FF 柔和亮蓝 / 浅色=#0071E3
    // 玻璃卡内的小胶囊按钮不能再铺实色灰：0.6 alpha 的 surfaceVariant 叠在采样玻璃上会
    // 变成一块「贴片」，与周围透出的底色断开。玻璃面上换成 onSurface 的低 alpha 中性薄涂，
    // 可点的语义由图标/箭头自身承担。
    // 深色档与「油耗偏高」共用 AttentionNight：同为「需要注意」语义，不再各留一个值。
    val urgentColor = if (dark) KOiLColors.AttentionNight else KOiLColors.AttentionDay
    Column(
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 13.dp, bottom = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = KOiLIcons.FuelPump,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                // 标题不带省份：省份只由右侧胶囊承载，避免同一行里把省份说两遍；
                // 版本号在首页不再出现（设置页「油价数据库」与调价记录页都有）。
                // 仍保留按 0.92 缩字兜底，英文等更长文案不会折行。
                var titleScale by remember { mutableFloatStateOf(1f) }
                Text(
                    text = stringResource(R.string.koil_add_latest_price_title),
                    // 三张首页卡头同一档：16sp / SemiBold
                    fontSize = KOiLType.Title * titleScale,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.onBackground,
                    maxLines = 1,
                    softWrap = false,
                    onTextLayout = { if (it.hasVisualOverflow && titleScale > 0.6f) titleScale *= 0.92f },
                )
            }
            // 省份胶囊：直接复用调价记录页那一枚（同一 KOiLGlassCapsule、同一 KOiLType.Body Medium
            // 文字、同一枚单折线 KOiLPillChevron）。展开时随面板一起淡出、折线翻上来；
            // 淡出期间改走兜底实底（见上面 provincePillBackdrop 的说明）。
            KOiLGlassCapsule(
                // 量的是胶囊本体（含 12×6 内距），不是里面那行文字：面板才能贴着胶囊下缘展开
                modifier = Modifier.onGloballyPositioned { provinceBounds = it.boundsInWindow() },
                backdrop = provincePillBackdrop,
                surfaceAlpha = provincePillAppear,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                onClick = { showProvincePicker.value = true },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        // 省份是数据库主键（中文），显示层用本地化名
                        text = provinceLabel(uiState.viewProvince),
                        fontSize = KOiLType.Body,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onBackground,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Spacer(Modifier.width(5.dp))
                    KOiLPillChevron(
                        expanded = showProvincePicker.value,
                        tint = MiuixTheme.colorScheme.onBackground,
                    )
                }
            }
            // 统一走根宿主的玻璃面板（与数据总览补录/编辑窗同一套 GlassPopupOverlay）
            GlassPopupOverlay(
                show = showProvincePicker.value,
                anchorBounds = provinceBounds,
                backdrop = rememberPopupBackdrop(),
                onDismissRequest = { showProvincePicker.value = false },
                maxHeight = 360.dp,
            ) {
                PROVINCES.forEach { p ->
                    GlassPopupItem(
                        text = provinceLabel(p),
                        selected = p == uiState.viewProvince,
                        onClick = {
                            onProvinceSelect(p)
                            showProvincePicker.value = false
                        },
                    )
                }
            }
        }
        // 卡头与四宫格之间的分段线：与「最近同步」卡头下那条同一份定义（KOiLHorizontalDivider），
        // 左右内距沿用卡身 16dp，不再各页自画一条。
        Spacer(Modifier.height(12.dp))
        KOiLHorizontalDivider()
        Spacer(Modifier.height(12.dp))
        // 1+3 主从宫格：主格放「当前油号」（跟随设置里的默认油号，录入页同一口径），
        // 右列三条放其余三档。与设置页「油價資料庫」那张卡同一套主从比例（1.18 : 1）
        // 与 150dp 宫格高 —— 两张卡同族，页面之间不用重新学一遍布局。
        // 价格与涨跌仍取 viewProvince 口径（priceMap / viewDeltas），切省四格立即跟着变。
        val heroGrade = uiState.oilGrade.takeIf { it in FUEL_GRADES } ?: FUEL_GRADES.first()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(fontScaled(150.dp)),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HomeQuoteHero(
                // 与右列等宽（202.5dp）：宽度富余的是主格（119dp 内容 / 217.7dp 框），
                // 紧张的是右列（127dp 内容 / 184dp 框）。等宽后主从只由字号与涨跌区分，
                // 右列四位数价格也不再顶到边。
                modifier = Modifier.weight(1f).fillMaxHeight(),
                tag = fuelTagOf(heroGrade),
                price = uiState.priceMap[heroGrade],
                delta = uiState.viewDeltas[heroGrade],
                priceDate = uiState.viewDeltaPriceDates[heroGrade],
                stranded = heroGrade in uiState.viewStranded,
            )
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(fontScaled(8.dp)),
            ) {
                FUEL_GRADES.filter { it != heroGrade }.forEach { grade ->
                    HomeQuoteRow(
                        modifier = Modifier.weight(1f),
                        tag = fuelTagOf(grade),
                        price = uiState.priceMap[grade],
                    )
                }
            }
        }
    }
}

/** 四档油号的主键顺序：主格取其一，其余按此顺序排在右列。 */
private val FUEL_GRADES = listOf("92", "95", "98", "0")

@Composable
private fun fuelTagOf(grade: String): String =
    if (grade == "0") {
        stringResource(R.string.koil_pdb_fuel_diesel)
    } else {
        stringResource(R.string.koil_pdb_fuel_tag, "$grade#")
    }

/** 描边油号标签：主格与右列同档（11.5sp），只差容器宽度。 */
@Composable
private fun FuelTag(text: String) {
    Text(
        text = text,
        fontSize = KOiLType.CaptionXLarge,
        color = MiuixTheme.colorScheme.onBackgroundVariant,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .border(
                width = 1.dp,
                color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.13f),
                shape = RoundedCornerShape(8.dp),
            )
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/**
 * 主格：与设置页数据卡的主块同一套骨架 —— 顶行油号、中间 48sp 主读数水平垂直居中、
 * 底行「較 12-08  下調 ¥0.35」。
 *
 * 涨跌不做成角标徽章：右列 184dp 宽，一条里塞「油号 + 价格 + 徽章」时徽章会被压到
 * 只剩一个箭头（真机实测三条全被裁）。挪到底行当文字后，主格成了这张卡唯一的涨跌出口，
 * 信息反而更全 —— 连「跟哪一天的价比」一起说出来，不用再猜。
 */
@Composable
private fun HomeQuoteHero(
    tag: String,
    price: Double?,
    delta: Double?,
    priceDate: String?,
    stranded: Boolean,
    modifier: Modifier = Modifier,
) {
    // 涨跌是否可见按显示口径判（四舍五入到分后非零），不再用 abs >= 0.005 的魔数：
    // 「半分」在这个口径下会显示成 ¥0.01，就不该被吞掉。
    val deltaValue = delta?.takeIf { !NumberFormat.isZeroAtDisplay(it) }
    val priceText = price?.let { NumberFormat.measure(it) } ?: "--"
    // 三行槽高 = 右列三条的实际槽位：45 / 60 / 45（合计 150dp），右列是 44.7 / 44.7 / 44.7
    // 加两条 8dp 缝，中心 22.3 / 75 / 127.7。这样主格「92#」与右列「95#」同一条水平中心线，
    // 主格底行「11-27 調價 · 下調 ¥0.35」与右列「0# 柴油」同一条中心线，不再各自飘。
    // 中间槽给 60dp 而不是 54dp：48sp 价格行高约 62dp，槽高不足时 Text 会按父约束压行高、
    // 把字形底裁掉（上一个版本在 54dp 里溢出 4dp，靠字形本身撑住才没被裁，紧到没余量）。
    // 价格中心落在 75dp，与右列中间那条（10.71）同线 —— 48sp 不可能与首条 8.71 同线，
    // 首条槽只有 44.7dp，价格中心放进去会向上溢出块外。
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.055f)),
    ) {
        // 行 1：油号（中心对齐右列第 1 条）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(fontScaled(45.dp))
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            FuelTag(tag)
        }
        // 行 2：主读数（中心对齐右列第 2 条）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(fontScaled(60.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = "¥",
                    fontSize = KOiLType.Headline,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.onBackground,
                    modifier = Modifier
                        .alignByBaseline()
                        .padding(end = 4.dp),
                )
                Text(
                    text = priceText,
                    fontSize = KOiLType.DisplayHero,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = KOiLLineHeight.LineSixtyTwo,
                    letterSpacing = (-0.5).sp,
                    color = MiuixTheme.colorScheme.onBackground,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.alignByBaseline(),
                )
            }
        }
        // 行 3：左「12-10 調價」右「下調 ¥0.35」/「搁浅·不作调整」（中心对齐右列第 3 条）。
        // 左端日期是**窗口日**（这一轮调价是哪个窗口执行的），生效日 = 窗口日 + 1，已在数据层换好。
        // 搁浅窗口没有涨跌额，但这一行不能空着：写「搁浅·不作调整」，
        // 否则搁浅一出现整行消失，看起来像价格来历丢了。
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(fontScaled(45.dp))
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            // 只要有窗口日就画这一行：有来历却一行不画，比文案不准更像「数据丢了」。
            // 右侧文案三态：搁浅 → 不作调整；差值按显示口径可见 → 上调/下调；其余（无基准、
            // 显示口径为零）→ 留空，只留左侧日期。
            if (priceDate != null) {
                val d = deltaValue
                val tone = when {
                    stranded || d == null -> MiuixTheme.colorScheme.onBackgroundVariant
                    d > 0 -> KOiLColors.PriceUp
                    else -> KOiLColors.PriceDown
                }
                val label = when {
                    stranded -> stringResource(R.string.koil_home_price_stranded)
                    d != null && d > 0 ->
                        stringResource(R.string.koil_home_price_up, NumberFormat.measure(kotlin.math.abs(d)))
                    d != null ->
                        stringResource(R.string.koil_home_price_down, NumberFormat.measure(kotlin.math.abs(d)))
                    else -> ""
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.koil_pdb_main_label_year, priceDate),
                        fontSize = KOiLType.CaptionXLarge,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                        maxLines = 1,
                    )
                    Spacer(Modifier.weight(1f))
                    if (label.isNotEmpty()) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = label,
                            fontSize = KOiLType.CaptionXLarge,
                            fontWeight = if (stranded) FontWeight.Normal else FontWeight.Medium,
                            color = tone,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** 右列三条：油号（左）+ 价格（右）+ 涨跌徽章（最右），三条徽章右缘共线。 */
@Composable
private fun HomeQuoteRow(
    tag: String,
    price: Double?,
    modifier: Modifier = Modifier,
) {
    val priceText = price?.let { NumberFormat.measure(it) } ?: "--"
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.055f))
            // 右列只有 ~184dp 宽。一条里塞「油号 + 20sp 价格 + 涨跌徽章」三件时，
            // 12sp 徽章会被压到只剩一个箭头（真机实测 95#/98#/0# 三条全被裁）。
            // 这里右列不放涨跌 —— 涨跌只留在主格；右列只讲「哪一档、多少钱」，
            // 价格恢复 20sp、内边回到 10dp，一行只两件，宽度富余 ~30dp。
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FuelTag(tag)
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = "¥",
                // 与数字同比例：11.5sp / 21sp = 0.55（原来 11/20 也是 0.55），
                // 只改数字不改符号会立刻显得头重脚轻。
                fontSize = KOiLType.CaptionXLarge,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onBackground,
                modifier = Modifier
                    .alignByBaseline()
                    .padding(end = 2.dp),
            )
            Text(
                text = priceText,
                // 20 → 21sp（DisplayLarge 那半档）：比四格时期只大一格，
                // 条高 44.67dp 里上下各留 ~11dp，不会顶到圆角，也不会压过主格 48sp。
                fontSize = KOiLType.DisplayLarge,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.3).sp,
                color = MiuixTheme.colorScheme.onBackground,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.alignByBaseline(),
            )
        }
    }
}

/**
 * 调价预测卡：卡头（标题 + 窗口时刻 + 建议胶囊）→ 机制预测 → 数据时点。
 *
 * 整张卡只有一层玻璃：原先内部还垫了一个带圆角底色和左侧 4dp 竖条的强调块，
 * 加上四周内距就成了「框中框」，现在底色块、圆角、竖条全部去掉，内容直接铺在
 * 卡身里，强调交给文字颜色与徽章本身。数据全来自 AddUiState。
 */
@Composable
private fun PriceForecastCard(uiState: AddUiState) {
    val accent = MiuixTheme.colorScheme.primary
    Column(
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 13.dp, bottom = 16.dp),
    ) {
        // 调价窗口提示（对齐 Web 三块式：预计调价元/吨 · 折合元/升 · 建议）
        // 由设置页「油价调整窗口提醒」开关控制显示（开显示，关隐藏）
        if (uiState.showPriceAdjust) uiState.nextAdjustDate?.let { nextDate ->
            val forecast = uiState.forecastAmount
            val perLiter = uiState.perLiterEquivalent
            val rising = forecast != null && forecast > 0
            // 搁浅判定要先于建议计算：stranded 依赖 eiaSource + 方向，原先写在 forecast != null
            // 块内，导致建议只能看到涨/跌两态，搁浅时误显示「建议等降价」。
            val eiaSource = uiState.forecastSource != "腾讯"
            val direction = forecast?.let { forecastDirection(it) }
            val stranded = eiaSource && direction == ForecastDirection.STRANDED
            // 估算失败时不驱动建议——历史涨跌不预示下一轮方向（因果不成立），不给任何建议徽章；
            // forecast==null 时下方按原因分两种空态：汇率没取到显示「汇率获取中」，其余什么都不显示
            val suggestion = when {
                forecast == null -> ""
                stranded -> stringResource(R.string.koil_add_suggest_stranded)
                rising -> stringResource(R.string.koil_add_suggest_early)
                else -> stringResource(R.string.koil_add_suggest_wait)
            }
            // 结论色跟涨跌走，与 2×2 徽章、走势图同一口径：涨红、跌绿、搁浅灰。
            // 紧迫度不再占正文颜色，交给标题后那颗点（≤3 天橘，否则灰）和「建議提前加油」文案。
            val conclusionColor = when {
                stranded -> MiuixTheme.colorScheme.onBackgroundVariant
                rising -> KOiLColors.PriceUp
                else -> KOiLColors.PriceDown
            }
            val suggestionColor = conclusionColor
            val textColor = conclusionColor
            // 卡头：标题在左、建议徽章在右——徽章是对这一轮调价的结论，放在卡头最显眼处
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 与「最新油价」同构：22dp 图标槽 + 8dp 间距，标题文字与其它卡头同一 x 起点
                Icon(
                    imageVector = KOiLIcons.Timer,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.koil_add_forecast_title),
                    fontSize = KOiLType.Title,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // 窗口时刻跟在标题后面（点 + 「MM-dd 24:00」），与标题连成一句读；
                // 原来单独一行「下輪調價窗口 …」已删掉
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(MiuixTheme.colorScheme.onBackground),
                )
                Spacer(Modifier.width(6.dp))
                // 与标题同一档字号/颜色：读成「調價預測 12-10」一句。
                // 「24:00」每轮都一样（窗口日 24:00 生效），写上去只是重复，去掉只留日期。
                Text(
                    text = nextDate.let { if (it.length >= 5) it.substring(5) else it },
                    fontSize = KOiLType.Title,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onBackground,
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                if (suggestion.isNotEmpty()) {
                    Spacer(Modifier.width(10.dp))
                    // 与「重新校驗」同一枚玻璃胶囊，只把文字颜色换成建议色
                    KOiLGlassCapsule(
                        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = suggestion,
                            fontSize = KOiLType.CaptionLarge,
                            fontWeight = FontWeight.Medium,
                            color = suggestionColor,
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            KOiLHorizontalDivider()
            Spacer(Modifier.height(12.dp))
            if (forecast != null) {
                // 头行给结论（「機制預測：上調約 X 元/噸」），随后是数据时点行；
                // 免责句并进数据时点行末尾的括号里，不再单独占一行。
                // 官方搁浅门槛：|幅度| < 50 元/吨本轮不作调整。不单独分支就会显示
                // 「预计下调约 0 元/吨」或「预计上调约 47 元/吨」，用户以为会调、公告却是「不调」
                val headRes = when {
                    stranded -> R.string.koil_add_forecast_mech_stranded
                    eiaSource && direction == ForecastDirection.UP -> R.string.koil_add_forecast_mech_up
                    eiaSource -> R.string.koil_add_forecast_mech_down
                    rising -> R.string.koil_add_forecast_single_up
                    else -> R.string.koil_add_forecast_single_down
                }
                // 折合值的方向必须与 headRes 同源：EIA 源走向量 direction（含搁浅），
                // 腾讯源只有涨/跌两态。不能只看 rising（forecast > 0），否则搁浅时
                // 会出现「机制预测：搁浅」+「折合约涨」的自相矛盾。
                // 搁浅不显示折合：<50 元/吨 折不到 0.04 元/升，四舍五入常显示 0.00。
                val perLiterRes = when {
                    stranded -> null
                    eiaSource && direction == ForecastDirection.UP -> R.string.koil_add_forecast_per_liter_up
                    eiaSource -> R.string.koil_add_forecast_per_liter_down
                    rising -> R.string.koil_add_forecast_per_liter_up
                    else -> R.string.koil_add_forecast_per_liter_down
                }
                val perLiterText = if (perLiterRes != null && perLiter != null) {
                    stringResource(perLiterRes, kotlin.math.abs(perLiter))
                } else {
                    ""
                }
                Text(
                    text = stringResource(
                        headRes,
                        kotlin.math.abs(forecast).toInt().toString(),
                    ) + perLiterText,
                    fontSize = KOiLType.BodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = textColor,
                )
                if (eiaSource) {
                    // 样本天数恒显示：满窗口也写「已计入 10 个交易日」，
                    // 只在 <10 时显示会让满窗口看起来像没标样本的最终值。
                    // 脚注只保留两段事实：数据截至哪天、算进了几个交易日，末尾拼免责句。
                    val meta = buildList {
                        uiState.forecastDataDate?.let {
                            add(
                                stringResource(
                                    R.string.koil_add_forecast_as_of,
                                    it.takeLast(5),
                                ),
                            )
                        }
                        uiState.forecastSampleDays?.let {
                            add(stringResource(R.string.koil_add_forecast_sample, it))
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = meta.joinToString(
                            stringResource(R.string.koil_add_forecast_meta_sep),
                        ) + stringResource(R.string.koil_add_forecast_caveat_inline),
                        fontSize = KOiLType.BodySmall,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                } else {
                    // 无 EIA 时没有「截至」行，免责句仍需出现，单独作末段
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = stringResource(R.string.koil_add_forecast_caveat),
                        fontSize = KOiLType.BodySmall,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
                if (uiState.forecastFxStale) {
                    // 汇率缓存超 90 天：数值仍给出（有边界比没有好），但如实告知数据旧
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.koil_add_forecast_fx_stale),
                        fontSize = KOiLType.BodySmall,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
            } else if (uiState.forecastFxMissing) {
                // 与普通「待检测」区分开：这是汇率没取到，不是 EIA/腾讯都挂了
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.koil_add_forecast_fx_pending),
                    fontSize = KOiLType.CaptionLarge,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            }
        }
    }
}
