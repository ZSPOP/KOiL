package com.llpop.koil.ui.component.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.Backup
import top.yukonga.miuix.kmp.icon.symbol.BackupData
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.CollapseList
import top.yukonga.miuix.kmp.icon.symbol.Calculator
import top.yukonga.miuix.kmp.icon.symbol.Camera1
import top.yukonga.miuix.kmp.icon.symbol.Copy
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
import top.yukonga.miuix.kmp.icon.symbol.Flashlight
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
import top.yukonga.miuix.kmp.icon.symbol.Photos
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.icon.symbol.Report
import top.yukonga.miuix.kmp.icon.symbol.Scan
import top.yukonga.miuix.kmp.icon.symbol.Schedule
import top.yukonga.miuix.kmp.icon.symbol.Show
import top.yukonga.miuix.kmp.icon.symbol.SpeedConversion
import top.yukonga.miuix.kmp.icon.symbol.Timer
import top.yukonga.miuix.kmp.icon.symbol.UploadCloud
import top.yukonga.miuix.kmp.symbol.toImageVector

/**
 * The app's only icon table: every screen takes its [ImageVector] from here and no longer taps the miuix / Material icon packs directly.
 *
 * Official icons always go through `MiuixIcons.Symbol.*.toImageVector()`, materialized once only (`by lazy`),
 * so no call site rebuilds the path on recomposition.
 *
 * Business icons prefer the official ones: amount due CurrencyConversion, paid / total paid PersonalIncomeTaxCalculator,
 * cost per kilometre HandwritingCalculator, average oil price Calculator, mileage SpeedConversion;
 * only "grade", "fuel volume" and "water volume" truly have no counterpart among rc03's 581 symbols (the whole
 * library has none of water / drop / oil / fuel / pump / octane), so finished Material Icons path data is inlined
 * (Apache-2.0, 24dp grid): a filled dispenser for fuel, a filled droplet for water and an outlined barrel for grade.
 */
object KOiLIcons {

    // ---- Official symbols (24dp grid, taken straight from miuix 0.9.5-rc03) ----
    val Info: ImageVector by lazy { MiuixIcons.Symbol.Info.toImageVector() }
    val Warning: ImageVector by lazy { MiuixIcons.Symbol.Error1.toImageVector() }
    /** Incident report: the official shield-with-exclamation Report, used only for "a problem was found" results (the data page's anomaly card). */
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
     * The official "next" NextSetCircleBottom: used by the oil-price library's "details" — a single arrow in a circle to the next page.
     * A hand-drawn polyline and a rotated CollapseList were both tried before and neither beat this official one:
     * it carries its own 16dp side padding, so the stroke weight and footprint match the management chevron naturally when side by side.
     */
    val NextSetCircleBottom: ImageVector by lazy { MiuixIcons.Symbol.NextSetCircleBottom.toImageVector() }

    /**
     * The official ListView (three dots + three lines): used only at the left of the data page's "fuelling records" card —
     * that card heads the monthly index group below, and a list glyph says "a list follows" without implying a direction.
     */
    val ListView: ImageVector by lazy { MiuixIcons.Symbol.ListView.toImageVector() }

    /** The official single-chevron CollapseList: used by "manage / collapse" in data and sync; up when expanded, 180° down when collapsed. */
    val CollapseList: ImageVector by lazy { MiuixIcons.Symbol.CollapseList.toImageVector() }

    /** The official upward chevron PageUp: used to return to the top on the data page; the dropdown marker goes through miuix's DropdownArrowEndAction. */
    val PageUp: ImageVector by lazy { MiuixIcons.Symbol.PageUp.toImageVector() }
    val Import: ImageVector by lazy { MiuixIcons.Symbol.Import.toImageVector() }
    val Scan: ImageVector by lazy { MiuixIcons.Symbol.Scan.toImageVector() }
    val Camera: ImageVector by lazy { MiuixIcons.Symbol.Camera1.toImageVector() }
    val Close: ImageVector by lazy { MiuixIcons.Symbol.Close1.toImageVector() }
    val Photos: ImageVector by lazy { MiuixIcons.Symbol.Photos.toImageVector() }
    val Flashlight: ImageVector by lazy { MiuixIcons.Symbol.Flashlight.toImageVector() }
    val Backup: ImageVector by lazy { MiuixIcons.Symbol.Backup.toImageVector() }
    val BackupData: ImageVector by lazy { MiuixIcons.Symbol.BackupData.toImageVector() }
    val MoveFile: ImageVector by lazy { MiuixIcons.Symbol.MoveFile.toImageVector() }

    // ---- Business icons ----
    /** Amount due: the official double-circle ¥ CurrencyConversion (calculated, unpaid). */
    val Payable: ImageVector by lazy { MiuixIcons.Symbol.CurrencyConversion.toImageVector() }

    /** Paid / total paid: the official receipt-plus-¥ PersonalIncomeTaxCalculator — kept apart from the round ¥ for amount due. */
    val IncomeReceipt: ImageVector by lazy { MiuixIcons.Symbol.PersonalIncomeTaxCalculator.toImageVector() }

