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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.llpop.koil.ui.component.LocalOnGlassSurface
import com.llpop.koil.ui.theme.KOiLColors
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import com.llpop.koil.ui.component.KOiLGlassCapsule
import com.llpop.koil.ui.component.rememberCapsuleBackdrop
import com.llpop.koil.ui.component.KOiLPillChevron
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** 油价上调色（涨红） / 下调色（跌绿） */
internal val UpColor = KOiLColors.PriceUp
internal val DownColor = KOiLColors.PriceDown

@Composable
internal fun DropdownPill(
    label: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    // 与首页省份胶囊完全同一套动效：底随展开淡出（淡出期间走兜底实底，不用玻璃）、
    // 文字与折线留在原位、折线翻转 180°；不再走官方锚面（锚面会把值文本藏起来，折线看不到翻转）。
    // 底本身直接复用全 App 唯一胶囊（KOiLGlassCapsule），与数据页「補錄」同一份采样参数、
    // 同一条描边、同一条按下推送反馈。
    val appear by animateFloatAsState(
        targetValue = if (expanded) 0f else 1f,
        animationSpec = tween(180),
        label = "dropdownPillAppear",
    )
    KOiLGlassCapsule(
        backdrop = rememberCapsuleBackdrop(appear),
        surfaceAlpha = appear,
        onClick = onToggle,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                fontSize = KOiLType.Body,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onBackground,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.width(5.dp))
            // 胶囊是紧凑控件，塞不下设置行那种上下双折线（两条线拉开后顶满上下边），
            // 这里用单折线，线宽取 1.4dp 与 DropdownArrowEndAction 的绘制线宽一致
            KOiLPillChevron(expanded = expanded, tint = MiuixTheme.colorScheme.onBackground)
        }
    }
}



/** 汇总单元格 */
@Composable
internal fun SummaryCell(
    modifier: Modifier = Modifier,
    label: String,
    value: String,
    valueColor: Color,
    valueFontSize: TextUnit = KOiLType.Title,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            fontSize = KOiLType.CaptionLarge,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = value,
            fontSize = valueFontSize,
            fontWeight = FontWeight.Bold,
            color = valueColor,
        )
    }
}

