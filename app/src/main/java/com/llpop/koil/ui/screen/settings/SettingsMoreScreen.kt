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
import androidx.compose.runtime.CompositionLocalProvider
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
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

/**
 * 「更多设置」二级页：外观与主题、录入预设、交互预设、阈值与容量。
 *
 * 归在这里的都是「装完或偶尔才动一次」的项；一级设置页只留日常会碰的推送、油价数据库、资料与同步。
 * 版式与油价明细页一致：本页不铺动态壁纸，页底纯 surface，卡片玻璃只采本页这一层。
 */
@Composable
fun SettingsMoreScreen(
    onBack: () -> Unit,
    /** 宽屏设置双栏的右栏用法：只影响横向 insets */
    embedded: Boolean = false,
    viewModel: SettingsViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val focusManager = LocalFocusManager.current

    // 定位权限：开关先要权限，拒绝则保持关；返回本页时重查（用户可能刚在系统设置里改过）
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
            // ===== 外观与主题 =====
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
                            val languageIdx = languages.indexOf(uiState.language).coerceAtLeast(0)
                            GlassDropdownPreference(
                                backdrop = rememberPageBackdropForGlass(),
                                items = languages.map { langLabel(it) },
                                selectedIndex = languageIdx,
                                title = stringResource(R.string.koil_set_language),
                                summary = languages.getOrElse(languageIdx) { languages.first() }
                                    .let { langLabel(it) },
                                onSelectedIndexChange = { index -> viewModel.setLanguage(languages[index]) },
                            )
                        })
                        add(CardItem("floatingStyle") {
                            val floatingStyles = FloatingBottomBarStyle.entries
                            val floatingStyleIdx = floatingStyles.indexOf(
                                FloatingBottomBarStyle.fromStorage(uiState.floatingBottomBarStyle),
                            ).coerceAtLeast(0)
                            GlassDropdownPreference(
                                backdrop = rememberPageBackdropForGlass(),
                                items = floatingStyles.map { styleLabel(it) },
                                selectedIndex = floatingStyleIdx,
                                title = stringResource(R.string.koil_set_floating_style),
                                summary = floatingStyles.getOrElse(floatingStyleIdx) { floatingStyles.first() }
                                    .let { styleLabel(it) },
                                onSelectedIndexChange = { index ->
                                    viewModel.setFloatingBottomBarStyle(floatingStyles[index].storageValue)
                                },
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

                // ===== 录入预设 =====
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
                                    lineHeight = KOiLLineHeight.Line14,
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
                                val provinceIdx = provinces.indexOf(uiState.defaultProvince).coerceAtLeast(0)
                                GlassDropdownPreference(
                                    backdrop = rememberPageBackdropForGlass(),
                                    items = provinces.map { provinceLabel(it) },
                                    selectedIndex = provinceIdx,
                                    title = stringResource(R.string.koil_set_default_province),
                                    summary = stringResource(
                                        R.string.koil_set_default_province_sum,
                                        provinceLabel(provinces.getOrElse(provinceIdx) { provinces.first() }),
                                    ),
                                    onSelectedIndexChange = { index ->
                                        viewModel.setDefaultProvince(provinces[index])
                                    },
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
                                val gradeIdx = oilGrades.indexOf(uiState.defaultOilGrade).coerceAtLeast(0)
                                GlassDropdownPreference(
                                    backdrop = rememberPageBackdropForGlass(),
                                    items = oilGrades.map { "$it#" },
                                    selectedIndex = gradeIdx,
                                    title = stringResource(R.string.koil_set_default_grade),
                                    summary = stringResource(
                                        R.string.koil_set_default_grade_sum,
                                        oilGrades.getOrElse(gradeIdx) { oilGrades.first() },
                                    ),
                                    onSelectedIndexChange = { index ->
                                        viewModel.setDefaultOilGrade(oilGrades[index])
                                    },
                                )
                            })
                        }
                    },
                )

                // ===== 交互预设 =====
                item { SmallTitle(text = stringResource(R.string.koil_set_section_interaction)) }
                groupedCardItems(
                    keyPrefix = "settings_interaction",
                    outerBottomPadding = 12.dp,
                    items = buildList {
                        add(CardItem("pagerGesture") {
                            val pagerModes = PagerGestureMode.entries
                            val pagerModeIdx = pagerModes.indexOf(
                                PagerGestureMode.fromStorage(uiState.pagerGestureMode),
                            ).coerceAtLeast(0)
                            GlassDropdownPreference(
                                backdrop = rememberPageBackdropForGlass(),
                                items = pagerModes.map { pagerGestureLabel(it) },
                                selectedIndex = pagerModeIdx,
                                title = stringResource(R.string.koil_set_pager_gesture),
                                summary = pagerModes.getOrElse(pagerModeIdx) { pagerModes.first() }
                                    .let { pagerGestureLabel(it) },
                                onSelectedIndexChange = { index ->
                                    viewModel.setPagerGestureMode(pagerModes[index].storageValue)
                                },
                            )
                        })
                        // 预测性返回：Android 14 起才有返回预览动画，低版本不显示该开关
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            add(CardItem("predictiveBack") {
                                val activity = LocalActivity.current
                                SettingSwitchRow(
                                    title = stringResource(R.string.koil_set_predictive_back),
                                    subtitle = stringResource(R.string.koil_set_predictive_back_sub),
                                    checked = uiState.predictiveBack,
                                    onCheckedChange = { enabled ->
                                        viewModel.setPredictiveBack(enabled)
                                        // ApplicationInfo 标志只能反射改，且要重建 Activity 才会被重新读取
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

                // ===== 阈值与容量 =====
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
