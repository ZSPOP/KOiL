package com.llpop.koil.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.llpop.koil.R
import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.ui.component.fontScaled
import com.llpop.koil.ui.component.KOiLGlassDialog
import com.llpop.koil.ui.component.KOiLHorizontalDivider
import com.llpop.koil.ui.screen.settings.SettingsUiState
import com.llpop.koil.ui.screen.settings.DiagnosticsChannels
import com.llpop.koil.ui.screen.settings.DiagnosticsHistory
import com.llpop.koil.ui.screen.settings.DiagnosticsStatusHeader
import com.llpop.koil.ui.screen.settings.HISTORY_VISIBLE_COMPACT
import com.llpop.koil.ui.screen.settings.SettingsViewModel
import com.llpop.koil.ui.theme.KOiLColors
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.SinkFeedback
import top.yukonga.miuix.kmp.utils.pressable
import com.llpop.koil.util.AppClock
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.ui.component.icons.KOiLIcons

/**
 * 期数右肩角标的方向：纯视觉提示，不参与任何统计口径。
 * 取值只来自当前窗口（[SettingsViewModel.PriceDbStatus.windowStranded] / adjustWindowDelta）。
 */
private enum class PdbTrend { UP, DOWN, FLAT }

/**
 * 「历史油价数据库」卡片（M-07 拆分）：库状态、灌库/补灌进度、手动更新、自动更新开关。
 * 从 SettingsScreen 主函数整体移出，行为不变。
 */
