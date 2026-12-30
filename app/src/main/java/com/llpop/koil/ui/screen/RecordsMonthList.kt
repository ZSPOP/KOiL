package com.llpop.koil.ui.screen

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.llpop.koil.R
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.domain.logic.RecordWithDerived
import com.llpop.koil.ui.theme.KOiLColors
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Next
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.squircle.rememberSquircleShape
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.component.CardCornerRadius
import com.llpop.koil.ui.component.CardSegment
import com.llpop.koil.ui.component.rememberGlassActive
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import com.llpop.koil.ui.component.icons.KOiLIcons
import com.llpop.koil.ui.component.KOiLSpace



@Composable
internal fun monthTitle(monthKey: String): String {
    val parts = monthKey.split("-")
    val year = parts.getOrNull(0)?.toIntOrNull()
    val month = parts.getOrNull(1)?.toIntOrNull()
    return if (parts.size == 2 && year != null && month != null)
        stringResource(R.string.koil_rec_month_title, year, month)
    else monthKey
}

@Composable
internal fun yearTitle(yearKey: String): String {
    val year = yearKey.toIntOrNull()
    return if (year != null) stringResource(R.string.koil_rec_year_title, year) else yearKey
}

/** Year summary: "N months recorded". The month count is by distinct yyyy-MM, matching the number of month rows in the group. */
@Composable
internal fun yearMonthsText(months: Int): String =
    pluralStringResource(R.plurals.koil_rec_year_months, months, months)

/**
 * In the expanded state the month row writes only "Dec": the year is already given by the parent row, and writing "1998-12" again
 * states the same year twice. The collapsed state shows no month rows, so no year basis is kept here; the month detail page's full-month title still goes through [monthTitle].
 */
@Composable
internal fun monthLabel(monthKey: String): String {
    val month = monthKey.split("-").getOrNull(1)?.toIntOrNull()
    return if (month != null) stringResource(R.string.koil_rec_month_label, month) else monthKey
}

/**
 * Year group: the whole group is **one card**.
 *
 * Collapsed it is only the parent row, an independent year card in the list; expanded the parent row lifts one tier
 * (`surfaceContainerHigh`) and a set of embedded month rows follows, with the card base showing between them, reading as "this card holds
 * the index of these months". Tapping the parent row collapses / expands; tapping a child row opens that month's detail (the child consumes the tap itself).
 *
 * Hierarchy is expressed by lightness, not by an edge: in the light and dark sets the roles of `surface` / `surfaceContainer` swap —
 * the dark container is `surfaceContainer` (#242424) and the embedded rows fall to `surface` (#000); the light container is
 * `surface` (#F7F7F7) and the embedded rows go back to `surfaceContainer` (#FFF). The parent row is `surfaceContainerHigh` (#333 / #EBEBEB) in both, so it brightens in dark
 * and darkens in light when expanded.
 */
