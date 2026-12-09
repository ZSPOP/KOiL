package com.llpop.koil.ui.screen

import com.llpop.koil.ui.component.rememberPopupBackdrop
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import top.yukonga.miuix.kmp.utils.SinkFeedback
import top.yukonga.miuix.kmp.utils.pressable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.drop
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.glass.GlassTextFieldDefaults
import com.llpop.koil.ui.component.KOiLDecimalInput
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.boundsInWindow
import top.yukonga.miuix.kmp.glass.glassPopupAnchorValue
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.data.oil.ForecastDirection
import com.llpop.koil.data.oil.forecastDirection
import com.llpop.koil.domain.logic.NumberFormat
import java.time.LocalDate
import com.llpop.koil.ui.component.gradeValueLabel
import com.llpop.koil.ui.component.fieldSurfaceColor
import com.llpop.koil.ui.component.groupedCardItems
import com.llpop.koil.ui.component.rememberImeFieldScrollRequester
import com.llpop.koil.ui.component.CardItem
import com.llpop.koil.ui.component.LocalOnGlassSurface
import com.llpop.koil.ui.component.CardSegment
import com.llpop.koil.ui.component.KOiLGlassCapsule
import com.llpop.koil.ui.component.KOiLVerticalDivider
import com.llpop.koil.ui.component.rememberCapsuleBackdrop
import com.llpop.koil.ui.component.KOiLPillChevron
import com.llpop.koil.ui.component.KOiLGlassDialog
import com.llpop.koil.ui.component.KOiLScreenScaffold
import com.llpop.koil.ui.component.pageContentPadding
import com.llpop.koil.ui.component.ImeGap
import com.llpop.koil.ui.component.sanitizeDecimalInput
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.llpop.koil.ui.screen.add.AddUiState
import com.llpop.koil.ui.screen.add.AddViewModel
import com.llpop.koil.ui.theme.KOiLColors
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme
import com.llpop.koil.ui.component.provinceLabel
import kotlinx.coroutines.flow.first
import org.koin.androidx.compose.koinViewModel
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TextFieldDefaults
import top.yukonga.miuix.kmp.basic.DropdownArrowEndAction
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.component.blur.rememberBlurBackdrop
import com.llpop.koil.ui.component.blur.overScrollVertical
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import com.llpop.koil.ui.component.GlassPopupOverlay
import com.llpop.koil.ui.component.pageScrollModifiers
import com.llpop.koil.ui.component.LocalPageBackdrop
import com.llpop.koil.ui.component.rememberSnackbar
import com.llpop.koil.ui.component.FullTankSwitchRow
import com.llpop.koil.ui.component.KOiLDateField
import com.llpop.koil.data.location.LocationHelper
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.ui.component.KOiLSpace
import com.llpop.koil.ui.component.icons.KOiLIcons