/** 价格走势折线图（横轴=调价次序，纵轴=价格）；点击数据点显示日期+价格 */
@Composable
internal fun PriceTrendCanvas(items: List<PriceAdjustItem>, modifier: Modifier = Modifier) {
    val gridColor = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.1f)
    val labelColor = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.6f)
    val lineColor = KOiLColors.Primary
    // 数据点气泡：实色卡上 surfaceContainer 才和卡面对得上；卡片是采样玻璃时这里
    // 会变成一块实色贴片，换成 onSurface 的极低 alpha（描边和文字仍按主题走）。
    val bubbleBg = if (LocalOnGlassSurface.current) {
        MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    } else {
        MiuixTheme.colorScheme.surfaceContainer
    }
    val bubbleBorder = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.25f)
    val dotInnerColor = MiuixTheme.colorScheme.surface
    val onBgColor = MiuixTheme.colorScheme.onBackground
    val prices = items.map { it.price }
    var selectedIndex by remember { mutableStateOf<Int?>(null) }
    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .height(170.dp)
            .pointerInput(prices.size) {
                fun nearestIndex(px: Float): Int? {
                    if (prices.size < 2) return if (prices.size == 1) 0 else null
                    val padLpx = 38.dp.toPx()
                    val wPx = size.width - padLpx - 12.dp.toPx()
                    val step = wPx / (prices.size - 1)
                    return ((px - padLpx) / step).roundToInt().coerceIn(0, prices.size - 1)
                }
                // 点击 + 横向拖动跟随：按住/横向拖动实时显示该点日期+价格；
                // 纵向拖动不消费，让给外层滚动容器正常滚页
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var dragging = false
                    val slop = viewConfiguration.touchSlop
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed) break // 父级已消费（纵向滚动中）
                        val pos = change.position
                        if (!dragging) {
                            val dx = pos.x - down.position.x
                            val dy = pos.y - down.position.y
                            // 横向意图（|dx| >= |dy|）且越过 slop 才进入跟随
                            if (dx * dx + dy * dy >= slop * slop && kotlin.math.abs(dx) >= kotlin.math.abs(dy)) {
                                dragging = true
                                change.consume()
                                selectedIndex = nearestIndex(pos.x)
                            }
                        } else {
                            change.consume()
                            selectedIndex = nearestIndex(pos.x)
                        }
                        if (change.changedToUp()) {
                            if (!dragging) {
                                // 纯点击：显示该点
                                selectedIndex = nearestIndex(down.position.x)
                            }
                            break
                        }
                    }
                }
            }
            .drawWithCache {
                if (prices.isEmpty()) {
                    onDrawBehind { }
                } else {
                    val padL = 38.dp.toPx()
                    val padR = 12.dp.toPx()
                    val padT = 10.dp.toPx()
                    val padB = 24.dp.toPx()
                    val w = size.width - padL - padR
                    val h = size.height - padT - padB

                    val minP = prices.minOrNull() ?: 0.0
                    val maxP = prices.maxOrNull() ?: 0.0
                    val span = (maxP - minP).coerceAtLeast(0.1)
                    // 上下留 15% 边距
                    val lo = minP - span * 0.15
                    val hi = maxP + span * 0.15
                    val range = (hi - lo).coerceAtLeast(0.1)

                    fun xAt(i: Int): Float = padL + (i.toFloat() / (prices.size - 1).coerceAtLeast(1)) * w
                    fun yAt(v: Double): Float = padT + h - (((v - lo) / range).toFloat() * h)

                    // —— 尺寸/数据相关的几何与画笔：这里只算一次 ——
                    // 滚动重绘、选中气泡逐帧变化都只走 onDrawBehind，
                    // 不再每帧重建 Path、渐变 Brush 与文本 Paint
                    val gridLines = 4
                    val gridYs = (0..gridLines).map { i ->
                        val frac = i.toFloat() / gridLines
                        padT + h * frac to NumberFormat.measure(hi - range * frac)
                    }

                    val fillPath = Path().apply {
                        prices.forEachIndexed { i, v ->
                            val x = xAt(i)
                            val y = yAt(v)
                            if (i == 0) moveTo(x, y) else lineTo(x, y)
                        }
                        lineTo(xAt(prices.size - 1), padT + h)
                        lineTo(xAt(0), padT + h)
                        close()
                    }
                    val fillBrush = Brush.verticalGradient(
                        colors = listOf(lineColor.copy(alpha = 0.20f), lineColor.copy(alpha = 0.02f)),
                        startY = padT,
                        endY = padT + h,
                    )
                    val linePath = Path().apply {
                        prices.forEachIndexed { i, v ->
                            val x = xAt(i)
                            val y = yAt(v)
                            if (i == 0) moveTo(x, y) else lineTo(x, y)
                        }
                    }
                    val lineStroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx())

                    val gridPaint = android.graphics.Paint().apply {
                        color = android.graphics.Color.argb(
                            153,
                            (labelColor.red * 255).toInt(),
                            (labelColor.green * 255).toInt(),
                            (labelColor.blue * 255).toInt(),
                        )
                        textSize = 10.dp.toPx()
                    }
                    val bubblePaint = android.graphics.Paint().apply {
                        color = android.graphics.Color.argb(
                            255,
                            (onBgColor.red * 255).toInt(),
                            (onBgColor.green * 255).toInt(),
                            (onBgColor.blue * 255).toInt(),
                        )
                        textSize = 10.dp.toPx()
                        isAntiAlias = true
                    }

                    // 日期标签：首、尾 + 中间等距 2 个（点少时只画首尾，避免重叠）
                    val n = prices.size
                    val labelIdx = if (n >= 8) {
                        listOf(0, n / 4, n / 2, n * 3 / 4, n - 1).distinct()
                    } else {
                        listOf(0, n - 1)
                    }
                    val dateLabels = labelIdx.map { i ->
                        val label = items[i].label
                        val x = xAt(i)
                        val textW = gridPaint.measureText(label)
                        // 首标签左对齐、尾标签右对齐、中间居中对齐，避免越界
                        val drawX = when (i) {
                            0 -> padL
                            n - 1 -> (x - textW).coerceAtLeast(padL)
                            else -> (x - textW / 2).coerceIn(padL, padL + w - textW)
                        }
                        label to drawX
                    }

                    val hairline = 1.dp.toPx()
                    val startEndpointRadius = 3.dp.toPx()
                    val endEndpointRadius = 4.dp.toPx()
                    val selectedPointRadius = 5.dp.toPx()
                    val innerPointRadius = 2.dp.toPx()

                    onDrawBehind {
                        for ((y, text) in gridYs) {
                            drawLine(
                                color = gridColor,
                                start = Offset(padL, y),
                                end = Offset(padL + w, y),
                                strokeWidth = hairline,
                            )
                            drawContext.canvas.nativeCanvas.drawText(text, 2.dp.toPx(), y + 3.dp.toPx(), gridPaint)
                        }

                        // 曲线下方面积渐变填充
                        drawPath(path = fillPath, brush = fillBrush)
                        // 折线
                        drawPath(path = linePath, color = lineColor, style = lineStroke)
                        // 端点圆点
                        drawCircle(color = lineColor, radius = startEndpointRadius, center = Offset(xAt(0), yAt(prices.first())))
                        drawCircle(color = lineColor, radius = endEndpointRadius, center = Offset(xAt(n - 1), yAt(prices.last())))

                        // 选中点：竖虚线 + 放大圆点 + 气泡（日期 + 价格）
                        val sel = selectedIndex
                        if (sel != null && sel in prices.indices) {
                            val sx = xAt(sel)
                            val sy = yAt(prices[sel])
                            drawLine(
                                color = labelColor.copy(alpha = 0.8f),
                                start = Offset(sx, padT),
                                end = Offset(sx, size.height - padB),
                                strokeWidth = hairline,
                            )
                            drawCircle(color = lineColor, radius = selectedPointRadius, center = Offset(sx, sy))
                            drawCircle(color = dotInnerColor, radius = innerPointRadius, center = Offset(sx, sy))

                            val bubbleText = "${items[sel].label}  ¥${NumberFormat.measure(items[sel].price)}"
                            val textW = bubblePaint.measureText(bubbleText)
                            val bubbleW = textW + 12.dp.toPx()
                            val bubbleH = 20.dp.toPx()
                            // 气泡优先放在点上方；上方空间不足则放下方（且不压日期刻度）
                            val above = sy - bubbleH - 8.dp.toPx() > padT
                            val bubbleY = if (above) {
                                sy - bubbleH - 8.dp.toPx()
                            } else {
                                (sy + 10.dp.toPx()).coerceAtMost(size.height - padB - bubbleH)
                            }
                            val bubbleX = (sx - bubbleW / 2).coerceIn(padL, size.width - padR - bubbleW)
                            drawRoundRect(
                                color = bubbleBg,
                                topLeft = Offset(bubbleX, bubbleY),
                                size = androidx.compose.ui.geometry.Size(bubbleW, bubbleH),
                                cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                            )
                            drawRoundRect(
                                color = bubbleBorder,
                                topLeft = Offset(bubbleX, bubbleY),
                                size = androidx.compose.ui.geometry.Size(bubbleW, bubbleH),
                                cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = hairline),
                            )
                            drawContext.canvas.nativeCanvas.drawText(
                                bubbleText,
                                bubbleX + 6.dp.toPx(),
                                bubbleY + 14.dp.toPx(),
                                bubblePaint,
                            )
                        }

                        // 日期标签
                        drawContext.canvas.nativeCanvas.apply {
                            for ((label, drawX) in dateLabels) {
                                drawText(label, drawX, size.height - 6.dp.toPx(), gridPaint)
                            }
                        }
                    }
                }
            },
    )
}