@Composable
internal fun YearGroupCard(
    yearKey: String,
    totalDistanceKm: Double,
    totalAmount: Double,
    expanded: Boolean,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit,
    monthRows: @Composable ColumnScope.() -> Unit = {},
) {
    // The chevron rotates with the expanded state: down when expanded, right when collapsed, the same directional language as the month row's ›
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        label = "yearChevron",
    )
    val scheme = MiuixTheme.colorScheme
    val isDark = scheme.surfaceContainer.luminance() < 0.5f
    // Collapsed, both sets use surfaceContainer (an ordinary card); in light, expanding means the container falls back to surface,
    // otherwise the embedded rows (surfaceContainer white) and the container (white) blur together and the 10dp gap between rows disappears.
    val groupColor = if (expanded && !isDark) scheme.surface else scheme.surfaceContainer
    // The parent row only rounds the top two corners: the bottom must butt against the embedded row group below, and only the card's same 20dp outline leaves no gap.
    val headerShape = rememberSquircleShape(
        remember { GlassShape(CardCornerRadius, CardCornerRadius, 0.dp, 0.dp) },
    )
    // The parent row takes clicks itself (no ripple, no sink), so it needs its own interactionSource
    val headerInteraction = remember { MutableInteractionSource() }
    CardSegment(
        isFirst = true,
        isLast = true,
        modifier = modifier,
        color = groupColor,
        glass = true,
        // The year level gives no press feedback: it is only a grouping scale, and a sinking row would read as "a tappable entry"
        // and be confused with the genuinely tappable month rows below. Taps still work, just without a ripple or sink.
        pressFeedbackType = PressFeedbackType.None,
        onClick = null,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // The same height as the "anomaly fuel records" card right above (measured 68dp): the two cards sit next to each other in the list,
                // and mismatched heights read as two different row specs. The whole-card height does not jump on expand / collapse.
                .heightIn(min = 68.dp)
                .then(
                    if (expanded) {
                        Modifier.clip(headerShape).background(scheme.surfaceContainerHigh)
                    } else {
                        Modifier
                    }
                )
                .clickable(
                    interactionSource = headerInteraction,
                    indication = null,
                    onClick = onToggle,
                )
                .padding(horizontal = KOiLSpace.CardInset),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The list icon (the official ListView: three dots + three lines) is bare with no base block: a rounded rectangle would read as
            // "another entry point". Its colour follows the title / number on the right at the onBackground tier, no longer primary —
            // there is no other accent in this year row, and a blue icon would jump out as a second focal point.
            Icon(
                imageVector = KOiLIcons.ListView,
                contentDescription = null,
                tint = scheme.onBackground,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = yearTitle(yearKey),
                fontSize = KOiLType.Title,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                maxLines = 1,
            )
            // The summary shares the year's line: splitting it into two would make the parent row taller than the month rows below,
            // and the information it carries only fills one line.
            // Basis: year · total distance that year · total paid that year, the three joined into one sentence by "·",
            // with numbers at the same size and colour as the month row's "N records · ¥ … · xxL" below (14sp Bold + onBackground).
            Spacer(Modifier.width(6.dp))
            Text(
                text = "·",
                fontSize = KOiLType.BodyLarge,
                fontWeight = FontWeight.Bold,
                color = scheme.onBackground,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = NumberFormat.grouped(totalDistanceKm) + " km",
                fontSize = KOiLType.BodyLarge,
                fontWeight = FontWeight.Bold,
                color = scheme.onBackground,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "·",
                fontSize = KOiLType.BodyLarge,
                fontWeight = FontWeight.Bold,
                color = scheme.onBackground,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "¥" + NumberFormat.moneyGrouped(totalAmount),
                fontSize = KOiLType.BodyLarge,
                fontWeight = FontWeight.Bold,
                color = scheme.onBackground,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.weight(1f))
            RowChevron(rotation = rotation)
        }
        if (expanded) {
            // Only 10dp at the top is given: each row brings its own 10dp bottom padding, and the last row's serves as the card's bottom padding;
            // a Column bottom padding on top would make 20dp and the card bottom twice the row gap.
            Column(Modifier.padding(top = 10.dp)) { monthRows() }
        }
    }
}

/** ④ Monthly summary: "N records · ¥X total · YL" (the amount and volume are the month's totals) */
@Composable
internal fun monthSummaryText(records: List<RecordWithDerived>): String {
    var totalAmount = 0.0
    var totalOil = 0.0
    for (rr in records) {
        totalAmount += rr.record.actualAmount
        totalOil += rr.record.oilAmount
    }
    return pluralStringResource(
        R.plurals.koil_rec_month_summary,
        records.size,
        records.size,
        NumberFormat.moneyGrouped(totalAmount),
        NumberFormat.fixedAtHundredth(totalOil),
    )
}

/**
 * The row-end "›": **copied wholesale** from the settings page's `ArrowPreference.Defaults` implementation —
 * `Symbol.Next` + `SymbolWeights.Light` + `Image(painter=rememberSymbolPainter(...))`
 * + `size(10,16).wrapContentSize(Center).size(12,32)` + `onSurfaceVariantActions` colouring.
 *
 * The only change is writing `defaultSize` explicitly as 24.dp (the official passes 0f to use the library default): it only affects the painter's intrinsic size,
 * the layout size is decided by the 12×32 layer, so the drawing result is unchanged; it merely avoids a negative inset computed in the draw phase when the intrinsic size is 0
 * The official 0f falls through to exactly this default value; an explicit 24dp draws the glyph at half size (measured 12×24px,
 * exactly half of the settings page's 26×48px — that is the real reason the previous versions "looked the same").
 * Passing 0f again crashes with a negative inset when the intrinsic size is 0 (`Width and height must be greater than or equal to zero`).
 */
@Composable
private fun RowChevron(rotation: Float = 0f) {
    Image(
        painter = rememberSymbolPainter(
            symbol = MiuixIcons.Symbol.Next,
            weight = SymbolWeights.Light,
            defaultSize = 24.dp,
        ),
        contentDescription = null,
        colorFilter = ColorFilter.tint(MiuixTheme.colorScheme.onSurfaceVariantActions),
        modifier = Modifier
            .size(width = 10.dp, height = 16.dp)
            // The third argument, unbounded, must be true — the official bytecode is wrapContentSize(Alignment.Center, unbounded = true).
            // With the default false the child only gets the outer 10×16 constraints and the symbol is squeezed to 3.4×6.9dp (12×24px),
            // two times smaller than the settings page's 7.4×13.7dp (26×48px) — the real root cause of "changing it made no difference" in earlier versions.
            .wrapContentSize(Alignment.Center, unbounded = true)
            .size(width = 12.dp, height = 32.dp)
            .rotate(rotation),
    )
}