/**
 * 录入页（M2 完整实现）
 * - 上次加油条（一键沿用）
 * - 加油表单：日期 / 油号（联动价格）/ 里程 / 油量 / 应付（自动计算）/ 实付
 * - 实时预检：重复 / 里程递减 / 行驶里程 / 价格偏差
 * - 添加记录入库
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    modifier: Modifier = Modifier,
    bottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
    /** 点首页「本月/上月油费」栏：进入该月明细（入参 yyyy-MM） */
    onOpenMonth: (String) -> Unit = {},
    /** 「记一笔」快捷方式每次点都 +1：把首页滚回表单顶部（用户可能正停在下面是上次加油卡） */
    scrollToTopSignal: Int = 0,
    viewModel: AddViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // 一次性反馈统一走全局 Snackbar（挂在根宿主，切页不丢）
    val snackbar = rememberSnackbar()

    // 录入成功的一次性反馈（清除状态，避免下次进入页面重复提示）
    // 文案在组合期解析：不能等副作用里再读 context.getString（Configuration 变化后可能拿到旧语种）
    val precheckAddedText = stringResource(R.string.koil_precheck_added)
    LaunchedEffect(uiState.addSuccess) {
        if (uiState.addSuccess) {
            snackbar(precheckAddedText)
            viewModel.consumeAddSuccess()
        }
    }

    // 顶栏模糊判据用列表状态（见 KOiLScreenScaffold 的 listState 参数）
    val listState = rememberLazyListState()
    LaunchedEffect(scrollToTopSignal) {
        if (scrollToTopSignal > 0 && (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)) {
            listState.animateScrollToItem(0)
        }
    }
    // 页面自己的 backdrop，录制挂在下方的滚动容器上（顶栏渐变带与卡片玻璃都采样它）
    val pageBackdrop = rememberBlurBackdrop()
    KOiLScreenScaffold(
        title = stringResource(R.string.koil_nav_input),
        modifier = modifier,
        backdrop = pageBackdrop,
        listState = listState,
    ) { innerPadding, topPadding, scrollBehavior, pageBackdrop ->
        val imeVisible = WindowInsets.isImeVisible
        // 键盘弹出后的滚动定位统一由 FormField 自己承担（rememberImeFieldScrollRequester）：
        // 只把当前聚焦字段滚进可视区，不再做整卡请求——矮视口下整卡比可视区高，
        // 整卡请求只能贴顶，点第一个字段也会跟着跳。

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .pageScrollModifiers(
                    enableScrollEndHaptic = true,
                    showTopAppBar = true,
                    topAppBarScrollBehavior = scrollBehavior,
                )
                // edge-to-edge 下键盘不 resize 窗口，补 imePadding 让表单底部（实付/提交按钮）不被键盘遮挡
                .imePadding(),
            // 底部留白统一走 contentPadding（与总览页、设置页同一种写法）。
            // 键盘弹起时只留 12dp：此时底部悬浮条已被键盘盖住，再留一整段导航栏高度会像"内容没渲染出来"；
            // 键盘收起才让出 bottomPadding（底栏自身占的高度）。
            // 横向边距不在骨架里给：由 CardSegment / groupedCardItems 的 outerHorizontalPadding(12dp) 承担
            overscrollEffect = null,
            contentPadding = pageContentPadding(
                innerPadding,
                extraBottom = if (imeVisible) ImeGap else bottomPadding,
            ),
        ) {

            // 本月 / 上月油费：独立一卡（与油价四宫格信息主题不同，不并卡）。
            // 设置页「消息推送」组里的开关控制显隐，默认开；关掉时整个 item 不产出，不留空档。
            if (uiState.showMonthSpend) {
                groupedCardItems(
                    keyPrefix = "add_monthSpend",
                    outerBottomPadding = 12.dp,
                    items = listOf(
                        CardItem("monthSpend") {
                            MonthSpendBar(
                                monthSpend = uiState.monthSpend,
                                prevMonthSpend = uiState.prevMonthSpend,
                                spendDate = uiState.spendDate,
                                onOpenMonth = onOpenMonth,
                            )
                        },
                    ),
                )
            }

            // 上次加油条：一组一卡，没有上一条记录时不出现
            if (uiState.lastRecord != null) {
                groupedCardItems(
                    keyPrefix = "add_lastRecord",
                    outerBottomPadding = 12.dp,
                        items = listOf(
                        CardItem("lastRecord") {
                            LastRecordBar(uiState = uiState, onApply = viewModel::applyLastRecord)
                        },
                    ),
                )
            }
            // 加油表单 / 预检提示 / 提交按钮：三个 CardItem 走同一个入口，
            // 组底距统一由 groupedCardItems 的 outerBottomPadding 承担
            groupedCardItems(
                keyPrefix = "add_form",
                outerBottomPadding = 12.dp,
                items = listOf(
                    CardItem("form") {
                    Column {
                        // 表单三行：底部 12dp = 块模型 ①「上方内容 → 块上缘」，留在高亮之外——
                        // 上距若塞进行内 insideMargin，高亮会一路铺到上一字段下方、看起来「贴住」上一行。
                        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp)) {
                            // 第一行：日期（默认今天，只读展示；组件结构与补录/编辑统一，后续开启可编辑直接传回调）+ 油号（联动价格）
                            FormRow {
                                KOiLDateField(
                                    modifier = Modifier.weight(1f),
                                    date = uiState.date,
                                )
                                Spacer(Modifier.width(12.dp))
                                GradeField(
                                    modifier = Modifier.weight(1f),
                                    grade = uiState.oilGrade,
                                    price = uiState.currentPrice,
                                    onGradeSelected = viewModel::setOilGrade,
                                    backdrop = pageBackdrop,
                                )
                            }
                            Spacer(Modifier.height(14.dp))

                            // 第二行：里程 + 油量
                            FormRow {
                                FormField(
                                    modifier = Modifier.weight(1f),
                                    icon = KOiLIcons.Speed,
                                    label = stringResource(R.string.koil_add_field_mileage),
                                    value = uiState.mileage,
                                    onValueChange = viewModel::setMileage,
                                    keyboardType = KeyboardType.Number,
                                    error = uiState.precheck.mileageDecreased || uiState.precheck.isDuplicate,
                                )
                                Spacer(Modifier.width(12.dp))
                                FormField(
                                    modifier = Modifier.weight(1f),
                                    icon = KOiLIcons.WaterDrop,
                                    label = stringResource(R.string.koil_add_field_oil_amount),
                                    value = uiState.oilAmount,
                                    onValueChange = viewModel::setOilAmount,
                                    keyboardType = KeyboardType.Decimal,
                                    error = uiState.precheck.oilOverTank,
                                )
                            }
                            Spacer(Modifier.height(14.dp))

                            // 第三行：应付 + 实付
                            FormRow {
                                FormField(
                                    modifier = Modifier.weight(1f),
                                    icon = KOiLIcons.Payable,
                                    label = stringResource(R.string.koil_add_field_payable),
                                    value = uiState.payableAmount,
                                    onValueChange = {},
                                    keyboardType = KeyboardType.Decimal,
                                    readOnly = true,
                                    placeholder = stringResource(R.string.koil_ov_payable_pending),
                                )
                                Spacer(Modifier.width(12.dp))
                                FormField(
                                    modifier = Modifier.weight(1f),
                                    icon = KOiLIcons.IncomeReceipt,
                                    label = stringResource(R.string.koil_add_field_actual),
                                    value = uiState.actualAmount,
                                    isLastField = true,
                                    onValueChange = viewModel::setActualAmount,
                                    keyboardType = KeyboardType.Decimal,
                                    error = uiState.precheck.priceDeviationExceeded || uiState.precheck.amountOverPayable,
                                )
                            }
                        }
                        // 满箱标记（跳枪）：油耗按满箱区间结算的关键输入，默认勾选；整行铺满卡片宽。
                        // 与补录弹窗同一个参数（bottomInset 走默认 8dp）：跳枪行已不在卡片底部，
                        // 高亮停在块下缘即可，块下缘 → 下一段的间距由下面段的容器自己承担。
                        FullTankSwitchRow(
                            checked = uiState.isFullTank,
                            onCheckedChange = viewModel::setFullTank,
                        )
                    }
                    },
                    CardItem("precheck") {
                        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            PrecheckBanner(uiState = uiState)
                        }
                    },
                    CardItem("submit") {
                        // 底部 16dp = miuix 行内基准（BasicComponentDefaults.InsideMargin），与
                        // 设置页等卡片末行到卡底的距离一致；原先四边统一 8dp，玻璃整卡化后
                        // 按钮离卡片下缘明显比别的卡窄
                        val focusManager = LocalFocusManager.current
                        val keyboard = LocalSoftwareKeyboardController.current
                        Box(modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 16.dp)) {
                            // 添加记录按钮（全部校验通过 → 蓝色可提交，否则一律提交不了）
                            Button(
                    // 提交即收焦点：不清的话光标停在被填过的那个框里继续闪、键盘还挂着。
                    // 先 clearFocus(force) 让不可聚焦的父节点也让位，再显式 hide 一次兜住
                    // 「clearFocus 只移焦、不落键盘」的机型
                    onClick = {
                        focusManager.clearFocus(force = true)
                        keyboard?.hide()
                        viewModel.addRecord()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
                    enabled = uiState.precheck.isReady && !uiState.isAdding,
                    // 主按钮预设自带禁用态配色（深色下是深蓝，而不是纯黑）
                    colors = ButtonDefaults.buttonColorsPrimary(color = KOiLColors.Primary),
                ) {
                    Text(
                        text = if (uiState.isAdding) stringResource(R.string.koil_add_adding) else stringResource(R.string.koil_add_add_record),
                        fontSize = KOiLType.Title,
                        fontWeight = FontWeight.Medium,
                            )
                        }
                        }
                    },
                ),
            )
        }
    }

}

