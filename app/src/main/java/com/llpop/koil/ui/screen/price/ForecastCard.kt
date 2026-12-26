package com.llpop.koil.ui.screen.price

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.llpop.koil.R
import com.llpop.koil.data.oil.CN_ZONE
import com.llpop.koil.data.oil.ForecastAdvice
import com.llpop.koil.data.oil.ForecastDirection
import com.llpop.koil.data.oil.SourceCodes
import com.llpop.koil.data.oil.forecastAdvice
import com.llpop.koil.data.oil.forecastDirection
import com.llpop.koil.ui.component.KOiLGlassCapsule
import com.llpop.koil.ui.component.KOiLHorizontalDivider
import com.llpop.koil.ui.component.KOiLSpace
import com.llpop.koil.ui.component.fontScaled
import com.llpop.koil.ui.component.icons.KOiLIcons
import com.llpop.koil.ui.screen.add.AddUiState
import com.llpop.koil.ui.theme.KOiLColors
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme
import com.llpop.koil.util.AppClock
import com.llpop.koil.util.TimeFormats
import java.time.Instant
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs

private val ForecastBottomTextStyle = TextStyle(
    platformStyle = PlatformTextStyle(includeFontPadding = false),
)

// The 10.5sp caveat and the 14sp status text have different line-box descents even with font padding removed.
// Lift the caveat slightly so its CJK glyph bottom shares the left bottom row's optical baseline.
private val ForecastCaveatOpticalLift = 1.dp
private val ForecastInlineTriangleWidth = 14.dp
private val ForecastInlineTriangleHeight = 12.dp

/**
 * Home price forecast card.
 *
 * The forecast states share one master grid: a wide hero value cell and two fixed information cells.
 * Orthogonal freshness warnings are rendered below the grid only when their own flags are set.
 */
@Composable
internal fun PriceForecastCard(uiState: AddUiState) {
    val accent = MiuixTheme.colorScheme.primary
    val cellBackground = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.055f)

    Column(
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 13.dp, bottom = 16.dp),
    ) {
        if (!uiState.showPriceAdjust) return@Column

        val forecast = uiState.forecastAmount
        val eiaSource = uiState.forecastSource != SourceCodes.TENCENT
        val direction = forecast?.let { forecastDirection(it) }
        val advice = forecastAdvice(uiState.forecastSource, forecast)
        val stranded = advice == ForecastAdvice.STRANDED
        val singleDay = advice == ForecastAdvice.DIRECTION_ONLY

        val suggestion = when (advice) {
            ForecastAdvice.NONE -> ""
            ForecastAdvice.STRANDED -> stringResource(R.string.koil_home_suggest_stranded)
            ForecastAdvice.FILL_EARLY -> stringResource(R.string.koil_home_suggest_early)
            ForecastAdvice.FILL_AFTER_DROP -> stringResource(R.string.koil_home_suggest_wait)
            ForecastAdvice.DIRECTION_ONLY -> stringResource(R.string.koil_home_suggest_reference)
        }

        val tone = when {
            stranded || forecast == null -> MiuixTheme.colorScheme.onBackgroundVariant
            forecast > 0.0 -> KOiLColors.PriceUp
            else -> KOiLColors.PriceDown
        }
        val pillTone = if (singleDay || stranded) {
            MiuixTheme.colorScheme.onBackgroundVariant
        } else {
            tone
        }

        ForecastHeader(
            suggestion = suggestion,
            suggestionColor = pillTone,
            accent = accent,
        )

        Spacer(Modifier.height(12.dp))
        KOiLHorizontalDivider()
        Spacer(Modifier.height(12.dp))

        if (forecast == null) {
            ForecastEmptyState(uiState)
            return@Column
        }

        val windowLabel = forecastWindowLabel(uiState.nextAdjustDate)
        val magnitudePerTon = abs(forecast).toInt().toString()
        val perLiter = if (!stranded && !singleDay) {
            uiState.perLiterEquivalent?.let { "%.2f".format(abs(it)) }
        } else {
            null
        }
        val heroValue = perLiter ?: magnitudePerTon
        val heroUnit = if (perLiter != null) {
            stringResource(R.string.koil_home_forecast_unit_liter)
        } else {
            stringResource(R.string.koil_home_forecast_unit_ton)
        }
        val heroAmount = heroValue
        val showDirectionArrow = !stranded
        val arrowPointsUp = forecast > 0.0
        val heroNote = when {
            stranded -> stringResource(R.string.koil_home_forecast_stranded_threshold)
            else -> null
        }
        val headline = when {
            stranded -> stringResource(R.string.koil_home_forecast_head_stranded)
            singleDay -> stringResource(R.string.koil_home_forecast_head_single)
            eiaSource && direction == ForecastDirection.UP ->
                stringResource(R.string.koil_home_forecast_head_up, magnitudePerTon)
            eiaSource && direction == ForecastDirection.DOWN ->
                stringResource(R.string.koil_home_forecast_head_down, magnitudePerTon)
            forecast > 0.0 ->
                stringResource(R.string.koil_home_forecast_head_up, magnitudePerTon)
            else ->
                stringResource(R.string.koil_home_forecast_head_down, magnitudePerTon)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(fontScaled(140.dp)),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ForecastMetricsGrid(
                uiState = uiState,
                singleDay = singleDay,
                nextDate = windowLabel.ifEmpty { null },
                tone = tone,
                cellBackground = cellBackground,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            )

            ForecastHeroCell(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                headline = headline,
                amount = heroAmount,
                unit = heroUnit,
                note = heroNote,
                tone = tone,
                showArrow = showDirectionArrow,
                arrowPointsUp = arrowPointsUp,
                cellBackground = cellBackground,
            )
        }

        val showStale = uiState.forecastStale && uiState.forecastStaleAt > 0L
        if (showStale || uiState.forecastFxStale) {
            Spacer(Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(cellBackground)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (showStale) {
                    ForecastWarningRow(
                        text = stringResource(
                            R.string.koil_home_forecast_stale,
                            TimeFormats.minute(
                                Instant.ofEpochMilli(uiState.forecastStaleAt),
                            ),
                        ),
                        showIcon = true,
                    )
                }
                if (uiState.forecastFxStale) {
                    ForecastWarningRow(
                        text = stringResource(R.string.koil_home_forecast_fx_stale),
                        showIcon = false,
                        indent = showStale,
                    )
                }
            }
        }
    }
}

