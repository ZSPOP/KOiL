package com.llpop.koil.ui.screen

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.ui.component.KOiLGlassCapsule
import com.llpop.koil.ui.component.KOiLHorizontalDivider
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.ui.screen.records.RecordsUiState
import com.llpop.koil.ui.theme.KOiLColors
import kotlin.math.abs
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.component.icons.KOiLIcons



// ===== Six metrics, 2×2 grid (aligned with the web) =====
@Composable
internal fun SummaryGrid(
    uiState: RecordsUiState,
    // Without anomalies it does not take a whole card but folds into one small line at the card's bottom (null = anomalies present, not shown)
    stableNote: String? = null,
) {
    val stats = uiState.stats
    val prev = uiState.prevStats
    fun pct(cur: Double, prevVal: Double?): Double? =
        if (prevVal != null && prevVal > 0) (cur - prevVal) / prevVal * 100 else null

    // Two sections: the metric grid / the trend and summary (no divider between them, the padding separates)
    // The range filter has moved outside the card (its own row above the page) and the card starts at the metric grid
    Column(modifier = Modifier.padding(top = 16.dp, start = 16.dp, end = 16.dp)) {
        // -- Six metrics 3×2 (one size at 21sp; mileage / volume growth are neutral grey, with no good-or-bad judgement) --
        Row(modifier = Modifier.fillMaxWidth()) {
            StatCell(
                Modifier.weight(1f),
                icon = KOiLIcons.WaterDrop,
                // With no full-tank anchor it degrades to the long-run average, and the label must say so rather than pass as the range average
                label = if (stats.longTermAvg) stringResource(R.string.koil_rec_long_term_avg)
                else stringResource(R.string.koil_stat_avg_consumption),
                value = NumberFormat.measure(stats.avgOilConsumption ?: 0.0),
                unit = "L/100km",
                comparePct = pct(stats.avgOilConsumption ?: 0.0, prev?.avgOilConsumption),
            )
            Spacer(Modifier.width(12.dp))
            StatCell(
                Modifier.weight(1f),
                icon = KOiLIcons.CostPerKm,
                // Without a full-tank anchor this value is likewise the long-run average fallback (total fuel / total distance), and the label must say so rather than pass as a range value
                label = if (stats.longTermAvg) stringResource(R.string.koil_rec_long_term_avg)
                else stringResource(R.string.koil_stat_cost_per_km),
                value = NumberFormat.money(stats.avgCostPerKm ?: 0.0),
                unit = stringResource(R.string.koil_stat_cost_unit),
                comparePct = pct(stats.avgCostPerKm ?: 0.0, prev?.avgCostPerKm),
            )
            Spacer(Modifier.width(12.dp))
            StatCell(
                Modifier.weight(1f),
                icon = KOiLIcons.Speed,
                label = stringResource(R.string.koil_stat_total_mileage),
                value = NumberFormat.grouped(stats.totalDistance),
                unit = "km",
                comparePct = pct(stats.totalDistance, prev?.totalDistance),
                // Mileage growth does not mean worse: neutral grey, showing only the size of the change
                neutral = true,
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            StatCell(
                Modifier.weight(1f),
                icon = KOiLIcons.FuelPump,
                label = stringResource(R.string.koil_stat_total_oil),
                value = NumberFormat.grouped(stats.totalOilAmount),
                unit = "L",
                comparePct = pct(stats.totalOilAmount, prev?.totalOilAmount),
                neutral = true,
            )
            Spacer(Modifier.width(12.dp))
            StatCell(
                Modifier.weight(1f),
                icon = KOiLIcons.IncomeReceipt,
                label = stringResource(R.string.koil_stat_total_cost),
                value = "¥" + NumberFormat.grouped(stats.totalActual),
                unit = "",
                comparePct = pct(stats.totalActual, prev?.totalActual),
            )
            Spacer(Modifier.width(12.dp))
            // Total payable carries little information (almost the same value as total paid), so the average oil price is used (with month-over-month, showing the price trend)
            StatCell(
                Modifier.weight(1f),
                icon = KOiLIcons.AvgPrice,
                label = stringResource(R.string.koil_stat_avg_price),
                value = NumberFormat.measure(stats.avgUnitPriceActual ?: 0.0),
                unit = stringResource(R.string.koil_stat_price_unit_long),
                comparePct = pct(stats.avgUnitPriceActual ?: 0.0, prev?.avgUnitPriceActual),
            )
        }
    }
    Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        // The metric area and the trend area are grouped by a pale divider
        KOiLHorizontalDivider(Modifier.padding(top = 10.dp, bottom = 10.dp))
        // There is no paid-vs-payable comparison bar — per the user's request no saving hint is shown
        // The fuel-economy trend sparkline (no separate trend card, no axes or legend, expressing shape only)
        val sparkValues = remember(uiState.trend) {
            // A short closed interval (<100km) distorts badly on its own: hidden from the trend (still counted in the totals, per the final decision)
            uiState.trend.mapNotNull { if (it.lowConfidence) null else it.oilConsumption }.takeLast(40)
        }
        if (sparkValues.size >= 2) {
            // A reference is added — the last value alone cannot show whether it is currently high or low; the sample count and range are given
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.koil_rec_spark_label),
                    fontSize = KOiLType.CaptionLarge,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                    maxLines = 1,
                    softWrap = false,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(
                        R.string.koil_rec_spark_range,
                        sparkValues.size,
                        NumberFormat.fixedAtHundredth(sparkValues.min()),
                        NumberFormat.fixedAtHundredth(sparkValues.max()),
                    ),
                    fontSize = KOiLType.Micro,
                    color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.7f),
                    maxLines = 1,
                    softWrap = false,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = NumberFormat.fixedAtHundredth(sparkValues.last()),
                    fontSize = KOiLType.BodySmall,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.onBackground,
                    maxLines = 1,
                    softWrap = false,
                )
                Spacer(Modifier.width(2.dp))
                Text(
                    text = "L/100km",
                    fontSize = KOiLType.Micro,
                    color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.7f),
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Spacer(Modifier.height(6.dp))
            ConsumptionSparkline(
                values = sparkValues,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp),
            )
            Spacer(Modifier.height(10.dp))
        }
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = pluralStringResource(R.plurals.koil_rec_total_count, stats.totalCount, stats.totalCount),
                fontSize = KOiLType.BodySmall,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(
                    R.string.koil_rec_avg_distance_line,
                    (stats.avgDistancePerReoil ?: 0.0).toInt(),
                ),
                fontSize = KOiLType.CaptionLarge,
                color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.7f),
            )
        }
        // No anomalies → "no anomalies" does not take the whole card but folds into this line (saving about 80dp)
        if (stableNote != null) {
            KOiLHorizontalDivider(Modifier.padding(vertical = 8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(KOiLColors.Primary),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = stringResource(R.string.koil_rec_stable_inline),
                    fontSize = KOiLType.CaptionLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.onBackground,
                    maxLines = 1,
                    softWrap = false,
                )
                Text(
                    text = " · $stableNote",
                    fontSize = KOiLType.CaptionLarge,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
internal fun StatCell(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    label: String,
    value: String,
    unit: String,
    comparePct: Double? = null,
    // Metrics like mileage / volume where "up does not mean worse" get no judgement, only the size of the change (neutral grey)
    neutral: Boolean = false,
) {
    // All six metrics use 21sp (so size differences do not mislead about importance); the dark theme uses the light variant
    val darkBg = MiuixTheme.colorScheme.background.luminance() < 0.5f
    val upColor = if (darkBg) KOiLColors.AttentionNight else KOiLColors.AttentionDay
    val downColor = if (darkBg) KOiLColors.GoodNight else KOiLColors.GoodDay
    // Cell content is horizontally centred — start alignment would crowd all three columns to the cell's left
    // with about 20% of the screen width left blank on the right, visually off to one side; centred, the three columns balance
    Column(modifier = modifier.padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = KOiLColors.Primary.copy(alpha = 0.85f),
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = label,
                fontSize = KOiLType.CaptionLarge,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value,
                // All six metrics use 21sp (no 24/19sp mixing)
                fontSize = KOiLType.DisplayLarge,
                fontWeight = FontWeight.Bold,
                color = MiuixTheme.colorScheme.onBackground,
                maxLines = 1,
                softWrap = false,
            )
            if (unit.isNotBlank()) {
                Spacer(Modifier.width(2.dp))
                Text(
                    text = unit,
                    fontSize = KOiLType.Caption,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                    modifier = Modifier.padding(bottom = 3.dp),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        comparePct?.let { pct ->
            Spacer(Modifier.height(2.dp))
            if (abs(pct) >= 0.5) {
                val up = pct > 0
                Text(
                    text = "${if (up) "↑" else "↓"}${NumberFormat.pct(abs(pct))}%",
                    fontSize = KOiLType.Caption,
                    fontWeight = FontWeight.Medium,
                    color = when {
                        neutral -> MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.75f)
                        up -> upColor
                        else -> downColor
                    },
                )
            } else {
                // vs last period → flat: under 0.5% change say clearly that nothing changed rather than leaving the user to guess the comparison
                Text(
                    text = stringResource(R.string.koil_rec_flat),
                    fontSize = KOiLType.Caption,
                    color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.5f),
                )
            }
        }
    }
}

/**
 * The fuel-economy sparkline inside the summary card.
 * Only a polyline + the last point, no axes or grid — a line expresses the shape of a trend,
 * and no dual-axis chart is used (fuel economy + cost per km on one canvas): the two dimensions are not comparable and 9sp axis labels cannot be read.
 */
@Composable
internal fun ConsumptionSparkline(values: List<Double>, modifier: Modifier = Modifier) {
    val lineColor = KOiLColors.Primary
    Canvas(modifier = modifier) {
        if (values.size < 2) return@Canvas
        val minV = values.min()
        val maxV = values.max()
        val span = (maxV - minV).takeIf { it > 0.0001 } ?: 1.0
        val inset = 3.dp.toPx()
        val usableH = (size.height - inset * 2).coerceAtLeast(1f)
        val stepX = size.width / (values.size - 1)
        val pts = values.mapIndexed { i, v ->
            Offset(stepX * i, inset + usableH - ((v - minV) / span).toFloat() * usableH)
        }
        val path = Path().apply {
            moveTo(pts.first().x, pts.first().y)
            for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
        }
        drawPath(
            path = path,
            color = lineColor,
            style = Stroke(
                width = 1.6.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
        drawCircle(color = lineColor, radius = 2.4.dp.toPx(), center = pts.last())
    }
}

@Composable
internal fun AbnormalAlertCard(
    count: Int,
    peakConsumption: Double?,
    latestConsumption: Double?,
    onClick: () -> Unit,
) {
        // The whole row is no longer tappable: only the "view detail" capsule on the right is the entry.
        // The row used to be clickable, so a stray tap on card whitespace opened the detail panel.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                // The anomaly card is a "a problem was confirmed" conclusion, using the official shield-with-exclamation Report;
                // temporary hints on the page still use Warning (circle with exclamation), keeping the two meanings apart
                imageVector = KOiLIcons.Report,
                contentDescription = null,
                tint = KOiLColors.AttentionDay,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = pluralStringResource(R.plurals.koil_rec_abnormal_count, count, count),
                    fontSize = KOiLType.BodyLarge,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.onBackground,
                )
                // The highest / most recent two of the anomalies are used here rather than the average fuel economy (which repeats the summary card), so the information is new
                if (peakConsumption != null && latestConsumption != null) {
                    Text(
                        text = stringResource(
                            R.string.koil_rec_abnormal_peak,
                            NumberFormat.fixedAtHundredth(peakConsumption),
                            NumberFormat.fixedAtHundredth(latestConsumption),
                        ),
                        fontSize = KOiLType.CaptionLarge,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            // The right side does not use two lines of "range + count" (repeating the top filter and the summary card); it uses an explicit tap entry.
            // The press runs the component's Sink bounce; no longer a plain text run + arrow.
            KOiLGlassCapsule(
                // Not tinted primary: on the data page only back entry is brand blue (an add action); this is a view entry,
                // the same basis as settings' "details / manage" — glass itself + neutral text
                // This one has text only and no icon, so equal left / right padding is what centres it
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                onClick = onClick,
            ) {
                Text(
                    text = stringResource(R.string.koil_rec_detail_go),
                    fontSize = KOiLType.BodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onBackground,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
}