@Composable
private fun MonthSpendBar(
    monthSpend: Double,
    prevMonthSpend: Double,
    spendDate: String,
    onOpenMonth: (String) -> Unit,
) {
    // spendDate 为空 = ViewModel 首帧还没算出参照日，先不画，避免先闪一版 ¥0.00 再跳成真实金额
    val today = remember(spendDate) {
        if (spendDate.isBlank()) null else runCatching { LocalDate.parse(spendDate) }.getOrNull()
    } ?: return

    val prev = remember(today) { today.minusMonths(1) }
    val monthTitle = stringResource(
        R.string.koil_home_month_spend_title,
        today.monthValue,
        today.dayOfMonth,
    )
    val prevTitle = if (prev.year == today.year) {
        stringResource(R.string.koil_home_prev_spend_title, prev.monthValue)
    } else {
        stringResource(R.string.koil_home_prev_spend_title_year, prev.year, prev.monthValue)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = KOiLSpace.CardInset, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpendColumn(
            modifier = Modifier.weight(1f),
            title = monthTitle,
            amount = monthSpend,
            isCurrent = true,
            // 两栏各自可点：左进本月、右进上月，避免整条只能去一个月的歧义
            onClick = { onOpenMonth(monthKeyOf(today.year, today.monthValue)) },
        )
        KOiLVerticalDivider(Modifier.height(32.dp))
        SpendColumn(
            modifier = Modifier
                .weight(1f)
                .padding(start = 16.dp),
            title = prevTitle,
            amount = prevMonthSpend,
            isCurrent = false,
            onClick = { onOpenMonth(monthKeyOf(prev.year, prev.monthValue)) },
        )
    }
}