@Composable
private fun ForecastHeader(
    suggestion: String,
    suggestionColor: androidx.compose.ui.graphics.Color,
    accent: androidx.compose.ui.graphics.Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = KOiLIcons.Timer,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.koil_home_forecast_title),
            fontSize = KOiLType.Title,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.weight(1f))
        if (suggestion.isNotEmpty()) {
            Spacer(Modifier.width(10.dp))
            KOiLGlassCapsule(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 11.dp,
                    vertical = 6.dp,
                ),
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
}

@Composable
private fun ForecastHeroCell(
    headline: String,
    amount: String,
    unit: String,
    note: String?,
    tone: androidx.compose.ui.graphics.Color,
    showArrow: Boolean,
    arrowPointsUp: Boolean,
    cellBackground: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(cellBackground)
            .padding(10.dp),
    ) {
        Text(
            text = headline,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = tone,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        if (note != null) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                ForecastAmountRow(amount, unit, tone, showArrow, arrowPointsUp)
                Spacer(Modifier.height(5.dp))
                Text(
                    text = note,
                    fontSize = 10.5.sp,
                    lineHeight = 14.sp,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                ForecastAmountRow(amount, unit, tone, showArrow, arrowPointsUp)
            }
        }

        ForecastBottomLineSlot {
            Text(
                text = stringResource(R.string.koil_home_forecast_caveat_inline),
                style = ForecastBottomTextStyle,
                fontSize = 10.5.sp,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.offset(y = -ForecastCaveatOpticalLift),
            )
        }
    }
}

