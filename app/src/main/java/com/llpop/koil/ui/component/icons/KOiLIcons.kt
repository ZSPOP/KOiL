package com.llpop.koil.ui.component.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.Backup
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.CollapseList
import top.yukonga.miuix.kmp.icon.symbol.Calculator
import top.yukonga.miuix.kmp.icon.symbol.CurrencyConversion
import top.yukonga.miuix.kmp.icon.symbol.HandwritingCalculator
import top.yukonga.miuix.kmp.icon.symbol.PersonalIncomeTaxCalculator
import top.yukonga.miuix.kmp.icon.symbol.Data
import top.yukonga.miuix.kmp.icon.symbol.Date
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Download
import top.yukonga.miuix.kmp.icon.symbol.Edit
import top.yukonga.miuix.kmp.icon.symbol.Error1
import top.yukonga.miuix.kmp.icon.symbol.ExpandLess
import top.yukonga.miuix.kmp.icon.symbol.ExpandMore1
import top.yukonga.miuix.kmp.icon.symbol.Forward
import top.yukonga.miuix.kmp.icon.symbol.Hide
import top.yukonga.miuix.kmp.icon.symbol.Import
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.ListView
import top.yukonga.miuix.kmp.icon.symbol.Location
import top.yukonga.miuix.kmp.icon.symbol.MoveFile
import top.yukonga.miuix.kmp.icon.symbol.NextSetCircleBottom
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.PageUp
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.icon.symbol.Report
import top.yukonga.miuix.kmp.icon.symbol.Schedule
import top.yukonga.miuix.kmp.icon.symbol.Show
import top.yukonga.miuix.kmp.icon.symbol.SpeedConversion
import top.yukonga.miuix.kmp.icon.symbol.Timer
import top.yukonga.miuix.kmp.icon.symbol.UploadCloud
import top.yukonga.miuix.kmp.symbol.toImageVector

/**
 * 全 App 唯一的图标表：所有界面从这里取 [ImageVector]，不再直接从 miuix / Material 图标包里点。
 *
 * 官方图标一律 `MiuixIcons.Symbol.*.toImageVector()`，只在这里物化一次（`by lazy`），
 * 避免每个调用点在重组时重建路径。
 *
 * 业务图标优先取官方：应付 CurrencyConversion、实付/总实付 PersonalIncomeTaxCalculator、
 * 每公里成本 HandwritingCalculator、平均油价 Calculator、里程 SpeedConversion；
 * 只剩「油品规格」「油量」「水量」在 rc03 的 581 个 symbol 里确实没有对应（全库没有
 * water / drop / oil / fuel / pump / octane 任何一项），取 Material Icons 的成品路径数据内联
 * （Apache-2.0，24dp 网格）：油量用实心加油机、水量用实心水滴、油品规格用线稿油桶。
 */
object KOiLIcons {

