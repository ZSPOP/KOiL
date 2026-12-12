package com.llpop.koil.data.oil

/**
 * The 31 provincial-level regions nationwide (excluding Hong Kong, Macao and Taiwan) — the fuel-price database, location, province picker and import validation share this one copy.
 *
 * The list is provided once by this constant (instead of HomeScreen / OverviewScreen / SettingsScreen / OilPriceDbSyncer
 * each writing its own copy — 4 literal lists). These strings are **part of the database primary key** (the province field),
 * and any spelling drift anywhere (e.g. an abbreviated region name) makes that province's prices impossible to find, leaves all four cells empty
 * and raises no error. A single constant reduces the drift surface to zero.
 */
object Provinces {

    val ALL: List<String> = listOf(
        "广东", "北京", "上海", "江苏", "浙江", "山东", "四川", "湖北", "湖南",
        "河南", "河北", "福建", "安徽", "江西", "辽宁", "陕西", "云南", "广西",
        "重庆", "天津", "山西", "贵州", "黑龙江", "吉林", "甘肃", "内蒙古",
        "新疆", "海南", "宁夏", "青海", "西藏",
    )

    private val SET = ALL.toSet()

    /** Whether it is a supported province short name (used by location / import validation) */
    fun isValid(name: String?): Boolean = name != null && name in SET
}
