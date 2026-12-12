package com.llpop.koil.data.oil

import kotlin.math.abs

/**
 * Official stranded threshold: when an adjustment is below 50 CNY per tonne, the round is **left unchanged** (Measures for Petroleum Price Management; the unadjusted amount carries over or offsets the next round).
 *
 * This is a real rule, not a UI preference: 2 of 25 announced rounds were stranded this way (2026-01-06, 2026-10-15;
 * criterion: that round had `actual == 0`, i.e. the announcement really made no adjustment. Rounds whose magnitude was cut but not to zero (e.g. 2026-10-29, mechanism 440 / actual 345)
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