    // —— 官方 symbol（24dp 网格，直接取自 miuix 0.9.5-rc03）——
    val Info: ImageVector by lazy { MiuixIcons.Symbol.Info.toImageVector() }
    val Warning: ImageVector by lazy { MiuixIcons.Symbol.Error1.toImageVector() }
    /** 异常上报：官方「盾牌 + 感叹号」Report，只给「发现问题的结果」（数据页异常卡）用。 */
    val Report: ImageVector by lazy { MiuixIcons.Symbol.Report.toImageVector() }
    val Refresh: ImageVector by lazy { MiuixIcons.Symbol.Refresh.toImageVector() }
    val Download: ImageVector by lazy { MiuixIcons.Symbol.Download.toImageVector() }
    val Forward: ImageVector by lazy { MiuixIcons.Symbol.Forward.toImageVector() }
    val Upload: ImageVector by lazy { MiuixIcons.Symbol.UploadCloud.toImageVector() }
    val Edit: ImageVector by lazy { MiuixIcons.Symbol.Edit.toImageVector() }
    val Delete: ImageVector by lazy { MiuixIcons.Symbol.Delete.toImageVector() }
    val Add: ImageVector by lazy { MiuixIcons.Symbol.Add.toImageVector() }
    val Check: ImageVector by lazy { MiuixIcons.Symbol.Ok.toImageVector() }
    val Location: ImageVector by lazy { MiuixIcons.Symbol.Location.toImageVector() }
    val Date: ImageVector by lazy { MiuixIcons.Symbol.Date.toImageVector() }
    val Schedule: ImageVector by lazy { MiuixIcons.Symbol.Schedule.toImageVector() }
    val Timer: ImageVector by lazy { MiuixIcons.Symbol.Timer.toImageVector() }
    val Data: ImageVector by lazy { MiuixIcons.Symbol.Data.toImageVector() }
    val Show: ImageVector by lazy { MiuixIcons.Symbol.Show.toImageVector() }
    val Hide: ImageVector by lazy { MiuixIcons.Symbol.Hide.toImageVector() }
    val ExpandLess: ImageVector by lazy { MiuixIcons.Symbol.ExpandLess.toImageVector() }
    val ExpandMore: ImageVector by lazy { MiuixIcons.Symbol.ExpandMore1.toImageVector() }
    val ChevronBack: ImageVector by lazy { MiuixIcons.Symbol.ChevronBackward.toImageVector() }
    val ChevronForward: ImageVector by lazy { MiuixIcons.Symbol.ChevronForward.toImageVector() }
    /**
     * 官方「下一个」NextSetCircleBottom：油价资料库「详细」用 —— 进入下一页的圆底单箭头。
     * 之前自绘过折线、也拿 CollapseList 旋转过，都不如直接用官方的这枚：
     * 它自带 16dp 网格的左右留白，和管理那枚 ⌄ 并排时线宽与占位都天然一致。
     */
    val NextSetCircleBottom: ImageVector by lazy { MiuixIcons.Symbol.NextSetCircleBottom.toImageVector() }

    /**
     * 官方列表 ListView（三圆点 + 三横线）：只给数据页「加油记录」卡左侧用 ——
     * 那张卡是下面月度索引这一组的表头，列表符号说明「下面是清单」，不带方向暗示。
     */
    val ListView: ImageVector by lazy { MiuixIcons.Symbol.ListView.toImageVector() }

    /** 官方单折线朝上折角 CollapseList：资料与同步「管理 / 收起」用；展开态朝上、收起态 180° 朝下。 */
    val CollapseList: ImageVector by lazy { MiuixIcons.Symbol.CollapseList.toImageVector() }

    /** 官方单折线朝上箭头 PageUp：数据页回顶用；下拉标记走 miuix 的 DropdownArrowEndAction。 */
    val PageUp: ImageVector by lazy { MiuixIcons.Symbol.PageUp.toImageVector() }
    val Import: ImageVector by lazy { MiuixIcons.Symbol.Import.toImageVector() }
    val Backup: ImageVector by lazy { MiuixIcons.Symbol.Backup.toImageVector() }
    val MoveFile: ImageVector by lazy { MiuixIcons.Symbol.MoveFile.toImageVector() }

    // —— 业务图标 ——
    /** 应付金额：官方「¥ 双圆叠」CurrencyConversion（应计算、未付款）。 */
    val Payable: ImageVector by lazy { MiuixIcons.Symbol.CurrencyConversion.toImageVector() }

    /** 实付 / 总实付：官方「单据 + ¥」PersonalIncomeTaxCalculator——与应付款的圆底 ¥ 区分开。 */
    val IncomeReceipt: ImageVector by lazy { MiuixIcons.Symbol.PersonalIncomeTaxCalculator.toImageVector() }

    /** 每公里成本：官方「笔 + π」HandwritingCalculator（算出来的单位成本）。 */
    val CostPerKm: ImageVector by lazy { MiuixIcons.Symbol.HandwritingCalculator.toImageVector() }

    /** 平均油价：官方「四则运算」Calculator（算出来的均价）。 */
    val AvgPrice: ImageVector by lazy { MiuixIcons.Symbol.Calculator.toImageVector() }

    /** 里程：总里程 / 补录里程，取官方仪表盘图标（原为自绘仪表弧 + 指针）。 */
    val Speed: ImageVector by lazy { MiuixIcons.Symbol.SpeedConversion.toImageVector() }

