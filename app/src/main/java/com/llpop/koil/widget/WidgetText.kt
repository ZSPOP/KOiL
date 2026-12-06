package com.llpop.koil.widget

import com.llpop.koil.domain.logic.NumberFormat
import java.util.Locale

/**
 * 小组件两处数字的兜底口径，抽出来以便单测。
 *
 * 规则只有一条：**没有数就返回 null，交给界面显示占位文案**，绝不渲染「¥0.00」——
 * 0 元和「这个月还没记」在桌面上看起来是一回事，但后者不该让人以为数据丢了。
 */

/** 本月实付合计：≤0（含历史脏数据）一律当没有 */
fun widgetTotalText(total: Double?): String? =
    total?.takeIf { it > 0.0 }?.let { "¥" + NumberFormat.moneyGrouped(it) }

/** 92# 参考价：价格库没灌到本省时为 null */
fun widgetPriceText(price: Double?): String? =
    price?.takeIf { it.isFinite() && it > 0.0 }
        ?.let { "92# ¥" + String.format(Locale.ROOT, "%.2f", it) }
