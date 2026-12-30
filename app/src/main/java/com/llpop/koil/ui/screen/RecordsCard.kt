package com.llpop.koil.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.CapturedAnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxHeight
import com.llpop.koil.R
import com.llpop.koil.ui.component.CardSegment
import com.llpop.koil.ui.component.KOiLHorizontalDivider
import com.llpop.koil.ui.component.provinceLabel
import com.llpop.koil.domain.logic.ConsumptionStatus
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.domain.logic.RecordWithDerived
import com.llpop.koil.ui.theme.KOiLColors
import kotlin.math.abs
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.theme.KOiLLineHeight

// ===== Three-part record card (aligned with the web) =====
@Composable
internal fun RecordCard(
    record: RecordWithDerived,
    prevRecord: RecordWithDerived?,
    isInitial: Boolean,
    showMoreMenu: Boolean,
    onMoreMenu: (RecordWithDerived) -> Unit,
    // Modifier takes the first optional parameter slot (Compose convention; all callers use named arguments, so no compatibility issue)
    modifier: Modifier = Modifier,
    // For the expanded detail — this record and up to 5 older ones' valid fuel-economy average and count
    recentAvg: Double? = null,
    recentCount: Int = 0,
    onRect: (Rect) -> Unit = {},
) {
    val r = record.record
    // Tapping the card expands the detail (it collapses automatically once the LazyColumn recycles it)
    var expanded by remember(record.record.id) { mutableStateOf(false) }
    val isAbnormal = record.consumptionStatus == ConsumptionStatus.HIGH || record.consumptionStatus == ConsumptionStatus.LOW
    val isHigh = record.consumptionStatus == ConsumptionStatus.HIGH
    val accentColor = when {
        isHigh -> KOiLColors.AttentionDay
        record.consumptionStatus == ConsumptionStatus.LOW -> KOiLColors.NeutralAmber
        else -> KOiLColors.Primary
    }
    // Paid / station unit price and the difference (shared by the detail discount row and the bottom handle's visibility)
    val actualPrice = record.unitPriceActual ?: r.oilPrice
    val stationPrice = record.unitPricePayable ?: r.oilPrice
    val stationSaved = if (actualPrice != null && stationPrice != null && r.oilAmount > 0) {
        (stationPrice - actualPrice) * r.oilAmount
    } else null
    // Whether there is expandable content — decides whether the bottom expand-affordance handle shows
    val hasDetail = (recentAvg != null && record.oilConsumption != null) ||
        (stationSaved != null && !NumberFormat.isZeroAtDisplay(stationSaved))

    Box(
        modifier = modifier
            .fillMaxWidth()
            // Reports its own global position when shown on long-press (the page-level full-screen layer positions the round buttons from it)
            .onGloballyPositioned { if (showMoreMenu) onRect(it.boundsInRoot()) },
    ) {
        CardSegment(
            isFirst = true,
            isLast = true,
            outerBottomPadding = 0.dp,
            // The app-wide glass parameters shared with each page's grouped cards (LocalKOiLGlassSpec);
            // falls back to a solid automatically when blur / wallpaper is off or the device lacks RuntimeShader support
            glass = true,
            // Tap / long-press are handled by the card body (official Card semantics: gestures inside the background, outside the content),
            // so the Sink sink-in covers the whole glass; the content layer no longer mounts its own combinedClickable,
            // otherwise the inner layer consumes first and the Sink never gets the press, showing as "it reacts but gives no feedback".
            pressFeedbackType = PressFeedbackType.Sink,
            onClick = { if (showMoreMenu) onMoreMenu(record) else expanded = !expanded },
            onLongPress = { if (!showMoreMenu) onMoreMenu(record) },
        ) {
            // CardSegment's content slot is ColumnScope; the anomaly bar must overlay the content with matchParentSize,
            // so a Box is wrapped explicitly to take over the former BoxScope layout (list item spacing is given by padding(bottom) at the call site).
            Box {
            // The anomaly left bar (the anomaly card's only structural signal, widened to 4dp)
            if (isAbnormal) {
                // The outer Box is wrap-content (height constraints are infinite in a scrolling list), so fillMaxHeight resolves to 0 height and the bar vanishes;
                // matchParentSize follows the card's real size (not participating in measurement) and 4dp is taken inside
                Box(modifier = Modifier.matchParentSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(4.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        if (isHigh) KOiLColors.AttentionDay else KOiLColors.NeutralAmber,
                                        if (isHigh) KOiLColors.AttentionDayDeep else KOiLColors.NeutralAmberDeep,
                                    )
                                )
                            )
                            .align(Alignment.CenterStart),
                    )
                }
            }
            // Gestures have moved up to CardSegment's onClick/onLongPress (with pressFeedbackType = Sink);
            // mounting clickable here would let the inner layer consume first, so the outer Sink gets no press — i.e. no press feedback.
            Column(
                modifier = Modifier
                    .padding(start = if (isAbnormal) 16.dp else 16.dp, end = 16.dp, top = 13.dp, bottom = 13.dp),
            ) {
                // -- Top row: date chain (new date ← old date + days capsule) ····· paid amount on the right --
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = md(r.reoilDate),
                        fontSize = KOiLType.Title,
                        fontWeight = FontWeight.Bold,
                        color = MiuixTheme.colorScheme.onBackground,
                    )
                    if (prevRecord != null) {
                        Spacer(Modifier.width(4.dp))
                        // Uses the text glyph "←", in the same font style as the mileage row's "→" and the month-over-month "↑"
                        Text(
                            text = "←",
                            // Once the old date shrinks to 11sp the arrow shrinks with it
                            fontSize = KOiLType.BodySmall,
                            color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.6f),
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = md(prevRecord.record.reoilDate),
                            // The old date weakens to 11sp secondary information (user-finalized)
                            fontSize = KOiLType.CaptionLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    if (record.oilDays != null && !isInitial) {
                        Spacer(Modifier.width(6.dp))
                        // The same as the settings page's version badge; the size unified with the mileage capsule at 11sp
                        Pill(text = stringResource(R.string.koil_rec_oil_days, record.oilDays))
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "¥" + NumberFormat.money(r.actualAmount),
                        // The same 16sp as the date, leaving the visual anchor to the big fuel-economy number
                        fontSize = KOiLType.Title,
                        fontWeight = FontWeight.Bold,
                        color = MiuixTheme.colorScheme.onBackground,
                        maxLines = 1,
                        softWrap = false,
                    )
                }

                // -- Second row: mileage range + distance capsule + grade / volume capsule ····· cost per km on the right --
                Spacer(Modifier.height(7.dp))
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val gradePill = stringResource(
                            R.string.koil_rec_grade_pill,
                            r.oilGrade ?: "-",
                            NumberFormat.fixedAtHundredth(r.oilAmount),
                        )
                        if (prevRecord != null && record.distance != null) {
                            Text(
                                text = stringResource(
                                    R.string.koil_rec_range_line,
                                    (r.mileage - record.distance).toInt(),
                                    r.mileage.toInt(),
                                ),
                                fontSize = KOiLType.CaptionLarge,
                                color = MiuixTheme.colorScheme.onBackgroundVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(Modifier.width(5.dp))
                            Pill(text = stringResource(R.string.koil_rec_distance_pill, record.distance.toInt()))
                            Spacer(Modifier.width(5.dp))
                            // ② Capsule colouring: the grade capsule uses neutral grey to separate its meaning from the blue mileage capsule
                            Pill(text = gradePill, neutral = true)
                        } else {
                            Text(
                                text = stringResource(R.string.koil_rec_current_mileage, r.mileage.toInt()),
                                fontSize = KOiLType.CaptionLarge,
                                color = MiuixTheme.colorScheme.onBackgroundVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(Modifier.width(5.dp))
                            Pill(text = gradePill, neutral = true)
                        }
                    }
                    // Cost per km sits right under the ¥ paid amount (right side of the second row) and does not take the grey block's right column
                    if (record.costPerKm != null) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "¥" + NumberFormat.money(record.costPerKm) + "/km",
                            fontSize = KOiLType.Body,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.onBackground,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                // -- Fuel-economy area (no grey base, grouped by a pale divider; numbers left-aligned, unit price right-aligned to the content line) --
                if (record.oilConsumption != null && record.spanDistance != null) {
                    KOiLHorizontalDivider(Modifier.padding(vertical = 10.dp))
                    // In the dark theme 2E7D32/E65100 lack contrast, so the light variant switches by background brightness
                    val darkBg = MiuixTheme.colorScheme.background.luminance() < 0.5f
                    // Short-interval numbers distort (marked "short-trip reference") and the month-over-month delta is neither computed nor shown — the same basis as the anomaly decision
                    val delta = if (record.shortInterval) null else deltaText(
                        record.oilConsumption,
                        prevRecord?.oilConsumption,
                        lowerBetter = true,
                        goodColor = if (darkBg) KOiLColors.GoodNight else KOiLColors.GoodDay,
                        badColor = if (darkBg) KOiLColors.AttentionNight else KOiLColors.AttentionDay,
                    )
                    // Paid unit price (paid amount / volume) and station unit price (list / payable unit price) both keep two decimals
                    // (actualPrice / stationPrice live at the card's top level and are shared with the detail area)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = NumberFormat.fixedAtHundredth(record.oilConsumption),
                            // Size 33sp — the number's ink height matches the right column's two lines (line height stays 31sp so the card does not grow)
                            fontSize = KOiLType.Hero,
                            lineHeight = KOiLLineHeight.LineThirtyOne,
                            fontWeight = FontWeight.ExtraBold,
                            // On anomalies the number itself is coloured (high orange / low amber); normal uses body colour
                            color = if (isAbnormal) accentColor else MiuixTheme.colorScheme.onBackground,
                            maxLines = 1,
                            softWrap = false,
                        )
                        // Per the user's request there is no anomaly dot to the right of the number (anomalies are expressed by the left bar + number colour)
                        Spacer(Modifier.width(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "L/100km",
                                fontSize = KOiLType.Caption,
                                lineHeight = KOiLLineHeight.LineThirteen,
                                color = MiuixTheme.colorScheme.onBackgroundVariant,
                            )
                            if (record.shortInterval) {
                                // Short closed interval: a single record distorts badly, marked "short-trip reference" (still counted in the totals)
                                Pill(text = stringResource(R.string.koil_rec_short_interval_tag), neutral = true)
                            }
                            if (delta != null) {
                                Text(
                                    text = delta.text,
                                    fontSize = KOiLType.BodySmall,
                                    lineHeight = KOiLLineHeight.LineSixteen,
                                    fontWeight = FontWeight.Bold,
                                    color = delta.color,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            } else if (prevRecord == null) {
                                // ③ Only "there really is no previous record" is called a first record;
                                // with one present but no valid fuel economy (short trip excluded / mileage anomaly) it stays blank — that card has its own hint row
                                Text(
                                    text = stringResource(R.string.koil_rec_first_tag),
                                    fontSize = KOiLType.BodySmall,
                                    lineHeight = KOiLLineHeight.LineSixteen,
                                    fontWeight = FontWeight.Medium,
                                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Column(
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            // 6. Swapped: station unit price 10sp grey on top, paid unit price 12sp white below (small over large, grey over white)
                            // The station price is the province's published price (province + grade + window), so it carries the
                            // province this fill happened in; the paid price below is the station's own and stays unprefixed.
                            // Older rows and fills entered without a province are null, and then the line falls back to the plain form.
                            val stationValue = stationPrice?.let { NumberFormat.fixedAtHundredth(it) } ?: NumberFormat.PLACEHOLDER
                            val fillProvince = r.province?.takeIf { it.isNotBlank() }
                            Text(
                                text = if (fillProvince != null) {
                                    stringResource(
                                        R.string.koil_rec_unit_price_station_province,
                                        provinceLabel(fillProvince),
                                        stationValue,
                                    )
                                } else {
                                    stringResource(R.string.koil_rec_unit_price_station, stationValue)
                                },
                                fontSize = KOiLType.Caption,
                                lineHeight = KOiLLineHeight.LineThirteen,
                                color = MiuixTheme.colorScheme.onBackgroundVariant,
                                maxLines = 1,
                                softWrap = false,
                                // The province prefix widened this line; at a large system font scale it can outgrow the row,
                                // and clipping would cut the price mid-digit, so degrade to an ellipsis instead.
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(
                                    R.string.koil_rec_unit_price_actual,
                                    actualPrice?.let { NumberFormat.fixedAtHundredth(it) } ?: NumberFormat.PLACEHOLDER,
                                ),
                                fontSize = KOiLType.BodySmall,
                                lineHeight = KOiLLineHeight.LineSixteen,
                                color = MiuixTheme.colorScheme.onBackground,
                                maxLines = 1,
                                softWrap = false,
                                // Same degradation as the station line above: clip would cut the price mid-digit.
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                } else if (isInitial) {
                    // Initial Record dashed hint (aligned with the web)
                    Spacer(Modifier.height(9.dp))
                    HintLine(stringResource(R.string.koil_rec_first_record))
                } else if (record.distanceAnomaly && record.oilConsumption == null) {
                    // Full tank but a non-positive interval distance (same point / rolled back) — wrong data, said outright rather than silently vanishing
                    Spacer(Modifier.height(9.dp))
                    HintLine(stringResource(R.string.koil_rec_distance_anomaly))
                } else if (record.consumptionStatus == ConsumptionStatus.PENDING && record.pendingOil != null) {
                    // Two kinds of PENDING are stated apart: half tank (not filled up) and same-point fuelling (filled up but the interval distance is 0, not closed,
                    // the anchor does not move). Four texts = two kinds × whether a later full tank absorbed it; when the merged segment is a short trip, one more line
                    // marks it "short-trip reference" — that number is already marked on the full-tank card, and not marking it here would make it look trustworthy.
                    Spacer(Modifier.height(9.dp))
                    val settledDate = record.settledByDate
                    val settledValue = record.settledConsumption
                    val settledShort = record.settledShortInterval
                    val samePoint = r.isFullTank
                    val text = if (settledDate != null && settledValue != null) {
                        stringResource(
                            when {
                                samePoint && settledShort -> R.string.koil_rec_same_point_merged_short
                                samePoint -> R.string.koil_rec_same_point_merged
                                settledShort -> R.string.koil_rec_pending_merged_short
                                else -> R.string.koil_rec_pending_merged
                            },
                            settledDate.takeLast(5),
                            NumberFormat.measure(settledValue),
                        )
                    } else if (samePoint) {
                        // Same-point fuelling still not absorbed: the accumulation is likewise kept, waiting for the next full tank with a normal distance to settle it in one go
                        stringResource(
                            R.string.koil_rec_same_point_settle,
                            record.pendingCount,
                            NumberFormat.fixedAtHundredth(record.pendingOil),
                            NumberFormat.fixedAtHundredth(record.pendingActual ?: 0.0),
                        )
                    } else {
                        // Still awaiting settlement: show the accumulation since the anchor (no km —
                        // the interval's final distance is only known at settlement, and showing it early confuses it with the settled interval)
                        stringResource(
                            R.string.koil_rec_pending_settle,
                            record.pendingCount,
                            NumberFormat.fixedAtHundredth(record.pendingOil),
                            NumberFormat.fixedAtHundredth(record.pendingActual ?: 0.0),
                        )
                    }
                    HintLine(text)
                } else if (record.consumptionStatus == ConsumptionStatus.NO_BASE) {
                    // No full-tank anchor: the first full tank = a baseline is established; half tank = no baseline yet (the last fill-up time is unknown, so no accumulation is shown)
                    Spacer(Modifier.height(9.dp))
                    if (r.isFullTank) {
                        HintLine(stringResource(R.string.koil_rec_base_set))
                    } else {
                        HintLine(stringResource(R.string.koil_rec_no_base))
                    }
                }

                // -- Tap to expand the detail — the fuel-economy comparison bar + the discount against the station unit price --
                // The default expandIn/expandOut are not used: they carry scaling, so on a glass card it "shrinks then grows",
                // and stacked with the Sink release bounce it feels sticky. A pure vertical expand + fade in is crisper.
                CapturedAnimatedVisibility(
                    visible = expanded,
                    enter = expandVertically(
                        animationSpec = tween(240, easing = FastOutSlowInEasing),
                        expandFrom = Alignment.Top,
                    ) + fadeIn(animationSpec = tween(120)),
                    // fadeOut lasts as long as shrinkVertically: a shorter fade would leave "content already transparent,
                    // the card still shrinking empty", which looks like the content vanished first.
                    exit = shrinkVertically(
                        animationSpec = tween(200, easing = FastOutSlowInEasing),
                        shrinkTowards = Alignment.Top,
                    ) + fadeOut(animationSpec = tween(200)),
                ) {
                    Column {
                        val darkBg = MiuixTheme.colorScheme.background.luminance() < 0.5f
                        val goodColor = if (darkBg) KOiLColors.GoodNight else KOiLColors.GoodDay
                        val badColor = if (darkBg) KOiLColors.AttentionNight else KOiLColors.AttentionDay
                        if (recentAvg != null && record.oilConsumption != null) {
                            Spacer(Modifier.height(10.dp))
                            val cur = record.oilConsumption
                            val avg = recentAvg
                            val maxV = maxOf(cur, avg)
                            val curColor = if (cur <= avg) goodColor else badColor
                            DetailBarRow(
                                label = stringResource(R.string.koil_rec_detail_this),
                                value = NumberFormat.fixedAtHundredth(cur),
                                valueColor = curColor,
                                fraction = (cur / maxV).toFloat().coerceIn(0.05f, 1f),
                                fillColor = curColor,
                            )
                            Spacer(Modifier.height(6.dp))
                            DetailBarRow(
                                label = stringResource(R.string.koil_rec_detail_avg, recentCount),
                                value = NumberFormat.fixedAtHundredth(avg),
                                valueColor = MiuixTheme.colorScheme.onBackgroundVariant,
                                fraction = (avg / maxV).toFloat().coerceIn(0.05f, 1f),
                                fillColor = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.35f),
                            )
                        }
                        // The discount: how far paid sits below the station (list) unit price × volume
                        val saved = stationSaved
                        if (saved != null && !NumberFormat.isZeroAtDisplay(saved)) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = if (saved > 0) {
                                    stringResource(R.string.koil_rec_detail_saved, NumberFormat.money(saved))
                                } else {
                                    stringResource(R.string.koil_rec_detail_over, NumberFormat.money(-saved))
                                },
                                fontSize = KOiLType.CaptionLarge,
                                fontWeight = FontWeight.Medium,
                                color = if (saved > 0) goodColor else badColor,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                // The bottom expand-affordance handle (a 28×4dp rounded bar) — always present: it says expandable when collapsed and collapsible when expanded
                if (hasDetail) {
                    Spacer(Modifier.height(9.dp))
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .width(28.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MiuixTheme.colorScheme.onBackground.copy(alpha = 0.15f)),
                    )
                }
            }
            }
        }
    }
}

/** A one-line comparison bar in the expanded detail (label + ratio bar + value) */
@Composable
internal fun DetailBarRow(
    label: String,
    value: String,
    valueColor: Color,
    fraction: Float,
    fillColor: Color,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            fontSize = KOiLType.CaptionLarge,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(64.dp),
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.10f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(3.dp))
                    .background(fillColor),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            fontSize = KOiLType.BodySmall,
            fontWeight = FontWeight.Bold,
            color = valueColor,
            textAlign = TextAlign.End,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(48.dp),
        )
    }
}