/**
 * 调价时间线单条：0 中轴双向幅度条，不设左轨道。
 * 真机反馈：加左轨道会让每行变成「左节点 + 满宽底轨 + 端点」三层线，
 * 视觉过乱、也不符合选定的设计稿。因此严格对齐设计稿 A：
 * - 日期独占最左一列（与设计稿同宽语义），价格行与幅度条都在右侧列；
 * - 行 1：最新标签（如有）—— 价格 · 涨跌额 · 百分比，右对齐；
 * - 行 2：浅灰底轨 + 0 轴竖线；涨 = 从中轴向右伸红段，跌 = 向左伸绿段，
 *   段长 = 半宽 × (|幅度| / 区间最大幅度)，末端小圆点；搁浅/基准只有中轴 + 灰点。
 * 不设节点/竖线装饰，线条数量与设计稿一致。
 */
@Composable
internal fun AdjustTimelineItem(
    item: PriceAdjustItem,
    isLatest: Boolean,
    isLast: Boolean,
    maxAbsDiff: Double,
) {
    val diff = item.diff
    val stranded = item.isStranded
    val accent: Color = when {
        stranded -> MiuixTheme.colorScheme.onBackgroundVariant
        diff != null && diff > 0.001 -> UpColor
        diff != null && diff < -0.001 -> DownColor
        else -> MiuixTheme.colorScheme.onBackgroundVariant
    }
    // 彩段占比：以当前筛选区间的最大幅度为满格 → 任何数据量级下条长都有可比性（固定 1 元满格
    // 会导致全是很短的条）；非零幅度保底 3%，保证 0.01 元这种小调价也看得见。
    val absDiff = diff?.let { kotlin.math.abs(it) } ?: 0.0
    val hasBar = !stranded && absDiff > 0.001
    val barFrac = if (hasBar) (absDiff / maxAbsDiff).toFloat().coerceIn(0.03f, 1f) else 0f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
    ) {
        // —— 时间左侧加「导线」——
        // 竖线把相邻节点串起来，节点按 涨红 / 跌绿 / 搁浅·基准（空心灰）着色：
        // 连续涨跌的节奏、搁浅的位置都能一路扫下来，比只有孤立圆点更有时间感；
        // 幅度信息仍由右侧中轴条承担，两者不重复（一条管「节奏」，一条管「大小」）。
        Box(
            modifier = Modifier
                .width(16.dp)
                .fillMaxHeight(),
        ) {
            if (!isLast) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .width(2.dp)
                        .fillMaxHeight()
                        // 日期左边的线取 2dp/0.32（真机反馈 1.5dp/0.18 几乎融进卡片底），
                        // 仍低于节点(0.7/1.0)保持从属关系。
                        .background(accent.copy(alpha = 0.32f)),
                )
            }
            val dotSize = if (isLatest) 9.dp else 7.dp
            val hollow = stranded || diff == null || kotlin.math.abs(diff) <= 0.001
            // 对齐：圆点中心 = 行 1 文字的垂直中心。最新行 17sp（行高约 21dp，中心约 10.5dp）→
            // 9dp 点 top 6dp；普通行 15sp（中心约 9.5dp）→ 7dp 点 top 6dp（10/8dp 偏低，真机反馈）。
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 6.dp)
                    .size(dotSize)
                    .then(
                        if (hollow) {
                            Modifier.border(BorderStroke(1.5.dp, accent.copy(alpha = 0.7f)), CircleShape)
                        } else {
                            Modifier.background(accent, CircleShape)
                        }
                    ),
            )
        }
        // —— 日期列：独占最左（设计稿 A 的 46px 列），价格与幅度条都在右侧列 ——
        Text(
            text = item.label,
            fontSize = KOiLType.CaptionLarge,
            color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.85f),
            modifier = Modifier
                .width(46.dp)
                .padding(top = 3.dp),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(bottom = if (isLast) 0.dp else 16.dp),
        ) {
            // —— 行 1：价格（左）· 最新标签（价格右侧）· 涨跌额 ····· 百分比（顶最右）——
            // 字号规则：单条内 价格/涨跌额/百分比 统一 14sp，只有「最新」那条整体大一号
            // （价格 17sp、涨跌额与百分比 16sp），层次只留给当前价，其余记录一律平权，字号一致。
            val numSize = if (isLatest) KOiLType.Title else KOiLType.BodyLarge
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "¥${NumberFormat.measure(item.price)}",
                    // 价格列定宽：涨跌额从固定 x 起排，纵向成一条列线。
                    // 真机反馈「价格与涨跌额间距太开」：价格列定宽 56dp（仍覆盖 17sp 粗体 ¥10.15 ≈54dp），
                    // 列后间距 4dp，普通行（15sp ¥7.89 ≈40dp）的空档约 15dp，列线保持。
                    // 用 widthIn 而非 width：真出现三位数价格时让它自然撑开，不裁切。
                    modifier = Modifier.widthIn(min = 56.dp),
                    fontSize = if (isLatest) KOiLType.TitleLarge else KOiLType.Subtitle,
                    fontWeight = FontWeight.Bold,
                    color = if (stranded) {
                        MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.7f)
                    } else {
                        MiuixTheme.colorScheme.onBackground
                    },
                )
                Spacer(Modifier.width(4.dp))
                // 右端：涨跌额 / 搁浅 / 基准价 / 持平
                when {
                    stranded -> Text(
                        text = stringResource(R.string.koil_detail_stranded),
                        fontSize = KOiLType.CaptionLarge,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )

                    diff == null -> Text(
                        text = stringResource(R.string.koil_pdb_first_base),
                        fontSize = KOiLType.CaptionLarge,
                        color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.8f),
                    )

                    diff > 0.001 -> Text(
                        text = stringResource(R.string.koil_detail_delta_up, diff),
                        fontSize = numSize,
                        fontWeight = FontWeight.SemiBold,
                        color = UpColor,
                    )

                    diff < -0.001 -> Text(
                        text = stringResource(R.string.koil_detail_delta_down, -diff),
                        fontSize = numSize,
                        fontWeight = FontWeight.SemiBold,
                        color = DownColor,
                    )

                    else -> Text(
                        text = stringResource(R.string.koil_pdb_flat),
                        fontSize = KOiLType.CaptionLarge,
                        color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.8f),
                    )
                }
                if (isLatest) {
                    // 最新标签在「价格 ¥x + 涨跌额」的右侧（不在价格左侧，也不夹在两者之间）
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.koil_detail_latest),
                        fontSize = KOiLType.Caption,
                        fontWeight = FontWeight.Medium,
                        color = KOiLColors.Primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(KOiLColors.Primary.copy(alpha = 0.12f))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
                val pct = item.pctChange
                // 百分比顶到行最右（设计稿 A）；没有百分比时这格空着，保持价格行的右端干净
                Spacer(Modifier.weight(1f))
                if (pct != null) {
                    Text(
                        text = if (pct >= 0) {
                            stringResource(R.string.koil_detail_pct_up, NumberFormat.measure(pct * 100))
                        } else {
                            stringResource(R.string.koil_detail_pct_down, NumberFormat.measure(-pct * 100))
                        },
                        fontSize = numSize,
                        color = accent.copy(alpha = 0.9f),
                    )
                }
            }
            Spacer(Modifier.height(7.dp))
            // —— 行 2：0 中轴双向幅度条 ——
            // 不用「整行灰轨 + 彩段从左往右长」：方向靠颜色区分，涨跌都朝同一边长，读起来像进度条。
            // 以中轴为 0：涨从中轴向右伸红段、跌向左伸绿段，幅度 = 半宽 × (|幅度| / 区间最大幅度)。
            // 方向与大小同时可见，左右两侧都被利用；搁浅/基准价只有中轴 + 一个灰点，不会与「小幅涨跌」混淆。
            val axisColor = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.3f)
            // 灰色底带（用户反馈：裸细线浮在黑底上显得乱，坐在一条圆角灰带上更归置）
            // 底带透明度 0.14：0.09 在黑色卡片上几乎看不出来
            val bandColor = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.14f)
            val flatDotColor = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.55f)
            // 底带 6dp，彩段 4dp——上下各留 1dp 灰边，条「嵌」在带里而不是把带填满。
            // 彩段与底带同高（8dp）真机看太粗壮、像进度条；
            // 「底带 8 + 彩段 5」真机反馈灰底带仍偏粗，故取「底带 6 + 彩段 4」。
            val bandDp = 6.dp
            val barDp = 4.dp
            val barFracHalf = (barFrac / 2f).coerceIn(0.01f, 0.5f)
            val isRise = diff != null && diff > 0.001
            // 用 Canvas 按中轴算绝对坐标，而不是 Box + fillMaxWidth(frac)：
            // 后者的 frac 是相对**整行**宽度的，再靠 align(CenterEnd) 贴边 → 彩段实际是
            // 「从右边缘往左长」，和设计稿的「从中轴往外伸」完全相反（真机实测）。
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(12.dp),
            ) {
                val cy = size.height / 2f
                val cx = size.width / 2f
                val bandH = bandDp.toPx()
                // 灰色底带：整行一条圆角浅灰「底」，幅度条坐在上面，行列感更强
                drawRoundRect(
                    color = bandColor,
                    topLeft = Offset(0f, cy - bandH / 2f),
                    size = Size(size.width, bandH),
                    cornerRadius = CornerRadius(bandH / 2f, bandH / 2f),
                )
                // 0 轴：中轴竖线（涨跌的分界），画在底带高度内；彩段会盖住它的一半
                drawLine(
                    color = axisColor,
                    start = Offset(cx, cy - bandH / 2f + 1.dp.toPx()),
                    end = Offset(cx, cy + bandH / 2f - 1.dp.toPx()),
                    strokeWidth = 1.5.dp.toPx(),
                )
                if (hasBar) {
                    // 彩段：严格从中轴出发，涨向右、跌向左，长度 = 半宽 × 幅度占比。
                    // 粗细 5dp（底带 8dp 内嵌、上下各留 1.5dp 灰边）；Round cap 让靠中轴那端
                    // 收成圆头，和中轴竖线衔接自然，外侧端由圆点盖住。
                    val len = barFracHalf * size.width
                    val endX = if (isRise) cx + len else cx - len
                    drawLine(
                        color = accent,
                        start = Offset(cx, cy),
                        end = Offset(endX, cy),
                        strokeWidth = barDp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    // 端点：直径 7dp > 底带高 6dp，上下各探出 0.5dp 仍能锁住位置
                    drawCircle(accent, 3.5.dp.toPx(), Offset(endX, cy))
                } else {
                    // 搁浅 / 基准价：中轴上一个灰点——价格没动
                    drawCircle(flatDotColor, 3.dp.toPx(), Offset(cx, cy))
                }
            }
        }
    }
}