@Composable
private fun ForecastAmountRow(
    amount: String,
    unit: String,
    tone: androidx.compose.ui.graphics.Color,
    showArrow: Boolean,
    arrowPointsUp: Boolean,
) {
    Row(verticalAlignment = Alignment.Bottom) {
        if (showArrow) {
            // The triangle base anchors to the numeral's visual midline: up occupies the upper half and down the lower half.
            val triangleAnchorOffset = if (arrowPointsUp) {
                -ForecastInlineTriangleHeight / 2
            } else {
                ForecastInlineTriangleHeight / 2
            }
            ForecastDirectionTriangle(
                pointsUp = arrowPointsUp,
                color = tone,
                modifier = Modifier
                    .align(Alignment.CenterVertically)
                    .offset(y = triangleAnchorOffset)
                    .size(
                        width = ForecastInlineTriangleWidth,
                        height = ForecastInlineTriangleHeight,
                    ),
            )
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = amount,
            fontSize = KOiLType.DisplayHero,
            lineHeight = KOiLLineHeight.LineSixtyTwo,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.8).sp,
            color = tone,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.alignByBaseline(),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = unit,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            maxLines = 1,
            modifier = Modifier.alignByBaseline(),
        )
    }
}

@Composable
private fun ForecastDirectionTriangle(
    pointsUp: Boolean,
    color: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val path = Path().apply {
            if (pointsUp) {
                moveTo(size.width / 2f, 0f)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
            } else {
                moveTo(0f, 0f)
                lineTo(size.width, 0f)
                lineTo(size.width / 2f, size.height)
            }
            close()
        }
        drawPath(path = path, color = color)
    }
}

/**
 * Why the card is showing the single-day source, as far as the EIA cell is concerned.
 *
 * The cell used to answer a yes/no question ("unavailable?"), which forced an empty round — EIA healthy, the round simply
 * younger than one publication cycle — into "unavailable". Those are different facts and the reader acts on them
 * differently, so they get separate wording.
 */
private enum class ForecastEiaState { OFF, WINDOW_EMPTY, UNAVAILABLE }