/** The unified hint row when there is no fuel-economy record (first / short trip / mileage anomaly) */
@Composable
internal fun HintLine(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.10f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("ℹ", fontSize = KOiLType.Body, color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.7f))
            Spacer(Modifier.width(6.dp))
            Text(
                text = text,
                fontSize = KOiLType.CaptionLarge,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
        }
    }
}

/**
 * The round action buttons popped on long-press (glass circle + icon + text label).
 *
 * They used to be big solid primary / danger circles with white text, reading like two plastic chips on a glass page. Now they go straight to the official
 * [GlassIconButton]: real backdrop sampling (the page list's content layer) for refraction, and material, edge, shadow,
 * the content alpha dimming and press overlay on press are all supplied by the framework, the same glass language as the top bar / back-to-top button.
 * The meaning (edit / delete) still lives in the icon and text colour rather than shouting through a solid block.
 *
 * With backdrop null (blur switch off / no RuntimeShader support) the official component falls back automatically to
 * fill + edge, visually consistent with the glass state minus refraction.
 */
@Composable
internal fun LongPressCircleAction(
    icon: ImageVector,
    label: String,
    color: Color,
    backdrop: Backdrop?,
    onClick: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        GlassIconButton(
            onClick = onClick,
            backdrop = backdrop,
            size = 54.dp,
        ) {
            Icon(icon, contentDescription = label, tint = color, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            fontSize = KOiLType.BodySmall,
            fontWeight = FontWeight.Medium,
            color = color,
        )
    }
}

