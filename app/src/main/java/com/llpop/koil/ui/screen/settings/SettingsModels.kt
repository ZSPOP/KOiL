package com.llpop.koil.ui.screen.settings

import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.data.settings.AppSettings

/*
 * The model types the settings page speaks: the merged UI state, the CSV import preview, and the localized notice /
 * parsed-record carriers. They live beside the view model rather than inside it because the screen, the CSV transfer
 * and the view model all reference them, and none of them depends on view-model behaviour.
 */

data class SettingsUiState(
    val themeMode: AppSettings.ThemeMode = AppSettings.ThemeMode.SYSTEM,
    val language: AppSettings.Language = AppSettings.Language.SYSTEM,
    val defaultProvince: String = OilPriceDbSyncer.PROVINCES[0],
    val defaultOilGrade: String = "92",
    val tankCapacity: Float = AppSettings.DEFAULT_TANK_CAPACITY,
    val keepLastGrade: Boolean = false,
    val abnormalThreshold: Double = AppSettings.DEFAULT_ABNORMAL_THRESHOLD,
    val priceAlert: Boolean = false,
    // Home page "this month / last month fuel cost" two-column show / hide (settings page's "message push" group)
    val addMonthSpend: Boolean = true,
    val notifyEnabled: Boolean = true,
    val locationEnabled: Boolean = false,
    val priceDbAutoUpdate: Boolean = false,
    val deviationThreshold: Double = AppSettings.DEFAULT_DEVIATION_THRESHOLD,
    val exportMessage: String = "",
    val priceDbLatestDate: String = "",
    val priceDbTotal: Int = 0,
    val priceDbProvinceCount: Int = 0,
    val importPreview: ImportPreview? = null,
    // Navigation bar (floating navigation system)
    val floatingBottomBarStyle: String = AppSettings.DEFAULT_FLOATING_BAR_STYLE,
    val pagerGestureMode: String = "cross_axis",
    // Appearance
    val blurEnabled: Boolean = true,
    // System interaction
    val predictiveBack: Boolean = true,
    val swipeDismissEnabled: Boolean = true,
    // Settings async-load completion flag (switches are not rendered before DataStore's first value, eliminating the "off→on" flash)
    val loaded: Boolean = false,
)

/** CSV import preview (four groups) */
data class ImportPreview(
    val valid: List<ParsedRecord> = emptyList(),
    val duplicates: List<ParsedRecord> = emptyList(),
    val mileageConflicts: List<ParsedRecord> = emptyList(),
    val errors: List<ParsedRecord> = emptyList(),
)

/** Localized export / result notice: key maps to strings.xml, args are placeholder parameters (translated by stringResource in the UI layer) */
data class ExportNotice(
    val key: String? = null,
    val args: List<Any> = emptyList(),
)

/** One parsed record (errors / conflicts expressed as keys, translated by the UI layer) */
data class ParsedRecord(
    val date: String = "",
    val mileage: Double = 0.0,
    val oilAmount: Double = 0.0,
    val actualAmount: Double = 0.0,
    val payableAmount: Double = 0.0,
    val oilGrade: String? = null,
    val oilPrice: Double? = null,
    val province: String? = null,
    /** Full-tank flag: an old CSV without this column means true (legacy basis = all treated as full tank) */
    val isFullTank: Boolean = true,
    val errorKey: String? = null,
    val conflictKey: String? = null,
    val conflictArg: Int = 0,
)

/**
 * The Uri of the CSV file waiting to be previewed (process level).
 * When the system file picker returns, the Activity may be recreated and the ViewModel with it,
 * losing the parse result (memory only); keeping the Uri here lets it be re-parsed after recreation,
 * so the preview dialog and the list do not vanish. It dies with the process: nothing is written to disk and no user file reference is persisted.
 */
internal object PendingCsvImport {
    var uri: String? = null
}
