package com.llpop.koil.data.oil

import kotlin.math.abs

/**
 * Official stranded threshold: when an adjustment is below 50 CNY per tonne, the round is **left unchanged** (Measures for Petroleum Price Management; the unadjusted amount carries over or offsets the next round).
 *
 * This is a real rule, not a UI preference: 2 of 25 announced rounds were stranded this way (1998-01-06, 1998-10-15;
 * criterion: that round had `actual == 0`, i.e. the announcement really made no adjustment. Rounds whose magnitude was cut but not to zero (e.g. 1998-10-29, mechanism 440 / actual 345)
 * do not count as stranded — that is administrative price suppression).
 * The UI must call this case out separately, otherwise it shows "expected cut of about 0 CNY/tonne" or "expected rise of about 47 CNY/tonne"
 * and users assume an adjustment is coming when the announcement is effectively "no change".
 */
internal const val STRANDED_THRESHOLD_PER_TON = 50.0

/** Direction of the predicted magnitude (including stranded) */
internal enum class ForecastDirection {
    UP,
    DOWN,
    /** |magnitude| < [STRANDED_THRESHOLD_PER_TON]: the official rule makes no adjustment */
    STRANDED,
}

/**
 * Derives the direction from the magnitude (CNY/tonne, positive up, negative down).
 *
 * The boundary is "strictly less than": the official rule is "below 50 CNY per tonne no adjustment", so exactly 50 does adjust.
 * It is a pure function so it can be unit-tested — this decision used to live inside a Composable, and a revert to `forecast > 0`
 * would bring back "expected cut of about 0 CNY/tonne", with no test to catch the regression.
 */
internal fun forecastDirection(
    amountPerTon: Double,
    threshold: Double = STRANDED_THRESHOLD_PER_TON,
): ForecastDirection = when {
    abs(amountPerTon) < threshold -> ForecastDirection.STRANDED
    amountPerTon > 0 -> ForecastDirection.UP
    else -> ForecastDirection.DOWN
}

/**
 * The advice pill on the forecast card head. Kept apart from [ForecastDirection] because the rule is not "which way does the
 * number point" but "may this number make a claim about the next round".
 */
internal enum class ForecastAdvice {
    /** No number (estimate failed): no pill at all. */
    NONE,

    /** Mechanism source, |magnitude| < the 50 CNY/tonne stranded line: the round makes no adjustment. */
    STRANDED,

    FILL_EARLY,

    FILL_AFTER_DROP,

    /** Single-day source: a direction, never a conclusion about the round. */
    DIRECTION_ONLY,
}

/**
 * Which advice the card head may show, given the estimate's source and magnitude.
 *
 * The two sources are not the same quantity: the mechanism path compares this window's trading-day average against the previous
 * window's, while the single-day fallback compares today's quote against yesterday's close. Applying the 50 CNY/tonne stranded line
 * to a one-day move is meaningless — a rise of 8 CNY/tonne is a perfectly ordinary daily tick that says nothing about the round —
 * so the single-day source gets [ForecastAdvice.DIRECTION_ONLY] and the card shows no "fill up soon / fill up after the drop" claim.
 *
 * It also keeps the STRANDED branch mechanism-only on purpose: its card-head string reads "mechanism forecast: stranded", and a
 * single-day number rendered under that label would attribute a one-day tick to the window mechanism.
 */
internal fun forecastAdvice(
    sourceLabel: String?,
    amountPerTon: Double?,
    singleDaySource: String = SourceCodes.TENCENT,
    threshold: Double = STRANDED_THRESHOLD_PER_TON,
): ForecastAdvice {
    if (amountPerTon == null) return ForecastAdvice.NONE
    if (sourceLabel == singleDaySource) return ForecastAdvice.DIRECTION_ONLY
    return when (forecastDirection(amountPerTon, threshold)) {
        ForecastDirection.STRANDED -> ForecastAdvice.STRANDED
        ForecastDirection.UP -> ForecastAdvice.FILL_EARLY
        ForecastDirection.DOWN -> ForecastAdvice.FILL_AFTER_DROP
    }
}
