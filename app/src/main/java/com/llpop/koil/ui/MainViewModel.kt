package com.llpop.koil.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.llpop.koil.data.location.LocationHelper
import com.llpop.koil.data.settings.AppSettings
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(
    private val settings: AppSettings,
    private val locationHelper: LocationHelper,
) : ViewModel() {

    init {
        // On start, if the location switch is already on and permission granted, locate silently and update the default province (auto-switching across provinces)
        viewModelScope.launch {
            val enabled = settings.locationEnabled.first()
            if (enabled && locationHelper.hasPermission()) {
                val province = locationHelper.getCurrentProvince()
                // When the located province equals the current default, do not write DataStore, avoiding a pointless write on every start
                if (!province.isNullOrBlank() && province != settings.defaultProvince.first()) {
                    settings.setDefaultProvince(province)
                }
            }
        }
    }

    /** Theme mode, three tiers: follow system / light / dark (koil-theme-mode) */
    val themeMode: StateFlow<AppSettings.ThemeMode> = settings.themeMode
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings.ThemeMode.SYSTEM)

    /** Language, four tiers: follow system / Simplified Chinese / Traditional Chinese / English */
    val language: StateFlow<AppSettings.Language> = settings.language
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings.Language.SYSTEM)

    /** Floating style: miuix / ios_like */
    val floatingBottomBarStyle: StateFlow<String> = settings.floatingBottomBarStyle
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings.DEFAULT_FLOATING_BAR_STYLE)

    /** Page-switch gesture: cross_axis / native */
    val pagerGestureMode: StateFlow<String> = settings.pagerGestureMode
        .stateIn(viewModelScope, SharingStarted.Eagerly, "cross_axis")

    /** Blur switch */
    val blurEnabled: StateFlow<Boolean> = settings.blurEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Edge-swipe back switch */
    val swipeDismissEnabled: StateFlow<Boolean> = settings.swipeDismissEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Wide-screen side rail expanded state (persisted, restored on cold start) */
    val navRailExpanded: StateFlow<Boolean> = settings.navRailExpanded
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    fun setThemeMode(mode: AppSettings.ThemeMode) {
        viewModelScope.launch { settings.setThemeMode(mode) }
    }

    fun setLanguage(lang: AppSettings.Language) {
        viewModelScope.launch { settings.setLanguage(lang) }
    }

    fun setFloatingBottomBarStyle(style: String) {
        viewModelScope.launch { settings.setFloatingBottomBarStyle(style) }
    }

    fun setPagerGestureMode(mode: String) {
        viewModelScope.launch { settings.setPagerGestureMode(mode) }
    }

    fun setBlurEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.setBlurEnabled(enabled) }
    }

    fun setNavRailExpanded(expanded: Boolean) {
        viewModelScope.launch { settings.setNavRailExpanded(expanded) }
    }
}