@Composable
internal fun PriceDbSection(
    viewModel: SettingsViewModel,
    uiState: SettingsUiState,
    /** 非空时右列「記錄」胶囊可点：打开调价记录（明细）页。设置页不传，保持只读。 */
    onOpenRecords: (() -> Unit)? = null,
    /**
     * 首页把「最近同步」整卡并进这张卡时传的三件套：卡头（图标 + 标题 + 重新校驗）
     * 挂在卡顶，最近两条流水与两个源接在状态行下面。
     * 三项都保持默认（设置页不传）时，这张卡与合并前逐像素一致。
     */
    syncHistory: List<SettingsViewModel.SyncLogEntry> = emptyList(),
    syncUpdating: Boolean = false,
    onRecheckSync: (() -> Unit)? = null,
) {
        // 合并模式：只要给了「重新校驗」入口就按合并版画（此时卡头必有）。
        // 流水为空也要留卡头与两条分割线，否则整段会突然缺一截。
        val mergedSync = onRecheckSync != null
        // ===== 历史油价数据库（Web 版大卡片排版） =====
            val priceDbStatus by viewModel.priceDbStatus.collectAsStateWithLifecycle()
            // 点宫格主块弹出的「今年淨漲跌」居中弹窗
            var showYearAdjustDialog by remember { mutableStateOf(false) }
            // 补灌进行中每 3 秒刷一次进度（原为 1 秒）。ViewModel 只在库行数变化时重算，
            // 而"已覆盖直接跳过"的省份不写库 → 进度会停在某个数字不动，看起来像卡死。
            // 3 秒足够看出推进；ViewModel 侧另有防重入，单次查询超时也不会堆叠并发。
            LaunchedEffect(priceDbStatus.seedState) {
                if (priceDbStatus.seedState == OilPriceDbSyncer.SeedState.RUNNING) {
                    while (true) {
                        delay(3000)
                        viewModel.loadPriceDbStatus()
                    }
                }
            }
            // —— 这一行（倒计时 + 上次检查）共用一个时钟 ——
            // 自走：原来只在重组时算一次，停在设置页跨过零点不会翻成「已开」。
            // 只在该行有下一个窗口日时启动，睡到下一整分钟再更新（这条是 12sp 副标题，
            // 最短一档是「Y 分」，秒级 tick 只会每分钟重组 60 次而不改一个像素）。
            // 截到整分钟再赋值：否则 value 每次都是全精度新对象，相邻分钟文本一样的也照重组一次。
            // 页面不可见时（按 Home / 切后台）挂起，不在后台空转——绑 STARTED，不绑组合本身。
            val lifecycleOwner = LocalLifecycleOwner.current
            val tickNow: java.time.LocalDateTime? =
                if (priceDbStatus.nextAdjustWindowDate != null) {
                    produceState(
                        initialValue = AppClock.nowLocal().withSecond(0).withNano(0),
                        key1 = priceDbStatus.nextAdjustWindowDate,
                    ) {
                        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                            // 回到前台先对齐一次：STOPPED 期间 block 被取消，value 冻在离开前的时刻，
                            // 不先赋一次就得等下一整分钟，「已开」态会晚 0~60 秒才翻
                            value = AppClock.nowLocal().withSecond(0).withNano(0)
                            while (true) {
                                delay(60_000L - AppClock.millis() % 60_000L)
                                // 落在整分钟上：跨零点判定等价（deadline 就是 00:00:00）
                                value = AppClock.nowLocal().withSecond(0).withNano(0)
                            }
                        }
                    }.value
                } else null
            val nowLocal = tickNow ?: AppClock.nowLocal()
            // todayLocal 供进度条算「已经走了多少」

            // 距下次窗口：窗口日 24:00 生效 → 目标时刻取「窗口日次日 00:00」
            // 这里直接产出整句（而不是只给时长再套模板）：窗口已经过去时那句话不能带
            // 「距下轮调价日」前缀，否则会念成「距下轮调价日 本期窗口已开」，自相矛盾。
            val countdownText: String? = run {
                val d = priceDbStatus.nextAdjustWindowDate ?: return@run null
                val target = runCatching { java.time.LocalDate.parse(d) }.getOrNull() ?: return@run null
                val deadline = target.plusDays(1).atStartOfDay()
                val now = nowLocal
                when {
                    // 生效时刻已过：数据源还没翻到下一个窗口日，别再挂「今晚 24:00」骗人
                    !now.isBefore(deadline) -> stringResource(R.string.koil_pdb_countdown_passed)
                    // 三语的「今晚 24:00 …」本身都是完整句，直接出；
                    // 套 countdown 模板会念成「Next price change in Price change tonight at 24:00」
                    target == now.toLocalDate() -> stringResource(R.string.koil_pdb_countdown_today)
                    else -> {
                        val totalMin = java.time.Duration.between(now, deadline)
                            .toMinutes().coerceAtLeast(0)
                        val days = totalMin / (24 * 60)
                        val hours = (totalMin % (24 * 60)) / 60
                        val mins = totalMin % 60
                        val dur = when {
                            days > 0 -> stringResource(R.string.koil_pdb_dur_dh, days.toInt(), hours.toInt())
                            hours > 0 -> stringResource(R.string.koil_pdb_dur_hm, hours.toInt(), mins.toInt())
                            else -> stringResource(R.string.koil_pdb_dur_m, mins.toInt())
                        }
                        // 只留时长：绝对日期在首页调价预测卡的卡头已经写全，这里再念一遍
                        // 会把状态行右段顶到卡缘。
                        stringResource(R.string.koil_pdb_countdown, dur)
                    }
                }
            }

            // —— 状态线（三态）+ 进度 ——
            // 绿 = 数据已是最新；黄 = 本窗口有新调价但库里还没有（待同步/待补灌）；红 = 库未初始化。
            // 搁浅单独走绿色文案：搁浅不是"新调价"，也不能被"已是最新"吃掉结论。
            val w1EffectiveShort: String = priceDbStatus.adjustWindowEffectiveDate?.takeLast(5)
                ?: priceDbStatus.adjustWindowDate?.takeLast(5) ?: ""
            val strandedKeptDate = priceDbStatus.strandedKeptDate
            val stateRed = priceDbStatus.total == 0
            val stateAmber = !stateRed && priceDbStatus.windowRecordMissing
            val stateColor = when {
                stateRed -> KOiLColors.Alert
                stateAmber -> KOiLColors.OutcomeWarning
                else -> PriceDownColor
            }
            val stateText: String = when {
                stateRed -> stringResource(R.string.koil_pdb_state_empty)
                stateAmber -> stringResource(R.string.koil_pdb_state_pending, w1EffectiveShort.ifBlank { "—" })
                priceDbStatus.windowStranded ->
                    stringResource(R.string.koil_pdb_state_stranded, strandedKeptDate ?: w1EffectiveShort)
                w1EffectiveShort.isNotBlank() ->
                    stringResource(R.string.koil_pdb_state_fresh, w1EffectiveShort)
                else -> stringResource(R.string.koil_pdb_not_checked)
            }
            // 进度 = 上一窗口生效 → 下一窗口生效。任一端缺日期就不画条（只留文字），
            // 拿猜的日期画一根满条比不画更像在骗人。
            val progressFraction: Float? = run {
                val start = priceDbStatus.adjustWindowEffectiveDate
                    ?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
                    ?: return@run null
                val next = priceDbStatus.nextAdjustWindowDate
                    ?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
                    ?: return@run null
                val end = next.plusDays(1)
                val totalMs = java.time.temporal.ChronoUnit.MILLIS
                    .between(start.atStartOfDay(), end.atStartOfDay())
                if (totalMs <= 0) return@run null
                val doneMs = java.time.temporal.ChronoUnit.MILLIS
                    .between(start.atStartOfDay(), nowLocal)
                (doneMs.toDouble() / totalMs).coerceIn(0.0, 1.0).toFloat()
            }

            // 卡内各块之间的纵向间距：直接取官方行体 insideMargin 的纵向值（12dp），
            // 不另写一个数字。这样分块间距与「自動更新」「API」这些官方行之间的间距同源，
            // 整卡只有一种行距，不会出现某一段松、某一段紧。
            val rowGap = with(androidx.compose.ui.platform.LocalDensity.current) {
                BasicComponentDefaults.InsideMargin.calculateTopPadding()
            }
            // 三条 pill 的条高由这个旧定值推出：(150 − 2×8)/3 ≈ 44.67dp，
            // 与「最新油價」卡右列单条逐像素同值。上块已经不再吃它（改由 cardMainHeight 定），
            // 所以这里只当"当初那套几何的基数"保留，别拿它去算整卡高度。
            val CardGridHeight = 150.dp
            // 宫格内部行距：定稿 mock 就是 7dp。它比卡内块间距（12dp）紧一档，
            // 三枚胶囊之间的缝才不会被拉开 —— 收缝后胶囊自身变高，是"缝窄了"不是"块高了"。
            // 左主块三行用同一个值，两侧槽高仍然相等，行不会错位。
            val gridGap = 7.dp
            // 上块（「2026 調價 + 23」）的高度按内容定，不再撑到 150dp：
            // 左列两行占 41dp（数字 46sp 的字形高），上下各 18dp 内边 → 77dp。
            // 65dp（上下各 12dp）真机上看字形几乎贴边，偏紧；原 97.3dp 又两边各空 28dp。
            // 77 是两者之间的一档，仍不与「最新油價」卡右列同高 ——
            // 两卡的宫格本来就不是同一件事（一张 1+3 竖排、一张 1+3 横排），不必凑满 150。
            val cardMainHeight = fontScaled(77.dp)
            Column {
                // 合并「最近同步」后的卡头：原独立卡的卡头行 + 它下面那条线整体搬到卡顶，
                // 于是这张卡的每一段都用同一种分隔语法（卡头一条线、状态行→流水一条线、流水→源一条线）。
                if (mergedSync) {
                    DiagnosticsStatusHeader(
                        status = priceDbStatus,
                        updating = syncUpdating,
                        onRecheck = onRecheckSync,
                    )
                    KOiLHorizontalDivider(Modifier.padding(horizontal = 16.dp))
                }
                // 底部内距与卡内块间距同值：按钮到最后一行之间的距离 = 按钮到上一块的距离，
                // 卡底不会出现"按钮贴在圆角上"的那种贴边感。
                // 合并版底部接的是两个源（自带 13dp 底内距），这里不再补 12dp，否则源行离卡底偏松。
                Column(
                    modifier = Modifier.padding(
                        start = 16.dp,
                        end = 16.dp,
                        bottom = if (mergedSync) 0.dp else rowGap,
                    ),
                ) {
                    // —— 完整性缺口提示（补灌未覆盖完的省，红色警示）——
                    // 需要 total > 0 —— 库完全为空时四宫格已是 0、"数据库(待检测)"，
                    // 再叠一句"31 省未拉取完整"会在首装头几秒闪屏，且此时信息量重复。
                    if (priceDbStatus.incompleteProvinceCount > 0 && priceDbStatus.total > 0) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = pluralStringResource(R.plurals.koil_pdb_incomplete, priceDbStatus.incompleteProvinceCount, priceDbStatus.incompleteProvinceCount),
                            fontSize = KOiLType.BodySmall,
                            color = KOiLColors.Alert,
                        )
                        // 按真实补灌状态分文案——不用恒定一句"后台补灌中，完成后自动刷新"，
                        // 重试预算用尽后没任何东西在跑，恒定文案会让用户对着假进度干等。
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = when (priceDbStatus.seedState) {
                                OilPriceDbSyncer.SeedState.RUNNING -> stringResource(
                                    R.string.koil_pdb_seeding_progress,
                                    priceDbStatus.seedDone,
                                    priceDbStatus.seedTotal,
                                )
                                OilPriceDbSyncer.SeedState.WAITING -> stringResource(R.string.koil_pdb_seeding_waiting)
                                OilPriceDbSyncer.SeedState.GAVE_UP ->
                                    if (priceDbStatus.seedFailedCount > 0) {
                                        pluralStringResource(R.plurals.koil_pdb_seeding_failed, priceDbStatus.seedFailedCount, priceDbStatus.seedFailedCount)
                                    } else {
                                        stringResource(R.string.koil_pdb_seeding)
                                    }
                                else -> stringResource(R.string.koil_pdb_seeding)
                            },
                            fontSize = KOiLType.CaptionLarge,
                            color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.8f),
                        )
                    }
                    // 宫格到卡顶的上内距就吃 rowGap（12dp）：真机实测块顶到卡顶 ≈13dp
                    // （卡描边 1dp + 12dp），与卡头容器 top=13dp 同一档，不需要另给一个数字。
                    // 别再往下调 —— 收到 8dp 时块几乎贴在卡顶圆角上，反而比卡头紧。
                    Spacer(Modifier.height(rowGap))

                    // —— 统计：上主下三 ——
                    // 布局：上块通栏讲「这一年的收成」（左说明两行 + 右 46sp 期数），
                    // 下面三枚等宽胶囊横排讲「覆盖面」。首页最新油價卡是「左主右三」，
                    // 这张卡改成「上主下三」，两张卡不再共用同一套骨架；
                    // 胶囊的条高、内边、圆角仍与那张卡的右列完全同源，不引入第二套尺寸。
                    // 总高不再凑 150dp：上块按内容 65dp + 缝 8dp + 三条 44.67dp ≈ 118dp。
                    // 缝用 8dp，与三条横排之间那两条缝同值，整块只有一种缝。
                    val gridInteraction = remember { MutableInteractionSource() }
                    val gridPressFeedback = remember { SinkFeedback() }
                    // 行 2：只讲「覆盖到哪几个月」+「全年共几期」。
                    // 年份由行 1（2026 调价）承担、已收期数由右侧大字承担，
                    // 这两项在这里再写一次会被读成两套数（2026 两次、24 两次）。
                    val monthNum: (String) -> String = { it.takeLast(2).trimStart('0').ifBlank { "0" } }
                    val sameYear = priceDbStatus.mainFirstMonth.take(4) == priceDbStatus.mainLastMonth.take(4)
                    val spanLabel = when {
                        // 同年：两端都只留月份（1 月 → 12 月）
                        priceDbStatus.mainWindowTotal > 0 && sameYear -> stringResource(
                            R.string.koil_pdb_main_span,
                            monthNum(priceDbStatus.mainFirstMonth),
                            monthNum(priceDbStatus.mainLastMonth),
                            priceDbStatus.mainWindowTotal,
                        )
                        // 跨年：两端都写全年份，绝不能裁成「12 月 → 1 月」把顺序反转过来
                        priceDbStatus.mainWindowTotal > 0 -> stringResource(
                            R.string.koil_pdb_main_span_cross,
                            priceDbStatus.mainFirstMonth,
                            priceDbStatus.mainLastMonth,
                            priceDbStatus.mainWindowTotal,
                        )
                        sameYear -> stringResource(
                            R.string.koil_pdb_main_span_short,
                            monthNum(priceDbStatus.mainFirstMonth),
                            monthNum(priceDbStatus.mainLastMonth),
                        )
                        else -> stringResource(
                            R.string.koil_pdb_main_span_cross_short,
                            priceDbStatus.mainFirstMonth,
                            priceDbStatus.mainLastMonth,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(cardMainHeight)
                            // 按压反馈：官方 SinkFeedback（整块轻微下沉），不是自绘缩放。
                            // 与全站 CardSegment / 玻璃胶囊同一套 pressable 原语；
                            // clickable 的 indication 必须给 null，否则会再叠一层系统涟漪。
                            //
                            // 顺序：pressable 必须在 clip 之前。pressable 给整块加一层
                            // graphicsLayer 缩放；clip 在它外层时那一层会按自己的矩形重新裁切，
                            // 按下就变成直角矩形（真机实测）。clip 放在里层，按下始终是圆角。
                            .pressable(
                                interactionSource = gridInteraction,
                                indication = gridPressFeedback,
                                delay = null,
                            )
                            .clip(RoundedCornerShape(14.dp))
                            .background(MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.055f))
                            // 整块都是数据展示，点一下不该弹东西（误触代价太高）：
                            // 改成「长按才出今年淨漲跌」，pressable 的 Sink 反馈仍在。
                            .combinedClickable(
                                interactionSource = gridInteraction,
                                indication = null,
                                onLongClickLabel = stringResource(R.string.koil_pdb_year_dialog_open),
                                onLongClick = { showYearAdjustDialog = true },
                                onClick = {},
                            )
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // 左：两行说明。行 1 是年份口径，行 2 把原来贴在两端的
                        // 「起止月份」和「已收 N/M」合成一句 —— 上下布局里没有第三行槽位，
                        // 这两段必须并到同一行，否则上块要多一行、总高就破了。
                        // 左列两行贴的是「23」的字形，不是它的行盒：数字 46sp、行高 60dp，
                        // 字形在盒内上下各留约 9.5dp 空白。列高若取 60dp，SpaceBetween 只是把
                        // 两行推到那条行盒的上下沿，视觉上两行各往里缩一截，看着像跟 23 的中段
                        // 对齐 —— 这就是之前顶/底都没贴住的原因。
                        // 所以列高取字形高 ≈ 41dp（60 − 2×9.5），并让每行行高等于字号
                        // （行盒不再比字形高出半行）：行 1 的字形顶才真压到 23 的字形顶，
                        // 行 2 的字形底才真压到 23 的字形底。
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .height(fontScaled(41.dp)),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = KOiLIcons.Schedule,
                                    contentDescription = null,
                                    tint = KOiLColors.Primary,
                                    modifier = Modifier.size(14.dp),
                                )
                                // 图标图形本身在 14dp 盒里还有一点留白，按标称 6dp 排出来
                                // 视觉上像隔了 10dp，所以收到 3dp：字形边到文字边约 6dp。
                                Spacer(Modifier.width(3.dp))
                                Text(
                                    text = if (priceDbStatus.mainPeriods > 0) {
                                        stringResource(R.string.koil_pdb_main_label_year, priceDbStatus.mainYear)
                                    } else {
                                        stringResource(R.string.koil_pdb_main_label_plain)
                                    },
                                    fontSize = KOiLType.BodySmall,
                                    // 行高收到字号：行盒不再比字形高半行，行 1 的顶才是文字的顶。
                                    lineHeight = KOiLType.BodySmall,
                                    // 行 1 是「年份口径」的标题位，用主文字色；行 2 是补充说明，
                                    // 留在 onBackgroundVariant。两行同灰时只有字号差，看不出主次。
                                    color = MiuixTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                )
                            }
                            Text(
                                text = if (priceDbStatus.mainPeriods <= 0) {
                                    stringResource(R.string.koil_pdb_main_empty)
                                } else {
                                    spanLabel
                                },
                                fontSize = KOiLType.CaptionLarge,
                                // 同上一行：行高=字号，行 2 的底才是文字的底。
                                lineHeight = KOiLType.CaptionLarge,
                                color = MiuixTheme.colorScheme.onBackgroundVariant,
                                maxLines = 1,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        // 右：期数（数字与「期」共用同一条基线：同一 Text 内两个 SpanStyle，
                        // 两个 Text 各自带字号/行高时字面底会差几 dp，真机上看是「期」往下掉）。
                        val numberColor = MiuixTheme.colorScheme.onBackground
                        val unitColor = MiuixTheme.colorScheme.onBackgroundVariant
                        val unit = stringResource(R.string.koil_pdb_period_unit)
                        // 角标只反映「这一轮窗口的实际方向」，口径与下方状态行同源：
                        // stranded = 真搁浅（库里该窗口记录标了 isStranded）；
                        // delta = 该窗口 92# 与上一期非搁浅记录的差。缺上期记录时宁可不画，也不显示成持平。
                        val trend: PdbTrend? = when {
                            priceDbStatus.windowRecordMissing -> null
                            priceDbStatus.windowStranded -> PdbTrend.FLAT
                            else -> {
                                val d = priceDbStatus.adjustWindowDelta
                                when {
                                    d == null -> null
                                    d > 1e-6 -> PdbTrend.UP
                                    d < -1e-6 -> PdbTrend.DOWN
                                    else -> PdbTrend.FLAT
                                }
                            }
                        }
                        val trendColor: androidx.compose.ui.graphics.Color? = when (trend) {
                            PdbTrend.UP -> KOiLColors.PriceUp
                            PdbTrend.DOWN -> KOiLColors.PriceDown
                            PdbTrend.FLAT -> unitColor
                            null -> null
                        }
                        // 三角是纯视觉，读屏要念出方向词，否则只剩「24 期」
                        val trendA11y: String? = when (trend) {
                            PdbTrend.UP -> stringResource(R.string.koil_pdb_main_a11y_up, priceDbStatus.mainPeriods)
                            PdbTrend.DOWN -> stringResource(R.string.koil_pdb_main_a11y_down, priceDbStatus.mainPeriods)
                            PdbTrend.FLAT -> stringResource(R.string.koil_pdb_main_a11y_flat, priceDbStatus.mainPeriods)
                            null -> null
                        }
                        // 数字与「期」共用一条基线，但拆成两个 Text：角标要画在「期」的上方，
                        // 若还跟上标字符一样挂在数字后面，会占掉横向位置，把 24 整块挤左 42px，
                        // 横线看起来就悬在「期」头顶（而不是 24 的右肩）。
                        Row(
                            modifier = if (trendA11y != null) {
                                Modifier.clearAndSetSemantics { contentDescription = trendA11y }
                            } else {
                                Modifier
                            },
                        ) {
                            Text(
                                text = priceDbStatus.mainPeriods.toString(),
                                fontSize = KOiLType.DisplayXXLarge,
                                fontWeight = FontWeight.SemiBold,
                                // 46sp 数字的字距收紧 0.8sp：定宽块内要装下三位数期数
                                letterSpacing = (-0.8).sp,
                                color = numberColor,
                                // 行高按字形实际高度给（46sp 的系统字体行高约 60sp），
                                // 小于它时 Text 仍会按行高取高、把字形底裁掉。
                                lineHeight = KOiLLineHeight.LineSixty,
                                maxLines = 1,
                                modifier = Modifier.alignByBaseline(),
                            )
                            Text(
                                text = unit,
                                fontSize = KOiLType.Subtitle,
                                // 行高收到字号：布局盒不再比字形高半行，角标的落点才好算
                                lineHeight = KOiLType.Subtitle,
                                color = unitColor,
                                maxLines = 1,
                                modifier = Modifier
                                    .alignByBaseline()
                                    .padding(start = 4.dp)
                                    .then(
                                        if (trendColor == null) Modifier else Modifier.drawWithContent {
                                            drawContent()
                                            val cx = size.width / 2f
                                            // 24 字形高约 41dp、期字高约 14dp（3.5x 屏实测 123 / 48px），
                                            // 两者差值的一半约 11dp —— 角标就落在「数字比期多出来那段」的中点。
                                            val cy = -11.dp.toPx()
                                            when (trend) {
                                                PdbTrend.UP, PdbTrend.DOWN -> {
                                                    val hw = 4.dp.toPx()
                                                    val hh = 3.5.dp.toPx()
                                                    val path = Path().apply {
                                                        if (trend == PdbTrend.UP) {
                                                            moveTo(cx, cy - hh)
                                                            lineTo(cx + hw, cy + hh)
                                                            lineTo(cx - hw, cy + hh)
                                                        } else {
                                                            moveTo(cx, cy + hh)
                                                            lineTo(cx + hw, cy - hh)
                                                            lineTo(cx - hw, cy - hh)
                                                        }
                                                        close()
                                                    }
                                                    drawPath(path, trendColor)
                                                }
                                                else -> drawRect(
                                                    color = trendColor,
                                                    topLeft = Offset(cx - 4.dp.toPx(), cy - 0.75.dp.toPx()),
                                                    size = Size(8.dp.toPx(), 1.5.dp.toPx()),
                                                )
                                            }
                                        },
                                    ),
                            )
                        }
                    }

                    // 上块到三条的缝与三条之间那两条缝取同一个值（8dp）：
                    // 整块三种缝里只剩 8dp，读起来是「一格上块 + 一排三格」而不是四段松块。
                    Spacer(Modifier.height(8.dp))

                    // —— 下三枚：等宽横排，条高与首页右列单条完全同一套几何 ——
                    // 高 (150 − 2×8)/3 ≈ 44.67dp、缝 8dp，与「最新油價」卡右列逐像素同值；
                    // 一张横排、一张竖排，条高一致，两卡在纵向上的节奏才是同一档。
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height((fontScaled(CardGridHeight) - fontScaled(16.dp)) / 3),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StatPillItem(
                            icon = KOiLIcons.Location,
                            label = stringResource(R.string.koil_pdb_provinces),
                            value = priceDbStatus.provinceCount,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                        StatPillItem(
                            icon = KOiLIcons.FuelPump,
                            label = stringResource(R.string.koil_pdb_grades),
                            value = priceDbStatus.gradeCount,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                        StatPillItem(
                            icon = KOiLIcons.Data,
                            label = stringResource(R.string.koil_pdb_records),
                            value = priceDbStatus.total,
                            onClick = onOpenRecords,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }

                    Spacer(Modifier.height(rowGap))

                    // —— 进度条 + 状态线（点色即状态色）——
                    if (progressFraction != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.13f)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(progressFraction)
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(KOiLColors.Primary),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(stateColor),
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = stateText,
                            fontSize = KOiLType.BodySmall,
                            fontWeight = FontWeight.Medium,
                            color = stateColor,
                            maxLines = 1,
                            // 撑满剩余宽度：右段才能一路顶到卡的内容右内距，
                            // 与右侧胶囊的 31/4/2852 右端对齐。之前 fill=false 让左文只占自身宽度，
                            // 剩下那截留白被算在右段"分栏"里，右段就永远差一截。
                            modifier = Modifier.weight(1f),
                        )
                        // 窄屏（360dp）下这两段会挤：左侧已优先保留状态结论，
                        // 倒计时整句可换行前先让位给状态文案（weight fill=false 就是这么用的）。
                        // 右侧与左侧对称：同样一颗圆点，但用主色——左点讲"数据健康度"（绿/黄/红），
                        // 右点只是"下一轮调价是个日程"，两套语义不混用同一种颜色。
                        if (countdownText != null) {
                            Spacer(Modifier.width(8.dp))
                            // 不再给右段分栏权重：它按内容宽度收边，右边缘就是 Row 的右边缘。
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(KOiLColors.Primary),
                                )
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    text = countdownText,
                                    fontSize = KOiLType.CaptionLarge,
                                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                                    maxLines = 1,
                                    textAlign = TextAlign.End,
                                )
                            }
                        }
                    }

                    // 行 1（窗口结论）与行 2（倒计时 + 上次检查）已并入状态线与「诊断与同步」页：
                    // 卡面只留一句结论 + 一个倒计时，避免同一屏三处都在说"数据新不新"。

                    // —— 行 3：上次核对结论（只显示失败类）——
                    // 光有「最近检查 21:44」看不出那次到底怎么了：是入库了、搁浅了、源滞后跳过，
                    // 还是直接失败。但正常的「已入库/无变化/搁浅」由行 1 + 行 2 已表达，再念一遍
                    // 只是噪音；跳过/存疑类（源滞后、待确认无变化、窗口日）本身只说「这次没干活」，
                    // 结论已落在下一张卡的「核驗略過 · 时间」上，卡面不再占一行。
                    // 所以这里只留失败类（琥珀 ⚠）：失败要用户动手（换网、稍后重试），
                    // 跳过是系统自己处理了、用户不用管。常态两行，真出错才冒出第三行。
                    val lastOutcome = priceDbStatus.lastOutcome
                    val presentation = lastOutcome?.let { presentOutcome(it) }
                    if (presentation != null && presentation.tier == OutcomeTier.WARNING && presentation.text != null) {
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = KOiLIcons.Warning,
                                contentDescription = null,
                                tint = KOiLColors.OutcomeWarning,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = presentation.text,
                                fontSize = KOiLType.BodySmall,
                                lineHeight = KOiLLineHeight.LineFifteen,
                                color = KOiLColors.OutcomeWarning,
                            )
                        }
                    }
                    // 状态行到下面那条线之间留一个块距：线与文字贴死会像下划线，
                    // 空 12dp 之后才是「下一段开始」的读法，与独立卡里卡头下那条线同一节奏。
                    if (mergedSync) {
                        Spacer(Modifier.height(rowGap))
                    }
                }
                // —— 合并进来的下半段：最近两条流水 → 一个分割线 → 两个源 ——
                // 两段自带 horizontal 16dp，所以挂在内层（已带 16dp 内距）之外。
                // 流水上下各一条线：上面与状态行分开、下面与源分开，三段才是齐平的并列关系。
                if (mergedSync) {
                    DiagnosticsHistory(
                        entries = syncHistory,
                        visibleMax = HISTORY_VISIBLE_COMPACT,
                        bottomDivider = true,
                    )
                    DiagnosticsChannels(priceDbStatus, showDivider = false)
                }
            }
            // 点宫格弹出的年度涨跌：官方居中形态（largeScreen = true → 缩放淡入、屏幕居中）。
            // 内容只有两段，不需要标题，也不需要按钮 —— 点遮罩或返回手势收掉。
            if (showYearAdjustDialog) {
                KOiLGlassDialog(
                    show = true,
                    onDismissRequest = { showYearAdjustDialog = false },
                    largeScreen = true,
                ) {
                    MainYearAdjustContent(priceDbStatus)
                }
            }
}

/**
 * 「油價資料庫」行的下半段，单独一张卡：诊断入口 + 自动更新。
 *
 * 与数据卡分开是因为这两件事的性质不同：上面是"库里的数据"，这里是"怎么维护它"；
 * 挤在一张卡里，一路滚到底会以为宫格、按钮、开关是同一层信息。
 */