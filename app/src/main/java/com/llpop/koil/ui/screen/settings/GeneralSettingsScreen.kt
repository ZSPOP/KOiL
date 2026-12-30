package com.llpop.koil.ui.screen.settings

import android.Manifest
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.llpop.koil.KOiLApplication
import com.llpop.koil.R
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.ui.component.BackNavigationIcon
import com.llpop.koil.ui.component.CardItem
import com.llpop.koil.ui.component.KOiLScreenScaffold
import com.llpop.koil.ui.component.KOiLSpace
import com.llpop.koil.ui.component.ThemeModePreviewRow
import com.llpop.koil.ui.component.groupedCardItems
import com.llpop.koil.ui.component.pageContentPadding
import com.llpop.koil.ui.component.blur.rememberBlurBackdrop
import com.llpop.koil.ui.component.pageScrollModifiers
import com.llpop.koil.ui.component.provinceLabel
import com.llpop.koil.ui.component.rememberPageBackdropForGlass
import com.llpop.koil.ui.screen.GRADES
import com.llpop.koil.ui.screen.PROVINCES
import com.llpop.koil.ui.screen.SettingSwitchRow
import com.llpop.koil.ui.screen.StepperInputRow
import com.llpop.koil.ui.screen.langLabel
import com.llpop.koil.ui.screen.pagerGestureLabel
import com.llpop.koil.ui.screen.styleLabel
import com.llpop.koil.ui.theme.FloatingBottomBarStyle
import com.llpop.koil.ui.theme.KOiLColors
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme
import com.llpop.koil.ui.theme.PagerGestureMode
import kotlin.math.roundToInt
import org.koin.compose.viewmodel.koinViewModel
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

/**
 * The "more settings" second-level page: appearance and theme, entry presets, interaction presets, thresholds and capacity.
 *
 * Everything here is "set once at install and rarely touched"; the first-level settings page keeps only the daily push, price database, and data & sync items.
 * Layout matches the price detail page: this page paints no live wallpaper, the page bottom is plain surface, and the card glass only samples this page's layer.
 */