/** 与记录日期前 7 位同口径：yyyy-MM，零填充 */
private fun monthKeyOf(year: Int, month: Int): String = "%04d-%02d".format(year, month)

/** 油费条单栏：标题（含区间口径）+ 金额。金额两位小数带千分位，四位数以上不用数位。 */
@Composable
private fun SpendColumn(
    modifier: Modifier,
    title: String,
    amount: Double,
    isCurrent: Boolean,
    onClick: () -> Unit,
) {
    // 与全站卡片同一套按压反馈（整栏轻微下沉），不用系统 ripple：
    // ripple 在玻璃卡上是一整块矩形白闪，边界还会压在中间分隔线上
    val interaction = remember { MutableInteractionSource() }
    val pressFeedback = remember { SinkFeedback() }
    Column(
        modifier = modifier
            .pressable(interactionSource = interaction, indication = pressFeedback, delay = null)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(vertical = 2.dp),
    ) {
        Text(
            text = title,
            fontSize = KOiLType.CaptionLarge,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "¥${NumberFormat.moneyGrouped(amount)}",
            fontSize = KOiLType.Display,
            fontWeight = FontWeight.Bold,
            // 本月是"当前值"，与油价卡金额同为 primary；上月是历史值，退回正文色，两栏有主次但不抢
            color = if (isCurrent) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onBackground,
            maxLines = 1,
        )
    }
}

