package com.llpop.koil.widget

import com.llpop.koil.domain.logic.NumberFormat
import java.util.Locale

/**
 * The fallback rules for the widget's two numbers, extracted so they can be unit-tested.
 *
 * There is one rule: **no number means null, and the UI shows placeholder copy**; "¥0.00" is never rendered --
 * zero yuan and "nothing recorded this month" look the same on the home screen, but the latter must not look like lost data.
 */

/** This month's actual amount: <= 0 (including historical dirty data) counts as absent */
fun widgetTotalText(total: Double?): String? =
    total?.takeIf { it > 0.0 }?.let { "¥" + NumberFormat.moneyGrouped(it) }

/** 92# reference price: null while the price database has no data for this province */
fun widgetPriceText(price: Double?): String? =
    price?.takeIf { it.isFinite() && it > 0.0 }
        ?.let { "92# ¥" + String.format(Locale.ROOT, "%.2f", it) }