@Composable
fun GeneralSettingsScreen(
    onBack: () -> Unit,
    /** Right-column usage of the two-column wide-screen setting: only affects horizontal insets */
    embedded: Boolean = false,
    viewModel: SettingsViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val focusManager = LocalFocusManager.current

    // Location permission: the switch needs the permission first, a denial keeps it off; re-checked when returning to this page (the user may have just changed it in system settings)
    var locationPermissionGranted by remember { mutableStateOf(viewModel.hasLocationPermission()) }
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { permissions ->
        val granted = permissions.entries.any { it.value }
        locationPermissionGranted = granted
        if (granted) {
            viewModel.setLocationEnabled(true)
            viewModel.locateAndSetProvince()
        } else {
            viewModel.setLocationEnabled(false)
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                locationPermissionGranted = viewModel.hasLocationPermission()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val pageBackdrop = rememberBlurBackdrop()
    KOiLScreenScaffold(
        title = stringResource(R.string.koil_set_more),
        ownWallpaper = true,
        backdrop = pageBackdrop,
        startAlreadyReserved = embedded,
        listState = listState,
        navigationIcon = { BackNavigationIcon(onClick = onBack) },
    ) { innerPadding, _, scrollBehavior, _ ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .pageScrollModifiers(
                    enableScrollEndHaptic = true,
                    showTopAppBar = true,
                    topAppBarScrollBehavior = scrollBehavior,
                )
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        val up = waitForUpOrCancellation()
                        if (up != null) focusManager.clearFocus()
                    }
                },
            contentPadding = pageContentPadding(innerPadding, extraTop = 0.dp),
        ) {
            // ===== Appearance and theme =====
            if (uiState.loaded) {
                item(key = "theme_preview") {
                    ThemeModePreviewRow(
                        darkTheme = LocalKOiLDarkTheme.current,
                        lightTitle = stringResource(R.string.koil_theme_light),
                        darkTitle = stringResource(R.string.koil_theme_dark),
                        onSelectLight = { viewModel.setThemeMode(AppSettings.ThemeMode.LIGHT) },
                        onSelectDark = { viewModel.setThemeMode(AppSettings.ThemeMode.DARK) },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                    )
                }
                groupedCardItems(
                    keyPrefix = "theme_system",
                    items = listOf(
                        CardItem("theme_system") {
                            val isDark = LocalKOiLDarkTheme.current
                            SwitchPreference(
                                checked = uiState.themeMode == AppSettings.ThemeMode.SYSTEM,
                                onCheckedChange = { follow ->
                                    viewModel.setThemeMode(
                                        when {
                                            follow -> AppSettings.ThemeMode.SYSTEM
                                            isDark -> AppSettings.ThemeMode.DARK
                                            else -> AppSettings.ThemeMode.LIGHT
                                        },
                                    )
                                },
                                title = stringResource(R.string.koil_theme_system),
                            )
                        },
                    ),
                )
                item { SmallTitle(text = stringResource(R.string.koil_set_section_theme)) }
                groupedCardItems(
                    keyPrefix = "appearance_detail",
                    items = buildList {
                        add(CardItem("language") {
                            val languages = AppSettings.Language.entries
                            val currentLanguage = uiState.language
                            GlassDropdownPreference(
                                backdrop = rememberPageBackdropForGlass(),
                                entries = listOf(
                                    DropdownEntry(
                                        items = languages.map { lang ->
                                            DropdownItem(
                                                text = langLabel(lang),
                                                selected = lang == currentLanguage,
                                                onClick = { viewModel.setLanguage(lang) },
                                            )
                                        },
                                    ),
                                ),
                                title = stringResource(R.string.koil_set_language),
                                summary = langLabel(currentLanguage),
                            )
                        })
                        add(CardItem("floatingStyle") {
                            val floatingStyles = FloatingBottomBarStyle.entries
                            val currentFloatingStyle = FloatingBottomBarStyle.fromStorage(uiState.floatingBottomBarStyle)
                            GlassDropdownPreference(
                                backdrop = rememberPageBackdropForGlass(),
                                entries = listOf(
                                    DropdownEntry(
                                        items = floatingStyles.map { style ->
                                            DropdownItem(
                                                text = styleLabel(style),
                                                selected = style == currentFloatingStyle,
                                                onClick = { viewModel.setFloatingBottomBarStyle(style.storageValue) },
                                            )
                                        },
                                    ),
                                ),
                                title = stringResource(R.string.koil_set_floating_style),
                                summary = styleLabel(currentFloatingStyle),
                            )
                        })
                        add(CardItem("blur") {
                            SettingSwitchRow(
                                title = stringResource(R.string.koil_set_blur),
                                subtitle = stringResource(R.string.koil_set_blur_sub),
                                checked = uiState.blurEnabled,
                                onCheckedChange = viewModel::setBlurEnabled,
                            )
                        })
                    },
                )

                // ===== Entry presets =====
                item { SmallTitle(text = stringResource(R.string.koil_set_section_pref)) }
                groupedCardItems(
                    keyPrefix = "settings_pref",
                    outerBottomPadding = 12.dp,
                    items = buildList {
                        add(CardItem("location") {
                            SettingSwitchRow(
                                title = stringResource(R.string.koil_set_location),
                                subtitle = stringResource(R.string.koil_set_location_sub),
                                checked = uiState.locationEnabled && locationPermissionGranted,
                                onCheckedChange = { on ->
                                    if (on) {
                                        if (locationPermissionGranted) {
                                            viewModel.setLocationEnabled(true)
                                            viewModel.locateAndSetProvince()
                                        } else {
                                            locationPermissionLauncher.launch(
                                                arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION),
                                            )
                                        }
                                    } else {
                                        viewModel.setLocationEnabled(false)
                                    }
                                },
                            )
                        })
                        if (!locationPermissionGranted) {
                            add(CardItem("locationDenied") {
                                Text(
                                    text = stringResource(R.string.koil_set_location_denied),
                                    fontSize = KOiLType.CaptionLarge,
                                    lineHeight = KOiLLineHeight.LineFourteen,
                                    color = KOiLColors.Warning,
                                    modifier = Modifier
                                        .padding(horizontal = KOiLSpace.CardInset)
                                        .offset(y = (-3).dp)
                                        .clickable {
                                            locationPermissionLauncher.launch(
                                                arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION),
                                            )
                                        },
                                )
                            })
                        }
                        if (!uiState.locationEnabled) {
                            add(CardItem("province") {
                                val provinces = PROVINCES
                                val currentProvince = uiState.defaultProvince
                                GlassDropdownPreference(
                                    backdrop = rememberPageBackdropForGlass(),
                                    entries = listOf(
                                        DropdownEntry(
                                            items = provinces.map { province ->
                                                DropdownItem(
                                                    text = provinceLabel(province),
                                                    selected = province == currentProvince,
                                                    onClick = { viewModel.setDefaultProvince(province) },
                                                )
                                            },
                                        ),
                                    ),
                                    title = stringResource(R.string.koil_set_default_province),
                                    summary = stringResource(
                                        R.string.koil_set_default_province_sum,
                                        provinceLabel(currentProvince),
                                    ),
                                )
                            })
                        }
                        add(CardItem("keepGrade") {
                            SettingSwitchRow(
                                title = stringResource(R.string.koil_set_keep_grade),
                                subtitle = stringResource(R.string.koil_set_keep_grade_sub),
                                checked = uiState.keepLastGrade,
                                onCheckedChange = viewModel::setKeepLastGrade,
                            )
                        })
                        if (!uiState.keepLastGrade) {
                            add(CardItem("grade") {
                                val oilGrades = GRADES
                                val currentGrade = uiState.defaultOilGrade
                                GlassDropdownPreference(
                                    backdrop = rememberPageBackdropForGlass(),
                                    entries = listOf(
                                        DropdownEntry(
                                            items = oilGrades.map { grade ->
                                                DropdownItem(
                                                    text = "$grade#",
                                                    selected = grade == currentGrade,
                                                    onClick = { viewModel.setDefaultOilGrade(grade) },
                                                )
                                            },
                                        ),
                                    ),
                                    title = stringResource(R.string.koil_set_default_grade),
                                    summary = stringResource(
                                        R.string.koil_set_default_grade_sum,
                                        currentGrade,
                                    ),
                                )
                            })
                        }
                    },
                )

                // ===== Interaction presets =====
                item { SmallTitle(text = stringResource(R.string.koil_set_section_interaction)) }
                groupedCardItems(
                    keyPrefix = "settings_interaction",
                    outerBottomPadding = 12.dp,
                    items = buildList {
                        add(CardItem("pagerGesture") {
                            val pagerModes = PagerGestureMode.entries
                            val currentPagerMode = PagerGestureMode.fromStorage(uiState.pagerGestureMode)
                            GlassDropdownPreference(
                                backdrop = rememberPageBackdropForGlass(),
                                entries = listOf(
                                    DropdownEntry(
                                        items = pagerModes.map { mode ->
                                            DropdownItem(
                                                text = pagerGestureLabel(mode),
                                                selected = mode == currentPagerMode,
                                                onClick = { viewModel.setPagerGestureMode(mode.storageValue) },
                                            )
                                        },
                                    ),
                                ),
                                title = stringResource(R.string.koil_set_pager_gesture),
                                summary = pagerGestureLabel(currentPagerMode),
                            )
                        })
                        // Predictive back: the return-preview animation exists only from Android 14, older versions do not show this switch
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            add(CardItem("predictiveBack") {
                                val activity = LocalActivity.current
                                SettingSwitchRow(
                                    title = stringResource(R.string.koil_set_predictive_back),
                                    subtitle = stringResource(R.string.koil_set_predictive_back_sub),
                                    checked = uiState.predictiveBack,
                                    onCheckedChange = { enabled ->
                                        viewModel.setPredictiveBack(enabled)
                                        // The ApplicationInfo flag can only be changed by reflection, and the Activity must be recreated for it to be re-read
                                        (activity?.application as? KOiLApplication)?.setPredictiveBack(enabled)
                                        activity?.recreate()
                                    },
                                )
                            })
                        }
                        add(CardItem("swipeDismiss") {
                            SettingSwitchRow(
                                title = stringResource(R.string.koil_set_swipe_dismiss),
                                subtitle = stringResource(R.string.koil_set_swipe_dismiss_sub),
                                checked = uiState.swipeDismissEnabled,
                                onCheckedChange = viewModel::setSwipeDismissEnabled,
                            )
                        })
                    },
                )

                // ===== Thresholds and capacity =====
                item { SmallTitle(text = stringResource(R.string.koil_set_section_calc)) }
                groupedCardItems(
                    keyPrefix = "settings_calc",
                    outerBottomPadding = 12.dp,
                    items = buildList {
                        add(CardItem("abnormal") {
                            StepperInputRow(
                                title = stringResource(R.string.koil_set_abnormal),
                                summary = stringResource(
                                    R.string.koil_set_abnormal_sum,
                                    uiState.abnormalThreshold.roundToInt(),
                                ),
                                value = uiState.abnormalThreshold.roundToInt(),
                                range = 0..50,
                                step = 1,
                                suffix = "%",
                                onFieldTap = {},
                                onCommit = { viewModel.setAbnormalThreshold(it.toDouble()) },
                            )
                        })
                        add(CardItem("deviation") {
                            StepperInputRow(
                                title = stringResource(R.string.koil_set_deviation),
                                summary = stringResource(
                                    R.string.koil_set_deviation_sum,
                                    uiState.deviationThreshold.roundToInt(),
                                ),
                                value = uiState.deviationThreshold.roundToInt(),
                                range = 1..50,
                                step = 1,
                                suffix = "%",
                                onFieldTap = {},
                                onCommit = { viewModel.setDeviationThreshold(it.toDouble()) },
                            )
                        })
                        add(CardItem("tank") {
                            StepperInputRow(
                                title = stringResource(R.string.koil_set_tank),
                                summary = stringResource(
                                    R.string.koil_set_tank_sub_fmt,
                                    uiState.tankCapacity.toInt(),
                                ),
                                value = uiState.tankCapacity.toInt(),
                                range = 5..200,
                                step = 5,
                                suffix = "L",
                                onFieldTap = {},
                                onCommit = { viewModel.setTankCapacity(it.toFloat()) },
                            )
                        })
                    },
                )
            }
        }
    }
}