// ===== 上次加油条 =====
@Composable
private fun LastRecordBar(
    uiState: AddUiState,
    onApply: () -> Unit,
) {
    val last = uiState.lastRecord
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = KOiLSpace.CardInset, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = KOiLIcons.Timer,
            contentDescription = null,
            tint = MiuixTheme.colorScheme.onBackgroundVariant,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.koil_add_last_refuel),
                fontSize = KOiLType.BodySmall,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            if (last != null) {
                Text(
                    // 统一走 NumberFormat：直接拼 Double（"45.0 L"/"油量 38.0"）会带多余小数点，金额 toInt() 截断分位，
                    // 与全站金额口径（两位小数）不一致。
                    text = "${last.reoilDate.takeLast(5)} · ${NumberFormat.measure(last.mileage)} km · " +
                        "${NumberFormat.measure(last.oilAmount)} L · ¥${NumberFormat.money(last.actualAmount)}",
                    fontSize = KOiLType.Body,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onBackground,
                    maxLines = 1,
                )
            } else {
                Text(
                    text = stringResource(R.string.koil_add_no_record),
                    fontSize = KOiLType.Body,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            }
        }
        if (last != null) {
            // 与数据页「補錄」同一枚玻璃胶囊：底由组件统一给，语义只落在文字色上。
            // 这一枚是可点的：onClick 进组件那条 pressable，按下有 Sink 回弹。
            KOiLGlassCapsule(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                onClick = onApply,
            ) {
                Text(
                    text = stringResource(R.string.koil_add_apply_last),
                    fontSize = KOiLType.BodySmall,
                    fontWeight = FontWeight.Medium,
                    color = KOiLColors.Primary,
                )
            }
        }
    }
}

// ===== 表单行 / 字段 =====
@Composable
private fun FormRow(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        content = content,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormField(
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    keyboardType: KeyboardType = KeyboardType.Text,
    readOnly: Boolean = false,
    error: Boolean = false,
    placeholder: String? = null,
    /** 本窗口最后一个可编辑字段：回车=收键盘，而不是跳下一项 */
    isLastField: Boolean = false,
) {
    val errorColor = KOiLColors.Error
    val focusManager = LocalFocusManager.current
    val submitTick = remember { mutableIntStateOf(0) }
    // 同一次回车可能同时被 ImeAction 与字符提交两条信号捕获：350ms 内只跳一次，
    // 否则会连跳两个字段（设置页同款门闩）
    var navGateAt by remember { mutableLongStateOf(0L) }
    val advanceFromField: () -> Unit = {
        val now = System.currentTimeMillis()
        if (now - navGateAt >= 350L) {
            navGateAt = now
            if (isLastField) focusManager.clearFocus() else focusManager.moveFocus(FocusDirection.Next)
        }
    }
    LaunchedEffect(Unit) {
        snapshotFlow { submitTick.intValue }.drop(1).collect { advanceFromField() }
    }
    val state = rememberTextFieldState(value)
    var fieldFocused by remember { mutableStateOf(false) }
    // 键盘弹出后只把本字段滚进可视区（全站同一口径）。首页此前是整卡请求：
    // 矮视口下整卡比可视区高、只能贴顶，点第一个字段也跟着跳，已改字段级。
    val fieldBringIntoView = rememberImeFieldScrollRequester(fieldFocused)
    // 外部值变更时回填；只在未聚焦时覆盖，避免打断正在输入的光标
    LaunchedEffect(value, fieldFocused) {
        if (!fieldFocused && state.text.toString() != value) {
            state.setTextAndPlaceCursorAtEnd(value)
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.drop(1).collect { onValueChange(it) }
    }
    // 与设置页（EIA / WebDAV 三框）同一套配色：默认玻璃表面底色 + 聚焦时主色边框。
    // 错误态只把边框/标签换成红色，其余不覆盖——否则又回到「一个组件的两种观感」。
    val tfColors = if (error) {
        GlassTextFieldDefaults.textFieldColors(labelColor = errorColor, borderColor = errorColor)
    } else {
        GlassTextFieldDefaults.textFieldColors()
    }
    Column(modifier = modifier.bringIntoViewRequester(fieldBringIntoView)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (error) errorColor else MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = label,
                fontSize = KOiLType.BodySmall,
                color = if (error) errorColor else MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
        Spacer(Modifier.height(6.dp))
        // miuix TextField 无 placeholder 参数，用 Box 叠加层实现"待计算"占位（与补录卡同款做法）
        Box(modifier = Modifier.fillMaxWidth()) {
            GlassTextField(
                state = state,
                modifier = Modifier
                    .fillMaxWidth()
                    // 只读字段（如自动计算出的应付）不参与焦点序列，回车能直接跳过它
                    .focusProperties { canFocus = !readOnly }
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown &&
                            (event.key == Key.Enter || event.key == Key.NumPadEnter)
                        ) {
                            advanceFromField()
                            true
                        } else {
                            false
                        }
                    }
                    .onFocusChanged {
                        fieldFocused = it.isFocused
                    },
                readOnly = readOnly,
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(
                    keyboardType = keyboardType,
                    imeAction = if (isLastField) ImeAction.Done else ImeAction.Next,
                ),
                onKeyboardAction = { advanceFromField() },
                colors = tfColors,
                inputTransformation = KOiLDecimalInput { submitTick.intValue++ },
            )
            if (placeholder != null && state.text.isEmpty()) {
                Text(
                    text = placeholder,
                    // 与框内输入文字同字号，避免「提示小一号、输入大一号」
                    style = MiuixTheme.textStyles.main,
                    color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.5f),
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = GlassTextFieldDefaults.InsideMargin.width),
                )
            }
        }
    }
}

