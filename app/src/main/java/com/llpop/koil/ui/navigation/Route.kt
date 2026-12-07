package com.llpop.koil.ui.navigation

import top.yukonga.miuix.kmp.nav.core.NavKey

/**
 * 应用路由。Main 常驻栈底（三 tab 在它内部由 Pager 承载），
 * 二级页以 entry 压栈，转场与交互式侧滑返回交给导航层。
 */
sealed interface Route : NavKey {
    data object Main : Route

    /**
     * 某个月的油费明细。[monthKey] 固定为 `yyyy-MM`（与记录日期前 7 位同一口径）。
     *
     * 三个入口落到同一页：首页本月/上月油费栏、数据页月度索引行、每月 1 日的油费月报通知。
     */
    data class MonthDetail(val monthKey: String) : Route
    /** 油价库「诊断与同步」：来源明细 + 最近同步流水 + 测试/校验动作 */
    data object PriceDbDiagnostics : Route
    data object About : Route
    data object More : Route
}

/** 设置页右栏承载的二级页：宽屏双栏时压在右栏栈里，单栏时整页压栈。 */
val Route.isSettingsPaneRoute: Boolean
    get() = this is Route.PriceDbDiagnostics ||
        this is Route.About || this is Route.More