@Composable
private fun ForecastMetricsGrid(
    uiState: AddUiState,
    singleDay: Boolean,
    nextDate: String?,
    tone: androidx.compose.ui.graphics.Color,
    cellBackground: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    val primary = MiuixTheme.colorScheme.primary
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ForecastMetricCell(
                label = stringResource(R.string.koil_home_forecast_next_adjust_label),
                value = nextDate ?: "--",
                valueColor = tone,
                cellBackground = cellBackground,
                modifier = Modifier.weight(1f),
            )
            if (singleDay) {
                ForecastMetricCell(
                    label = stringResource(R.string.koil_home_forecast_source_label),
                    value = stringResource(R.string.koil_home_forecast_source_tencent),
                    smallValue = true,
                    cellBackground = cellBackground,
                    modifier = Modifier.weight(1f),
                )
            } else {
                ForecastMetricCell(
                    label = stringResource(R.string.koil_home_forecast_trading_days_label),
                    value = uiState.forecastSampleDays?.toString() ?: "--",
                    valueColor = if (uiState.forecastSampleDays != null) {
                        primary
                    } else {
                        MiuixTheme.colorScheme.onBackgroundVariant
                    },
                    valueFontWeight = FontWeight.Bold,
                    cellBackground = cellBackground,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ForecastMetricCell(
                label = stringResource(R.string.koil_home_forecast_data_date_label),
                // The single-day path is a live quote taken now, so its cut-off is today rather than unknown: printing
                // "--" next to a number that clearly has a value reads as a loading failure, not as "live".
                value = uiState.forecastDataDate?.takeLast(5)
                    ?: if (singleDay) AppClock.todayIn(CN_ZONE).toString().takeLast(5) else "--",
                cellBackground = cellBackground,
                modifier = Modifier.weight(1f),
            )
            if (singleDay) {
                // Three states, not two: EIA off is a choice, an empty round is a wait, a dead source is a fault
                val eiaState = when {
                    uiState.forecastWindowEmpty -> ForecastEiaState.WINDOW_EMPTY
                    uiState.forecastDegraded -> ForecastEiaState.UNAVAILABLE
                    else -> ForecastEiaState.OFF
                }
                ForecastMetricCell(
                    label = stringResource(R.string.koil_home_forecast_eia_status_label),
                    value = stringResource(
                        when (eiaState) {
                            ForecastEiaState.WINDOW_EMPTY -> R.string.koil_home_forecast_eia_window_empty
                            ForecastEiaState.UNAVAILABLE -> R.string.koil_home_forecast_eia_unavailable
                            ForecastEiaState.OFF -> R.string.koil_home_forecast_eia_off
                        },
                    ),
                    valueColor = if (eiaState == ForecastEiaState.OFF) {
                        MiuixTheme.colorScheme.onBackground
                    } else {
                        ForecastWarningColor()
                    },
                    smallValue = true,
                    cellBackground = cellBackground,
                    modifier = Modifier.weight(1f),
                )
            } else {
                ForecastMetricCell(
                    label = stringResource(R.string.koil_home_forecast_release_label),
                    value = uiState.forecastReleaseDate?.takeLast(5) ?: "--",
                    cellBackground = cellBackground,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ForecastMetricCell(
    label: String,
    value: String,
    cellBackground: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
    valueColor: androidx.compose.ui.graphics.Color = MiuixTheme.colorScheme.onBackground,
    valueFontWeight: FontWeight = FontWeight.SemiBold,
    smallValue: Boolean = false,
) {
    // The compact branch is CJK status text whose em box already reaches the optical bottom line.
    // The numeral drop is only for the larger date/number style; applying it to 14sp text lowers it relative to its neighbour.
    val valueOpticalDrop = if (smallValue) 0.dp else KOiLSpace.MetricValueOpticalDrop
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(cellBackground)
            .padding(10.dp),
    ) {
        ForecastLabel(label)
        Spacer(Modifier.weight(1f))
        ForecastBottomLineSlot {
            Text(
                text = value,
                style = ForecastBottomTextStyle,
                fontSize = if (smallValue) 14.sp else 17.sp,
                fontWeight = valueFontWeight,
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.offset(y = valueOpticalDrop),
            )
        }
    }
}

@Composable
private fun ForecastBottomLineSlot(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = fontScaled(20.dp)),
        contentAlignment = Alignment.BottomStart,
    ) {
        content()
    }
}

@Composable
private fun ForecastLabel(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        color = MiuixTheme.colorScheme.onBackgroundVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}


@Composable
private fun ForecastWarningRow(
    text: String,
    showIcon: Boolean,
    indent: Boolean = false,
) {
    Row(verticalAlignment = Alignment.Top) {
        when {
            showIcon -> Icon(
                imageVector = KOiLIcons.Schedule,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.size(12.dp),
            )
            indent -> Spacer(Modifier.width(16.dp))
        }
        if (showIcon || indent) Spacer(Modifier.width(4.dp))
        Text(
            text = text,
            fontSize = KOiLType.CaptionXLarge,
            lineHeight = 16.sp,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
        )
    }
}

@Composable
private fun ForecastEmptyState(uiState: AddUiState) {
    val title: String
    val copy: String
    when {
        uiState.forecastFxMissing -> {
            title = stringResource(R.string.koil_home_forecast_empty_fx_title)
            copy = stringResource(R.string.koil_home_forecast_empty_fx_copy)
        }
        uiState.forecastCollectingDays != null -> {
            title = stringResource(R.string.koil_home_forecast_empty_collecting_title)
            copy = stringResource(
                R.string.koil_home_forecast_sample,
                uiState.forecastCollectingDays,
            )
        }
        else -> {
            title = stringResource(R.string.koil_home_forecast_empty_fallback_title)
            copy = stringResource(R.string.koil_home_forecast_empty_fallback_copy)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 86.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.055f))
            .padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = title,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onBackground,
            maxLines = 1,
        )
        Spacer(Modifier.height(7.dp))
        Text(
            text = copy,
            fontSize = KOiLType.CaptionXLarge,
            lineHeight = 16.sp,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            maxLines = 2,
        )
    }
}

@Composable
private fun ForecastWarningColor() =
    if (LocalKOiLDarkTheme.current) KOiLColors.AttentionNight else KOiLColors.AttentionDay

private fun forecastWindowLabel(nextAdjustDate: String?): String =
    nextAdjustDate?.let { if (it.length >= 5) it.substring(5) else it } ?: ""