/** 玻璃面板内的一行：选中态加粗 + 主色 + 勾，与官方弹出菜单观感一致 */

// ===== 油号选择字段（行样式与 DateField 一致：标签行 + 52dp 输入框；弹窗用官方玻璃下拉菜单：锚定输入框、面板跳卡片裁剪、采样页面 backdrop） =====
@Composable
private fun GradeField(
    modifier: Modifier = Modifier,
    grade: String,
    price: Double?,
    onGradeSelected: (String) -> Unit,
    backdrop: LayerBackdrop?,
) {
    val gradeLabels = listOf("92", "95", "98", "0")
    val showMenu = remember { mutableStateOf(false) }
    var gradeBounds by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    val gradeAnchor = rememberGlassPopupAnchor()
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = KOiLIcons.OilBarrel,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = stringResource(R.string.koil_add_grade_title),
                fontSize = KOiLType.BodySmall,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
        Spacer(Modifier.height(6.dp))
        // 与 DateField、FormField(GlassTextField) 同构：同一圆角 / 同一内边距 / 同一行文字，高度自然相等
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // 记录整个输入框的窗口矩形，玻璃面板据此对齐到正下方
                .onGloballyPositioned { gradeBounds = it.boundsInWindow() }
                // 与 GlassTextField 同构：同一圆角、同一内边距、同一行文字，高度自然相等
                .clip(RoundedCornerShape(GlassTextFieldDefaults.CornerRadius))
                .background(fieldSurfaceColor())
                .clickable { showMenu.value = true }
                .padding(
                    horizontal = GlassTextFieldDefaults.InsideMargin.width,
                    vertical = GlassTextFieldDefaults.InsideMargin.height,
                ),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 值在左、箭头在右（锚点只挂右侧箭头）；文案与补录窗共用 gradeValueLabel，两处同源
                Text(
                    text = gradeValueLabel(grade, price),
                    style = MiuixTheme.textStyles.main,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    modifier = Modifier.glassPopupAnchorValue(gradeAnchor),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 与设置页语言选择同款下拉箭头（miuix DropdownArrowEndAction）
                    DropdownArrowEndAction(
                        actionColor = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
            }
        }
    }

    // 统一走根宿主的玻璃面板
    GlassPopupOverlay(
        show = showMenu.value,
        anchorBounds = gradeBounds,
        anchor = gradeAnchor,
        backdrop = rememberPopupBackdrop(),
        onDismissRequest = { showMenu.value = false },
        maxHeight = 360.dp,
    ) {
        gradeLabels.forEach { g ->
            val label = if (g == "0") stringResource(R.string.koil_add_grade_diesel)
                else stringResource(R.string.koil_add_grade_gasoline, g)
            GlassPopupItem(
                text = label,
                selected = g == grade,
                onClick = {
                    onGradeSelected(g)
                    showMenu.value = false
                },
            )
        }
    }
}