    /**
     * 油品规格（92/95/98）：线稿油桶（桶身外框 + 桶内一滴油，Material Icons `oil_barrel` outlined，
     * Apache-2.0）。miuix 581 个 symbol 里没有油桶 / 油品语汇，只能内联外部成品路径。
     */
    val OilBarrel: ImageVector by lazy { materialFilled("KOiL.OilBarrel", OIL_BARREL_PATH) }

    /**
     * 水量：实心水滴（Material Icons `water_drop`，Apache-2.0）。
     * miuix 581 个 symbol 里没有任何水滴 / 液体 / 油品类图标，只能借外部成品路径数据，
     * 路径内联在此，不引入 material-icons 依赖。
     */
    val WaterDrop: ImageVector by lazy { materialFilled("KOiL.WaterDrop", WATER_DROP_PATH) }

    /**
     * 油量 / 油站：实心加油机（Material Icons `local_gas_station`，Apache-2.0）——
     * 机身挖显示屏窗、右侧油枪与圆形把手（Ø）、软管回弯。
     */
    val FuelPump: ImageVector by lazy { materialFilled("KOiL.FuelPump", LOCAL_GAS_STATION_PATH) }

    /** 实心 nonzero 填充，与官方 `SpeedConversion` / `PersonalIncomeTaxCalculator` 等实心 symbol 观感一致。 */
    private fun materialFilled(name: String, pathData: String): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        addPath(pathData = addPathNodes(pathData), fill = SolidColor(Color.Black))
    }.build()

    // 路径数据来源：google/material-design-icons（Apache License 2.0）。
    private const val WATER_DROP_PATH = "M12,2c-5.33,4.55-8,8.48-8,11.8c0,4.98,3.8,8.2,8,8.2s8-3.22,8-8.2C20,10.48,17.33,6.55,12,2z M7.83,14c0.37,0,0.67,0.26,0.74,0.62c0.41,2.22,2.28,2.98,3.64,2.87c0.43-0.02,0.79,0.32,0.79,0.75c0,0.4-0.32,0.73-0.72,0.75c-2.13,0.13-4.62-1.09-5.19-4.12C7.01,14.42,7.37,14,7.83,14z"

    private const val LOCAL_GAS_STATION_PATH = "m19.77 7.23.01-.01-3.72-3.72L15 4.56l2.11 2.11c-.94.36-1.61 1.26-1.61 2.33 0 1.38 1.12 2.5 2.5 2.5.36 0 .69-.08 1-.21v7.21c0 .55-.45 1-1 1s-1-.45-1-1V14c0-1.1-.9-2-2-2h-1V5c0-1.1-.9-2-2-2H6c-1.1 0-2 .9-2 2v16h10v-7.5h1.5v5c0 1.38 1.12 2.5 2.5 2.5s2.5-1.12 2.5-2.5V9c0-.69-.28-1.32-.73-1.77zM12 10H6V5h6v5zm6 0c-.55 0-1-.45-1-1s.45-1 1-1 1 .45 1 1-.45 1-1 1z"

    /** 油桶线稿：桶身外框（内轮廓反向绕向，nonzero 下自然挖空）+ 桶内实心油滴。 */
    private const val OIL_BARREL_PATH = "M9,13.05C9,14.68,10.34,16,12,16s3-1.32,3-2.95c0-1.31-0.53-1.69-3-4.55C9.52,11.38,9,11.75,9,13.05z" +
        "M20,13c0.55,0,1-0.45,1-1s-0.45-1-1-1h-1V5h1c0.55,0,1-0.45,1-1s-0.45-1-1-1H4C3.45,3,3,3.45,3,4s0.45,1,1,1h1v6H4c-0.55,0-1,0.45-1,1s0.45,1,1,1h1v6H4c-0.55,0-1,0.45-1,1s0.45,1,1,1h16c0.55,0,1-0.45,1-1s-0.45-1-1-1h-1v-6H20z M17,19H7v-6c0.55,0,1-0.45,1-1s-0.45-1-1-1V5h10v6c-0.55,0-1,0.45-1,1s0.45,1,1,1V19z"

}
