package com.llpop.koil.ui.screen.settings

import com.llpop.koil.data.location.LocationHelper
import com.llpop.koil.data.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The preference surface of the settings page: the merged [SettingsUiState] plus every writer behind it.
 *
 * Split out of [SettingsViewModel] so the view model is left with the things it actually coordinates - the price
 * library engine, the CSV transfer, the sync history and the EIA controller - instead of also being the place where
 * thirty DataStore writes happen to live. Every writer is a one line delegation to [AppSettings], so this file is a
 * map of the preference surface rather than logic.
 */
class SettingsPreferences(
    private val settings: AppSettings,
    private val locationHelper: LocationHelper,
    private val scope: CoroutineScope,
) {

    val uiState: StateFlow<SettingsUiState> = combine<Any, SettingsUiState>(
        settings.themeMode,
        settings.language,
        settings.defaultProvince,
        settings.defaultOilGrade,
        settings.tankCapacity,
        settings.keepLastGrade,
        settings.abnormalThreshold,
        settings.priceAlert,
        settings.notifyEnabled,
        settings.locationEnabled,
        settings.priceDbAutoUpdate,
        settings.deviationThreshold,
        settings.floatingBottomBarStyle,
        settings.pagerGestureMode,
        settings.blurEnabled,
        settings.predictiveBack,
        settings.swipeDismissEnabled,
        settings.addMonthSpend,
    ) { args ->
        SettingsUiState(
            themeMode = args[0] as AppSettings.ThemeMode,
            language = args[1] as AppSettings.Language,
            defaultProvince = args[2] as String,
            defaultOilGrade = args[3] as String,
            tankCapacity = args[4] as Float,
            keepLastGrade = args[5] as Boolean,
            abnormalThreshold = args[6] as Double,
            priceAlert = args[7] as Boolean,
            notifyEnabled = args[8] as Boolean,
            locationEnabled = args[9] as Boolean,
            priceDbAutoUpdate = args[10] as Boolean,
            deviationThreshold = args[11] as Double,
            floatingBottomBarStyle = args[12] as String,
            pagerGestureMode = args[13] as String,
            blurEnabled = args[14] as Boolean,
            predictiveBack = args[15] as Boolean,
            swipeDismissEnabled = args[16] as Boolean,
            addMonthSpend = args[17] as Boolean,
            loaded = true,
        )
    }.stateIn(scope, SharingStarted.Eagerly, SettingsUiState())

    fun setThemeMode(mode: AppSettings.ThemeMode): Job =
        scope.launch { settings.setThemeMode(mode) }

    fun setLanguage(lang: AppSettings.Language): Job =
        scope.launch { settings.setLanguage(lang) }

    fun setFloatingBottomBarStyle(style: String): Job =
        scope.launch { settings.setFloatingBottomBarStyle(style) }

    fun setPagerGestureMode(mode: String): Job =
        scope.launch { settings.setPagerGestureMode(mode) }

    fun setBlurEnabled(enabled: Boolean): Job =
        scope.launch { settings.setBlurEnabled(enabled) }

    fun setAddMonthSpend(enabled: Boolean): Job =
        scope.launch { settings.setAddMonthSpend(enabled) }

    fun setSwipeDismissEnabled(enabled: Boolean): Job =
        scope.launch { settings.setSwipeDismissEnabled(enabled) }

    fun setPredictiveBack(enabled: Boolean): Job =
        scope.launch { settings.setPredictiveBack(enabled) }

    fun setDefaultProvince(province: String): Job =
        scope.launch { settings.setDefaultProvince(province) }

    fun setDefaultOilGrade(grade: String): Job =
        scope.launch { settings.setDefaultOilGrade(grade) }

    fun setTankCapacity(capacity: Float): Job =
        scope.launch { settings.setTankCapacity(capacity) }

    fun setKeepLastGrade(keep: Boolean): Job =
        scope.launch { settings.setKeepLastGrade(keep) }

    fun setAbnormalThreshold(pct: Double): Job =
        scope.launch {
            // The threshold basis is unified in three places (the settings page decides): anomaly fuel economy 0..50
            settings.setAbnormalThreshold(pct.coerceIn(0.0, 50.0))
        }

    fun setPriceAlert(on: Boolean): Job =
        scope.launch { settings.setPriceAlert(on) }

    fun setNotifyEnabled(on: Boolean): Job =
        scope.launch { settings.setNotifyEnabled(on) }

    fun setLocationEnabled(on: Boolean): Job =
        scope.launch { settings.setLocationEnabled(on) }

    fun setPriceDbAutoUpdate(on: Boolean): Job =
        scope.launch { settings.setPriceDbAutoUpdate(on) }

    fun setDeviationThreshold(pct: Double): Job =
        scope.launch {
            // The threshold basis is unified in three places (the settings page decides): deviation threshold 1..50 (0 would alert on every refuel, with no useful meaning)
            val clamped = pct.coerceIn(1.0, 50.0)
            settings.setDeviationThreshold(clamped)
        }

    /** Locate and store the default province; returns true when the permission is granted and location succeeds, false without permission (the caller should request it) */
    fun locateAndSetProvince(onSuccess: (String) -> Unit = {}) {
        scope.launch {
            if (!locationHelper.hasPermission()) return@launch
            val province = locationHelper.getCurrentProvince()
            if (!province.isNullOrBlank()) {
                settings.setDefaultProvince(province)
                onSuccess(province)
            }
        }
    }

    fun hasLocationPermission(): Boolean = locationHelper.hasPermission()
}