// ===== 实时预检横幅 =====
@Composable
private fun PrecheckBanner(uiState: AddUiState) {
    val precheck = uiState.precheck
    val precheckText = when (precheck.messageKey) {
        "duplicate" -> stringResource(R.string.koil_precheck_duplicate)
        "mileage_decreased" -> stringResource(
            R.string.koil_precheck_mileage_decreased,
            precheck.messageArgs.firstOrNull() ?: 0,
        )
        "over_payable" -> stringResource(R.string.koil_precheck_over_payable)
        "over_tank" -> stringResource(R.string.koil_precheck_over_tank, precheck.messageArgs.firstOrNull() ?: 0)
        "deviation" -> stringResource(R.string.koil_precheck_deviation, precheck.messageArgs.firstOrNull() ?: 0.0)
        "ready" -> stringResource(
            R.string.koil_precheck_ready,
            precheck.messageArgs.getOrNull(0) ?: 0.0,
            precheck.messageArgs.getOrNull(1) ?: 0.0,
        )
        "added" -> stringResource(R.string.koil_precheck_added)
        "add_failed" -> stringResource(R.string.koil_precheck_add_failed_generic)  // 固定文案，不透出内部异常
        else -> stringResource(R.string.koil_precheck_default)
    }
    // 语义容器色是 10% alpha 的 tint，按实色卡调的；铺到采样玻璃上仍会显成一块色片。
    // 玻璃面上把 tint 再压一半、默认态的实心灰换成 onSurface 薄涂，语义交给文字色本身。
    val onGlass = LocalOnGlassSurface.current
    val (bgColor, textColor) = when {
        precheck.isDuplicate || precheck.mileageDecreased ->
            (if (onGlass) KOiLColors.ErrorContainer.copy(alpha = 0.055f) else KOiLColors.ErrorContainer) to
                KOiLColors.Error
        precheck.priceDeviationExceeded ->
            (if (onGlass) KOiLColors.CautionContainer.copy(alpha = 0.055f) else KOiLColors.CautionContainer) to
                KOiLColors.Caution
        // "已添加"与"可提交"同用绿色成功态（灰色默认态会像提示又像报错）
        precheck.isReady || precheck.messageKey == "added" ->
            (if (onGlass) KOiLColors.SuccessContainer.copy(alpha = 0.055f) else KOiLColors.SuccessContainer) to
                KOiLColors.Success
        else ->
            // 在卡组内做凹槽底：用主题的次要禁用色，深色下比卡片亮一档、浅色下是浅灰
            (if (onGlass) MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f)
            else MiuixTheme.colorScheme.disabledSecondaryVariant) to
                MiuixTheme.colorScheme.onBackgroundVariant
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bgColor)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (precheck.isReady) {
                Text(
                    text = "✓",
                    fontSize = KOiLType.BodyLarge,
                    fontWeight = FontWeight.Bold,
                    color = textColor,
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = precheckText,
                fontSize = KOiLType.Body,
                color = textColor,
            )
        }
    }
}