internal fun RecordWithDerived.isLow(): Boolean = consumptionStatus == ConsumptionStatus.LOW

/** Month-over-month delta result (text + good/bad colour, rendered by colour, aligned with the web's green-up / orange-down semantics) */
internal data class DeltaText(val text: String, val color: Color)

/** Month-over-month delta text (aligned with the web: ↓0.26 (4.0%); integer mileage metrics digits=0 → ↓35 (5.7%), not 35.00) */
internal fun deltaText(
    cur: Double?,
    prev: Double?,
    lowerBetter: Boolean,
    goodColor: Color = KOiLColors.GoodDay,
    badColor: Color = KOiLColors.AttentionDay,
    digits: Int = 2,
): DeltaText? {
    if (cur == null || prev == null || prev <= 0) return null
    val diff = cur - prev
    val pct = diff / prev * 100
    val arrow = if (diff > 0) "↑" else "↓"
    val good = if (lowerBetter) diff < 0 else diff > 0
    val color = if (good) goodColor else badColor
    val fmt = if (digits <= 0) "%.0f" else "%.${digits}f"
    val diffTxt = if (digits <= 0) fmt.format(abs(diff)) else NumberFormat.measure(abs(diff))
    return DeltaText(
        // The arrow goes after the number
        text = "$diffTxt (${NumberFormat.pct(abs(pct))}%) $arrow",
        color = color,
    )
}