/**
 * The monthly index row: one row per month, "N records · ¥xxx total · xxL" on the right, tapping the row opens that month's detail.
 *
 * It is a row **inside** the year group card: inset 10dp left and right, one step smaller corner radius (16dp), one step darker base than the card
 * (dark takes the 0.85 point between surface and surfaceContainer, #1F1F1F — pure black reads as a hole,
 * losing "a row inside a card"), with 10dp of the card base showing between rows — so "parent row + several month rows" reads as one card rather than several side by side.
 *
 * The data page no longer lays per-record cards — per-record content is in [MonthDetailScreen]; only the index remains here,
 * and a year holds at most 12 rows.
 */
@Composable
internal fun MonthIndexRow(
    monthKey: String,
    summary: String?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val isDark = scheme.surfaceContainer.luminance() < 0.5f
    // Dark: back to the first version's basis, the 0.85 point between surface and surfaceContainer (#1F1F1F),
    // still going through the glass section — the first version's month rows were glass cards, and rows and the container were separated by glass gauze and edge.
    // Light: the 0.85 point lands on #FEFEFE, only 7 levels from the white card base (#F7F7F7), so the block reads as one white sheet.
    // Pressing a solid face 3.5% toward onSurface (#EEEEEE) is enough (brighter than the parent row, one step darker than the card base, and the 10dp gaps stay visible).
    // Glass faces do not take this color (a self-painted solid would cover the sampling result, i.e. no effect), so glassTint instead lays
    // 5.5% onSurface over the glass (about #F0F0F0 on a white card): blur and edge remain and depth still reads.
    val glassActive = rememberGlassActive()
    val rowColor = if (isDark) {
        lerp(scheme.surface, scheme.surfaceContainer, 0.85f)
    } else {
        lerp(scheme.surface, scheme.onSurface, 0.035f)
    }
    CardSegment(
        isFirst = true,
        isLast = true,
        modifier = modifier,
        color = rowColor,
        cornerRadius = 16.dp,
        outerHorizontalPadding = 10.dp,
        // Glass is only enabled when it really applies: with blur off (or no RuntimeShader support) CardSegment falls back to
        // the surfaceContainer white base, swallowing the darkened grey above, so the switch and the palette must share one test.
        glass = glassActive,
        glassTint = if (!isDark && glassActive) scheme.onSurface.copy(alpha = 0.055f) else null,
        // The month row is a real entry point: press feedback stays, in the same form as home cards (tilt, not a whole-row sink)
        pressFeedbackType = PressFeedbackType.Tilt,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = monthLabel(monthKey),
                fontSize = KOiLType.Title,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
            )
            Spacer(Modifier.weight(1f))
            if (summary != null) {
                Text(
                    text = summary,
                    // The same as the "N anomaly fuel records" line above: BodyLarge(14sp) + Bold + onBackground,
                    // where 12sp Medium grey previously read as a footnote rather than body text on the same screen.
                    fontSize = KOiLType.BodyLarge,
                    fontWeight = FontWeight.Bold,
                    color = scheme.onBackground,
                    maxLines = 1,
                    softWrap = false,
                )
                // 8dp: the "L" ending the summary was almost touching the chevron and read as joined
                Spacer(Modifier.width(8.dp))
            }
            RowChevron()
        }
    }
}




/** Builds the map of the previous record in chronological order (basis in [com.llpop.koil.domain.logic.buildPrevRecordMap]) */
internal fun buildPrevMap(records: List<RecordWithDerived>): Map<Long, RecordWithDerived> =
    com.llpop.koil.domain.logic.buildPrevRecordMap(records)

/** Fuelling history empty state: guidance when there are no records */
@Composable
internal fun EmptyHistoryBox(onAddClick: (() -> Unit)? = null) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = KOiLIcons.WaterDrop,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.4f),
                modifier = Modifier.size(36.dp),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.koil_rec_empty_title),
                fontSize = KOiLType.Subtitle,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            // Empty-state guidance — one tap to the entry page (shown only when the host passes a navigation callback)
            if (onAddClick != null) {
                Spacer(Modifier.height(16.dp))
                // Low-saturation primary base + primary text: a solid high-saturation block would blur into one piece under a glass overlay,
                // and the empty state is only a guide, not something that should grab visual weight
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(KOiLColors.Primary.copy(alpha = 0.12f))
                        .clickable(onClick = onAddClick)
                        .padding(horizontal = 22.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.koil_rec_empty_action),
                        fontSize = KOiLType.Body,
                        fontWeight = FontWeight.SemiBold,
                        color = KOiLColors.Primary,
                    )
                }
            }
        }
    }
}