    /** Cost per kilometre: the official pen-plus-π HandwritingCalculator (the computed unit cost). */
    val CostPerKm: ImageVector by lazy { MiuixIcons.Symbol.HandwritingCalculator.toImageVector() }

    /** Average oil price: the official arithmetic Calculator (the computed average). */
    val AvgPrice: ImageVector by lazy { MiuixIcons.Symbol.Calculator.toImageVector() }

    /** Mileage: total or back-entered mileage, using the official gauge icon (previously a hand-drawn arc + needle). */
    val Speed: ImageVector by lazy { MiuixIcons.Symbol.SpeedConversion.toImageVector() }

    /**
     * Grade (92/95/98): an outlined barrel (frame outline + a drop of oil inside, Material Icons `oil_barrel` outlined,
     * Apache-2.0). None of miuix's 581 symbols speaks of barrels or grades, so external finished path data is inlined.
     */
    val OilBarrel: ImageVector by lazy { materialFilled("KOiL.OilBarrel", OIL_BARREL_PATH) }

    /**
     * Water volume: a filled droplet (Material Icons `water_drop`, Apache-2.0).
     * None of miuix's 581 symbols has any droplet / liquid / fuel glyph, so external finished path data is borrowed and
     * inlined here rather than pulling in the material-icons dependency.
     */
    val WaterDrop: ImageVector by lazy { materialFilled("KOiL.WaterDrop", WATER_DROP_PATH) }

    /**
     * Fuel volume / station: a filled dispenser (Material Icons `local_gas_station`, Apache-2.0) —
     * screen window punched out of the body, nozzle and round handle (Ø) on the right, hose bent back.
     */
    val FuelPump: ImageVector by lazy { materialFilled("KOiL.FuelPump", LOCAL_GAS_STATION_PATH) }

    /** Copy the computed payable amount into the paid field. */
    val CopyPayable: ImageVector by lazy { MiuixIcons.Symbol.Copy.toImageVector() }

    /** Solid nonzero fill, matching the look of official solid symbols such as `SpeedConversion` / `PersonalIncomeTaxCalculator`. */
    private fun materialFilled(name: String, pathData: String): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        addPath(pathData = addPathNodes(pathData), fill = SolidColor(Color.Black))
    }.build()

    // Path data source: google/material-design-icons (Apache License 2.0).
    private const val WATER_DROP_PATH = "M12,2c-5.33,4.55-8,8.48-8,11.8c0,4.98,3.8,8.2,8,8.2s8-3.22,8-8.2C20,10.48,17.33,6.55,12,2z M7.83,14c0.37,0,0.67,0.26,0.74,0.62c0.41,2.22,2.28,2.98,3.64,2.87c0.43-0.02,0.79,0.32,0.79,0.75c0,0.4-0.32,0.73-0.72,0.75c-2.13,0.13-4.62-1.09-5.19-4.12C7.01,14.42,7.37,14,7.83,14z"

    private const val LOCAL_GAS_STATION_PATH = "m19.77 7.23.01-.01-3.72-3.72L15 4.56l2.11 2.11c-.94.36-1.61 1.26-1.61 2.33 0 1.38 1.12 2.5 2.5 2.5.36 0 .69-.08 1-.21v7.21c0 .55-.45 1-1 1s-1-.45-1-1V14c0-1.1-.9-2-2-2h-1V5c0-1.1-.9-2-2-2H6c-1.1 0-2 .9-2 2v16h10v-7.5h1.5v5c0 1.38 1.12 2.5 2.5 2.5s2.5-1.12 2.5-2.5V9c0-.69-.28-1.32-.73-1.77zM12 10H6V5h6v5zm6 0c-.55 0-1-.45-1-1s.45-1 1-1 1 .45 1 1-.45 1-1 1z"

    /** Outlined barrel: frame outline (inner contour wound the other way so nonzero punches it out) + a solid drop of oil inside. */
    private const val OIL_BARREL_PATH = "M9,13.05C9,14.68,10.34,16,12,16s3-1.32,3-2.95c0-1.31-0.53-1.69-3-4.55C9.52,11.38,9,11.75,9,13.05z" +
        "M20,13c0.55,0,1-0.45,1-1s-0.45-1-1-1h-1V5h1c0.55,0,1-0.45,1-1s-0.45-1-1-1H4C3.45,3,3,3.45,3,4s0.45,1,1,1h1v6H4c-0.55,0-1,0.45-1,1s0.45,1,1,1h1v6H4c-0.55,0-1,0.45-1,1s0.45,1,1,1h16c0.55,0,1-0.45,1-1s-0.45-1-1-1h-1v-6H20z M17,19H7v-6c0.55,0,1-0.45,1-1s-0.45-1-1-1V5h10v6c-0.55,0-1,0.45-1,1s0.45,1,1,1V19z"

}