/**
 * The same capsule as the settings page's version badge — primary text + 12% primary base, 20dp corners.
 * The top row's days use 11sp (consistent with the old date) and the second row's two chips use 11sp so three items fit on one line.
 * It has contrast in both themes (a primary base does not blend into the card like surfaceVariant does and disappear).
 */
@Composable
internal fun Pill(
    text: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = KOiLType.CaptionLarge,
    // ② neutral = true: the neutral grey variant (8~10% body-colour base + secondary grey text), used to separate the grade capsule from the blue mileage capsule
    neutral: Boolean = false,
) {
    val darkBg = MiuixTheme.colorScheme.background.luminance() < 0.5f
    val bg = if (neutral) {
        MiuixTheme.colorScheme.onBackground.copy(alpha = if (darkBg) 0.10f else 0.08f)
    } else {
        KOiLColors.Primary.copy(alpha = 0.12f)
    }
    val fg = if (neutral) MiuixTheme.colorScheme.onBackgroundVariant else KOiLColors.Primary
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            fontSize = fontSize,
            fontWeight = FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun md(date: String): String {
    val parts = date.split("-")
    val month = parts.getOrNull(1)?.toIntOrNull()
    val day = parts.getOrNull(2)?.toIntOrNull()
    return if (parts.size == 3 && month != null && day != null)
        stringResource(R.string.koil_rec_md_date, month, day)
    else date
}
