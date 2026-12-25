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

/** Price-up colour (rise red) / price-down colour (drop green) */
internal val UpColor = KOiLColors.PriceUp
internal val DownColor = KOiLColors.PriceDown

@Composable
internal fun DropdownPill(
    label: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    // Exactly the same animation set as the home page's province capsule: the base fades with the expansion (a solid fallback base during the fade, no glass),
    // the text and the chevron stay in place, the chevron flips 180°; no official anchor surface (which would hide the value text so the flip is invisible).
    // The base itself reuses the app's only capsule (KOiLGlassCapsule), the same sampling parameters as the data page's "back entry",
    // the same stroke and the same press push feedback.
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
            // The capsule is a compact control and cannot fit the settings row's double chevron (two lines filling the edges once separated),
            // so a single chevron is used here, stroked at 1.4dp matching DropdownArrowEndAction's stroke width
            KOiLPillChevron(expanded = expanded, tint = MiuixTheme.colorScheme.onBackground)
        }
    }
}



/** Summary cell */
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

/** Price trend line chart (x = adjustment order, y = price); tapping a data point shows date + price */
@Composable
internal fun PriceTrendCanvas(items: List<PriceAdjustItem>, modifier: Modifier = Modifier) {
    val gridColor = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.1f)
    val labelColor = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.6f)
    val lineColor = KOiLColors.Primary
    // Data-point bubble: surfaceContainer only matches the card face on a solid card; when the card is sampled glass it
    // becomes a solid patch, so it switches to a very low-alpha onSurface (stroke and text still follow the theme).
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
                // Tap + horizontal drag follow: pressing / dragging horizontally shows that point's date + price in real time;
                // vertical drags are not consumed, left to the outer scroll container to scroll the page normally
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var dragging = false
                    val slop = viewConfiguration.touchSlop
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed) break // consumed by the parent (a vertical scroll in progress)
                        val pos = change.position
                        if (!dragging) {
                            val dx = pos.x - down.position.x
                            val dy = pos.y - down.position.y
                            // Only a horizontal intent (|dx| >= |dy|) past the slop enters follow mode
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
                                // Pure tap: show that point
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
                    // 15% margin above and below
                    val lo = minP - span * 0.15
                    val hi = maxP + span * 0.15
                    val range = (hi - lo).coerceAtLeast(0.1)

                    fun xAt(i: Int): Float = padL + (i.toFloat() / (prices.size - 1).coerceAtLeast(1)) * w
                    fun yAt(v: Double): Float = padT + h - (((v - lo) / range).toFloat() * h)

                    // —— Size / data dependent geometry and paints: computed only once here ——
                    // Scroll redraws and the selected bubble's frame-by-frame changes only go through onDrawBehind,
                    // no longer rebuilding the Path, gradient Brush and text Paint every frame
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

                    // Date labels: first, last + 2 evenly spaced in between (with few points only first and last, avoiding overlap)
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
                        // The first label is left-aligned, the last right-aligned, the middle ones centred, avoiding overflow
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

                        // Gradient fill of the area under the curve
                        drawPath(path = fillPath, brush = fillBrush)
                        // The polyline
                        drawPath(path = linePath, color = lineColor, style = lineStroke)
                        // End-point dots
                        drawCircle(color = lineColor, radius = startEndpointRadius, center = Offset(xAt(0), yAt(prices.first())))
                        drawCircle(color = lineColor, radius = endEndpointRadius, center = Offset(xAt(n - 1), yAt(prices.last())))

                        // Selected point: dashed vertical line + enlarged dot + bubble (date + price)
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
                            // The bubble prefers above the point; when there is no room above it goes below (and does not cover the date ticks)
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

                        // Date labels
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
 * A single adjustment timeline row: a bidirectional magnitude bar around a 0 axis, no left rail.
 * On-device feedback: a left rail turns each row into three layers of lines (left node + full-width base rail + end point),
 * visually too busy, and it does not match the chosen design mock. So it follows design mock A strictly:
 * - the date takes the leftmost column alone (same width semantics as the mock), the price row and the magnitude bar take the right column;
 * - row 1: latest tag (if any) — price · change amount · percentage, right-aligned;
 * - row 2: pale grey base rail + 0-axis vertical line; a rise extends a red segment right from the axis, a drop extends a green segment left,
 *   segment length = half width × (|magnitude| / the largest magnitude in the range), with a small dot at the end; stranded / baseline only the axis + a grey dot.
 * No node / vertical-line ornaments, the number of lines matches the mock.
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
    // Coloured segment ratio: the current filter range's largest magnitude is the full cell → segment length is comparable at any data scale (a fixed 1 yuan full cell
    // would make everything very short); a non-zero magnitude keeps a 3% floor so a 0.01 yuan adjustment is still visible.
    val absDiff = diff?.let { kotlin.math.abs(it) } ?: 0.0
    val hasBar = !stranded && absDiff > 0.001
    val barFrac = if (hasBar) (absDiff / maxAbsDiff).toFloat().coerceIn(0.03f, 1f) else 0f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
    ) {
        // —— A "guide line" added left of the time ——
        // The vertical line strings adjacent nodes together, coloured by rise red / drop green / stranded · baseline (hollow grey):
        // the rhythm of consecutive changes and the position of strandings can be scanned at a glance, more temporal than isolated dots;
        // the magnitude stays on the right-hand axis bar, the two do not repeat (one handles "rhythm", one "size").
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
                        // The line left of the date takes 2dp/0.32 (on device 1.5dp/0.18 almost melted into the card base),
                        // still below the node (0.7/1.0) to keep the subordination.
                        .background(accent.copy(alpha = 0.32f)),
                )
            }
            val dotSize = if (isLatest) 9.dp else 7.dp
            val hollow = stranded || diff == null || kotlin.math.abs(diff) <= 0.001
            // Alignment: the dot's centre = the vertical centre of row 1's text. The latest row is 17sp (line height about 21dp, centre about 10.5dp) →
            // a 9dp dot at top 6dp; a normal row is 15sp (centre about 9.5dp) → a 7dp dot at top 6dp (10/8dp sat too low on device).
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
        // —— Date column: alone on the far left (design mock A's 46px column), the price and magnitude bar in the right column ——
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
            // —— Row 1: price (left) · latest tag (right of the price) · change amount ····· percentage (far right) ——
            // Size rule: within one row price / change amount / percentage are all 14sp, only the "latest" row is one step larger
            // (price 17sp, change and percentage 16sp); the hierarchy is reserved for the current price, all other records are equal, same size.
            val numSize = if (isLatest) KOiLType.Title else KOiLType.BodyLarge
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "¥${NumberFormat.measure(item.price)}",
                    // Price column fixed width: the change amount starts from a fixed x, forming a vertical column line.
                    // On-device feedback "price and change amount too far apart": the price column is fixed at 56dp (still covering a 17sp bold ¥10.15 ≈54dp),
                    // 4dp gap after the column, leaving a normal row (15sp ¥7.89 ≈40dp) about 15dp of slack while the column line holds.
                    // widthIn rather than width: a three-digit price then expands naturally instead of being clipped.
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
                // Right end: change amount / stranded / reference price / flat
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
                    // The latest tag sits right of "price ¥x + change amount" (not left of the price, not wedged between the two)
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
                // The percentage goes to the row's far right (design mock A); with no percentage this cell stays empty, keeping the price row's right end clean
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
            // —— Row 2: the bidirectional magnitude bar around the 0 axis ——
            // Not "a full-width grey rail with a coloured segment growing left to right": direction would then be told by colour only, up and down growing the same way, reading like a progress bar.
            // With the axis as 0: a rise extends a red segment right from it, a drop extends a green one left, magnitude = half width × (|magnitude| / the largest magnitude in the range).
            // Direction and size are both visible and both sides are used; stranded / reference price only the axis + a grey dot, never confused with "a small change".
            val axisColor = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.3f)
            // Grey band underneath (user feedback: a bare thin line floating on a black base looks messy, sitting on a rounded grey band is tidier)
            // The band's alpha is 0.14: 0.09 is almost invisible on a black card
            val bandColor = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.14f)
            val flatDotColor = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.55f)
            // Band 6dp, coloured segment 4dp — 1dp grey edge above and below, so the bar is "set into" the band rather than filling it.
            // A segment as tall as the band (8dp) looked too chunky on device, like a progress bar;
            // "band 8 + segment 5" was still too thick on device, so "band 6 + segment 4".
            val bandDp = 6.dp
            val barDp = 4.dp
            val barFracHalf = (barFrac / 2f).coerceIn(0.01f, 0.5f)
            val isRise = diff != null && diff > 0.001
            // Absolute coordinates around the axis via Canvas, rather than Box + fillMaxWidth(frac):
            // the latter's frac is relative to the **whole row** width and then aligned to the edge with align(CenterEnd) → the segment actually
            // "grows from the right edge leftwards", the exact opposite of the mock's "extends outward from the axis" (measured on device).
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(12.dp),
            ) {
                val cy = size.height / 2f
                val cx = size.width / 2f
                val bandH = bandDp.toPx()
                // The grey band: one rounded pale grey "base" across the row, with the magnitude bar sitting on it, giving a stronger row / track feel
                drawRoundRect(
                    color = bandColor,
                    topLeft = Offset(0f, cy - bandH / 2f),
                    size = Size(size.width, bandH),
                    cornerRadius = CornerRadius(bandH / 2f, bandH / 2f),
                )
                // The 0 axis: the vertical line at the axis (the rise / drop boundary), drawn within the band's height; the coloured segment covers half of it
                drawLine(
                    color = axisColor,
                    start = Offset(cx, cy - bandH / 2f + 1.dp.toPx()),
                    end = Offset(cx, cy + bandH / 2f - 1.dp.toPx()),
                    strokeWidth = 1.5.dp.toPx(),
                )
                if (hasBar) {
                    // The coloured segment: strictly from the axis, right for a rise and left for a drop, length = half width × the magnitude ratio.
                    // Thickness 5dp (inset in the 8dp band with 1.5dp grey edges); the round cap curls the end near the axis
                    // into a round head that joins the axis line naturally, the outer end covered by the dot.
                    val len = barFracHalf * size.width
                    val endX = if (isRise) cx + len else cx - len
                    drawLine(
                        color = accent,
                        start = Offset(cx, cy),
                        end = Offset(endX, cy),
                        strokeWidth = barDp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    // The end point: 7dp diameter > the band's 6dp height, poking out 0.5dp above and below while still locking the position
                    drawCircle(accent, 3.5.dp.toPx(), Offset(endX, cy))
                } else {
                    // Stranded / reference price: one grey dot on the axis — the price did not move
                    drawCircle(flatDotColor, 3.dp.toPx(), Offset(cx, cy))
                }
            }
        }
    }
}
