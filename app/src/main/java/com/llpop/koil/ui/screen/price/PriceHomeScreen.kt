package com.llpop.koil.ui.screen.price

import android.Manifest
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.key.key
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.llpop.koil.R
import com.llpop.koil.data.location.LocationHelper
import com.llpop.koil.data.oil.ForecastAdvice
import com.llpop.koil.data.oil.forecastAdvice
import com.llpop.koil.data.oil.ForecastDirection
import com.llpop.koil.data.oil.forecastDirection
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.ui.component.CardItem
import com.llpop.koil.ui.component.GlassPopupOverlay
import com.llpop.koil.ui.component.KOiLGlassCapsule
import com.llpop.koil.ui.component.KOiLGlassDialog
import com.llpop.koil.ui.component.KOiLHorizontalDivider
import com.llpop.koil.ui.component.KOiLPillChevron
import com.llpop.koil.ui.component.KOiLScreenScaffold
import com.llpop.koil.ui.component.KOiLSpace
import com.llpop.koil.ui.component.blur.rememberBlurBackdrop
import com.llpop.koil.ui.component.groupedCardItems
import com.llpop.koil.ui.component.icons.KOiLIcons
import com.llpop.koil.ui.component.pageContentPadding
import com.llpop.koil.ui.component.pageScrollModifiers
import com.llpop.koil.ui.component.provinceLabel
import com.llpop.koil.ui.component.rememberCapsuleBackdrop
import com.llpop.koil.ui.component.rememberPopupBackdrop
import com.llpop.koil.ui.component.rememberSnackbar
import com.llpop.koil.ui.screen.PROVINCES
import com.llpop.koil.ui.screen.PriceDbSection
import com.llpop.koil.ui.screen.add.AddUiState
import com.llpop.koil.ui.screen.add.AddViewModel
import com.llpop.koil.ui.screen.add.ForecastRefreshOutcome
import com.llpop.koil.ui.screen.settings.ExportNotice
import com.llpop.koil.ui.screen.settings.SettingsUiState
import com.llpop.koil.ui.screen.settings.SettingsViewModel

import com.llpop.koil.ui.theme.KOiLColors
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.theme.LocalKOiLDarkTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.llpop.koil.ui.component.fontScaled
import org.koin.androidx.compose.koinViewModel
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Location
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.data.oil.SourceCodes

/**
 * Price page (P2 position move): carries only the former home page's "latest fuel price card"; the card's inner style and behaviour stay as they were.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun PriceHomeScreen(
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
    /** Tapping the "records" pill in the data-library card's right column: opens the adjustment records (detail) page */
    onOpenRecords: (() -> Unit)? = null,
    viewModel: AddViewModel = koinViewModel(),
    /** Library status / ledger / re-validate: the same one as the settings page and the detail page (an Activity-scoped singleton) */
    settingsViewModel: SettingsViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pdbUpdating by settingsViewModel.priceDbUpdating.collectAsStateWithLifecycle()
    // The ledger is subscribed separately: what is written shows up at once, without waiting for a re-read of the heavy field snapshot
    val pdbHistory by settingsViewModel.syncHistory.collectAsStateWithLifecycle()
    /** The data-library card uses the same SettingsUiState (auto-update switch and so on) */
    val pdbUiState: SettingsUiState by settingsViewModel.uiState.collectAsStateWithLifecycle()
    // One-shot feedback all goes through the global Snackbar (mounted on the root host, surviving page switches)
    val snackbar = rememberSnackbar()
    // Export / backup / import results are shown by the root host (single subscription in MainScreen); consuming them here
    // as well is what used to produce two identical bars for one export while both this page and settings were composed.

    val locationHelper = org.koin.compose.koinInject<LocationHelper>()
    // Visibility of the location permission reminder dialog
    val showPermissionDialog = remember { mutableStateOf(false) }
    // locateMessage carries a province code ("GD"), so resolve it to a display name first; formatting the raw code
    // would render "Switched to GD" instead of "Switched to Guangdong" / "\u5DF2\u5207\u6362\u5230\u5E7F\u4E1C".
    val locateToast = uiState.locateMessage?.let { code ->
        stringResource(R.string.koil_add_locate_switched, provinceLabel(code))
    }
    LaunchedEffect(uiState.locateMessage, locateToast) {
        if (locateToast != null) {
            snackbar(locateToast)
            viewModel.clearLocateMessage()
        }
    }
    // First open: without location permission, the reminder is shown automatically as a guide (once only; afterwards the user taps the locate button on their own)
    val settings = org.koin.compose.koinInject<AppSettings>()
    LaunchedEffect(Unit) {
        if (!locationHelper.hasPermission() && !settings.hasPromptedLocation.first()) {
            settings.setHasPromptedLocation(true)
            showPermissionDialog.value = true
        }
    }
    val locationPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions(),
    ) { permissions ->
        val granted = permissions.entries.any { it.value }
        if (granted) viewModel.locateProvince()
    }

    val listState = rememberLazyListState()
    val pageBackdrop = rememberBlurBackdrop()
    // Collected here, above the scaffold: the refresh action in the top bar spins while a request is in flight
    val forecastRefreshing by viewModel.forecastRefreshing.collectAsStateWithLifecycle()
    // The forecast refresh answers back the same way the library's "check again" does. On the card, "nothing new" and
    // "the request failed" look identical - both leave the old numbers standing - and that difference is the whole
    // reason the user tapped. Automatic triggers publish nothing here, so this only ever speaks when asked.
    LaunchedEffect(viewModel) {
        viewModel.forecastNotice.collect { outcome ->
            settingsViewModel.publishNotice(
                when (outcome) {
                    ForecastRefreshOutcome.Updated -> ExportNotice(
                        "forecast_updated",
                        listOf(viewModel.uiState.value.forecastDataDate.orEmpty()),
                    )
                    ForecastRefreshOutcome.Unchanged -> ExportNotice("forecast_unchanged")
                    ForecastRefreshOutcome.Failed -> ExportNotice("forecast_failed")
                    is ForecastRefreshOutcome.Collecting -> ExportNotice(
                        "forecast_collecting",
                        listOf(outcome.tradingDays.toString()),
                    )
                },
            )
        }
    }
    KOiLScreenScaffold(
        title = stringResource(R.string.koil_app_name),
        modifier = modifier,
        backdrop = pageBackdrop,
        listState = listState,
        actions = {
            // The forecast recompute. It only recomputes the forecast: the price library has its own entry in that card's status
            // row, and mixing the two here is what made a single pull issue two network requests whose results had to be read in
            // two places.
            //
            // Gated on the same switch as the estimate card, because that card is the only place a result can land: with "Price
            // info" off there is no card, and the only visible effect left would be a notice naming a date that is not on screen.
            // The switch governs whether the forecast is shown, nothing else - the library sync and the window worker never read
            // it, and hiding this entry point does not change that.
            // Same condition as the card itself (which also needs a price row to be worth drawing): with no price data the
            // card is hidden, so a tap here could only ever produce "update failed" with nothing on screen to explain it.
            if (uiState.showPriceAdjust && uiState.latestPriceDate != null) {
                // The same GlassIconButton as the location entry beside it: spacing comes from the top bar's actions row
                // (KOiLSpace.RowGap), exactly like the two icons on the adjustment-records page.
                GlassIconButton(onClick = { viewModel.refreshForecastNow() }) {
                    ForecastRefreshIcon(
                        active = forecastRefreshing,
                        contentDescription = stringResource(R.string.koil_home_refresh_forecast_cd),
                    )
                }
            }
            // The location entry moved up to the top bar, the same shape as the one on the adjustment-records page (GlassIconButton + a 28dp location glyph);
            // the small chip on the card head went with it, leaving only the title and the province pill. The action is unchanged: with permission, locate at once,
            // without permission, show the guide first.
            GlassIconButton(
                onClick = {
                    if (locationHelper.hasPermission()) {
                        viewModel.locateProvince()
                    } else {
                        showPermissionDialog.value = true
                    }
                },
            ) {
                Icon(
                    imageVector = MiuixIcons.Symbol.Location.toImageVector(),
                    contentDescription = stringResource(R.string.koil_add_locate_cd),
                    tint = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.size(28.dp),
                )
            }
        },
    ) { innerPadding, topPadding, scrollBehavior, pageBackdrop ->
        // The two refreshes used to be one pull gesture: the library sync and the forecast recompute are two network
        // requests with different failure modes (one reports through the notice bar, the other silently keeps the old
        // number), so they now have separate entries - the forecast in the top bar, the library in its own status row.
        // With the gesture gone the list keeps the system overscroll again: the refresh layer was what used to eat it.
        val homeContentPadding = pageContentPadding(innerPadding, extraBottom = bottomPadding)
        val verticalPadding = PaddingValues(
            top = homeContentPadding.calculateTopPadding(),
            bottom = homeContentPadding.calculateBottomPadding(),
        )
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .pageScrollModifiers(
                    enableScrollEndHaptic = true,
                    showTopAppBar = true,
                    topAppBarScrollBehavior = scrollBehavior,
                )
                .imePadding(),
            contentPadding = verticalPadding,
        ) {
            // Fuel price 4-grid: one card per group
            groupedCardItems(
                keyPrefix = "price_oilPrice",
                outerBottomPadding = 12.dp,
                items = listOf(
                    CardItem("oilPrice") {
                        OilPriceCard(
                            uiState = uiState,
                            onProvinceSelect = viewModel::setProvince,
                            backdrop = pageBackdrop,
                        )
                    },
                ),
            )

            // Adjustment forecast card: window day + suggestion + mechanism forecast + data as-of, as its own card
            // Shown whenever the switch is on, even with no window day known: the card also carries the mechanism forecast and the data's as-of day,
            // which do not depend on the window. Hiding the whole card there (the old behaviour) deleted the useful part along with the date.
            // Still gated on a price row existing at all (latestPriceDate): a province with no data has nothing to forecast from.
            if (uiState.showPriceAdjust && uiState.latestPriceDate != null) {
                groupedCardItems(
                    keyPrefix = "price_forecast",
                    outerBottomPadding = 12.dp,
                    items = listOf(CardItem("forecast") { PriceForecastCard(uiState) }),
                )
            }

            // Fuel price data-library card (the former settings page's first "fuel price database" card): "last synced" card head + yearly grid
            // (period count / provinces / grades / record count) + status row + the last two ledger entries + two sources.
            // The card head and the ledger used to be one card each; they are merged into one here — both describe the same thing (how fresh this library is),
            // and splitting them only added a card head and a seam, forcing a read across a seam to line up "latest" with "when it was checked".
            groupedCardItems(
                keyPrefix = "price_pricedb",
                items = listOf(
                    CardItem("pricedb") {
                        PriceDbSection(
                            viewModel = settingsViewModel,
                            uiState = pdbUiState,
                            onOpenRecords = onOpenRecords,
                            syncHistory = pdbHistory,
                            syncUpdating = pdbUpdating,
                            onRecheckSync = { settingsViewModel.checkPriceDbNow() },
                        )
                    },
                ),
            )

        }
    }

    // Location permission reminder dialog (shown when the locate button is tapped without permission; grant → raise the system permission request)
    if (showPermissionDialog.value) {
        PermissionDialog(
            onGrant = {
                showPermissionDialog.value = false
                locationPermissionLauncher.launch(
                    // A province-level reverse lookup needs COARSE only; the Manifest declares only that too.
                    arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                )
            },
            onDismiss = { showPermissionDialog.value = false },
        )
    }
}

// ===== Location permission reminder dialog =====
@Composable
private fun PermissionDialog(
    onGrant: () -> Unit,
    onDismiss: () -> Unit,
) {
    KOiLGlassDialog(
        show = true,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.koil_add_loc_permission_title),
    ) {
        Column {
            Text(
                text = stringResource(R.string.koil_add_loc_permission_message),
                fontSize = KOiLType.Body,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
            )
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(KOiLSpace.GroupGap),
            ) {
                GlassDialogButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Normal,
                ) {
                    Text(
                        text = stringResource(R.string.koil_add_loc_cancel),
                        style = MiuixTheme.textStyles.button,
                    )
                }
                GlassDialogButton(
                    onClick = onGrant,
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Normal,
                ) {
                    Text(
                        text = stringResource(R.string.koil_add_loc_grant),
                        style = MiuixTheme.textStyles.button,
                    )
                }
            }
        }
    }
}

// ===== Mini pill buttons in the fuel price card head =====
// ===== Fuel price 4-grid card =====
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OilPriceCard(
    uiState: AddUiState,
    onProvinceSelect: (String) -> Unit,
    backdrop: LayerBackdrop?,
) {
    val showProvincePicker = remember { mutableStateOf(false) }
    var provinceBounds by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    // While expanded the pill fades out with the panel (the same feel as the adjustment-records page's DropdownPill); while fading it falls back to a solid bottom,
    // not glass: with GlassDropdownPopup mounted on the same screen, this pill's glassPanel would sample the wallpaper layer as black
    // (it disappears once blur is off), so glass is used only when fully collapsed (alpha back to 1).
    val provincePillAppear by animateFloatAsState(
        targetValue = if (showProvincePicker.value) 0f else 1f,
        animationSpec = tween(180),
        label = "homeProvincePillAppear",
    )
    val provincePillBackdrop = rememberCapsuleBackdrop(provincePillAppear)
    // Theme-aware colouring: in dark mode a soft bright blue accent + a blue glow container background (avoiding the washed-out PrimaryContainer), light mode as before
    // The theme is a setting (follow system / light / dark): the effective value must be read, since reading the system value inverts under a manual theme
    val dark = LocalKOiLDarkTheme.current
    val accent = MiuixTheme.colorScheme.primary            // dark = #0A84FF soft bright blue / light = #0071E3
    // Small pill buttons inside a glass card must not paint solid grey: a 0.6 alpha surfaceVariant over sampled glass turns
    // into a "patch" cut off from the base colour showing through around it. On a glass surface use a low-alpha neutral onSurface wash,
    // with the clickable semantics carried by the icon / chevron itself.
    // The dark tier shares AttentionNight with "fuel economy high": both mean "needs attention", so no separate value is kept.
    val urgentColor = if (dark) KOiLColors.AttentionNight else KOiLColors.AttentionDay
    Column(
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 13.dp, bottom = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = KOiLIcons.FuelPump,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                // The title carries no province: the province lives only in the right-hand pill, so it is not stated twice on one line;
                // the version label no longer appears on the home page (the settings page's "fuel price database" and the adjustment-records page both have it).
                // The 0.92 auto-shrink fallback stays, so longer English text does not wrap.
                var titleScale by remember { mutableFloatStateOf(1f) }
                Text(
                    text = stringResource(R.string.koil_add_latest_price_title),
                    // The three home page card heads share one tier: 16sp / SemiBold
                    fontSize = KOiLType.Title * titleScale,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.onBackground,
                    maxLines = 1,
                    softWrap = false,
                    onTextLayout = { if (it.hasVisualOverflow && titleScale > 0.6f) titleScale *= 0.92f },
                )
            }
            // Province pill: reuses the one from the adjustment-records page (the same KOiLGlassCapsule, the same KOiLType.Body Medium
            // text, the same single-chevron KOiLPillChevron). While expanded it fades out with the panel and the chevron flips up;
            // while fading it falls back to a solid bottom (see the provincePillBackdrop note above).
            KOiLGlassCapsule(
                // What is measured is the pill itself (including its 12×6 padding), not the text line inside: only then does the panel open flush to the pill's lower edge
                modifier = Modifier.onGloballyPositioned { provinceBounds = it.boundsInWindow() },
                backdrop = provincePillBackdrop,
                surfaceAlpha = provincePillAppear,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                onClick = { showProvincePicker.value = true },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        // The province is a database primary key (Chinese), and the display layer uses a localized name
                        text = provinceLabel(uiState.viewProvince),
                        fontSize = KOiLType.Body,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onBackground,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Spacer(Modifier.width(5.dp))
                    KOiLPillChevron(
                        expanded = showProvincePicker.value,
                        tint = MiuixTheme.colorScheme.onBackground,
                    )
                }
            }
            // Goes through the root host's glass panel uniformly (the same GlassPopupOverlay as the overview's back-entry / edit dialog)
            GlassPopupOverlay(
                show = showProvincePicker.value,
                anchorBounds = provinceBounds,
                backdrop = rememberPopupBackdrop(),
                onDismissRequest = { showProvincePicker.value = false },
                maxHeight = 360.dp,
            ) {
                PROVINCES.forEach { p ->
                    GlassPopupItem(
                        text = provinceLabel(p),
                        selected = p == uiState.viewProvince,
                        onClick = {
                            onProvinceSelect(p)
                            showProvincePicker.value = false
                        },
                    )
                }
            }
        }
        // The divider between the card head and the 4-grid: the same definition as the one under the "last synced" card head (KOiLHorizontalDivider),
        // with the 16dp body padding on both sides, instead of each page drawing its own line.
        Spacer(Modifier.height(12.dp))
        KOiLHorizontalDivider()
        Spacer(Modifier.height(12.dp))
        // 1+3 master-detail grid: the main cell holds the "current grade" (following the default grade in settings, the same basis as the entry page),
        // the right column holds the other three grades. The same master-detail ratio as the settings page's "fuel price database" card (1.18 : 1)
        // and the same 150dp grid height — both cards are of one family, so the layout need not be relearned between pages.
        // Price and change still follow the viewProvince basis (priceMap / viewDeltas), so switching the province moves all four cells at once.
        val heroGrade = uiState.oilGrade.takeIf { it in FUEL_GRADES } ?: FUEL_GRADES.first()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(fontScaled(150.dp)),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HomeQuoteHero(
                // Equal width with the right column (202.5dp): what has spare width is the main cell (119dp content / 217.7dp frame),
                // what is tight is the right column (127dp content / 184dp frame). With equal widths the master-detail distinction rests only on font size and change,
                // and a four-digit price in the right column no longer pushes to the edge.
                modifier = Modifier.weight(1f).fillMaxHeight(),
                tag = fuelTagOf(heroGrade),
                price = uiState.priceMap[heroGrade],
                delta = uiState.viewDeltas[heroGrade],
                priceDate = uiState.viewDeltaPriceDates[heroGrade],
                stranded = heroGrade in uiState.viewStranded,
            )
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(fontScaled(8.dp)),
            ) {
                FUEL_GRADES.filter { it != heroGrade }.forEach { grade ->
                    HomeQuoteRow(
                        modifier = Modifier.weight(1f),
                        tag = fuelTagOf(grade),
                        price = uiState.priceMap[grade],
                    )
                }
            }
        }
    }
}

/** Primary-key order of the four grades: the main cell takes one, the rest are arranged in the right column in this order. */
private val FUEL_GRADES = listOf("92", "95", "98", "0")

@Composable
private fun fuelTagOf(grade: String): String =
    if (grade == "0") {
        stringResource(R.string.koil_pdb_fuel_diesel)
    } else {
        stringResource(R.string.koil_pdb_fuel_tag, "$grade#")
    }

/** Outlined grade label: the main cell and the right column share one tier (11.5sp), differing only in container width. */
@Composable
private fun FuelTag(text: String) {
    Text(
        text = text,
        fontSize = KOiLType.CaptionXLarge,
        color = MiuixTheme.colorScheme.onBackgroundVariant,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .border(
                width = 1.dp,
                color = MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.13f),
                shape = RoundedCornerShape(8.dp),
            )
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/**
 * Main cell: the same skeleton as the settings page's data card main block — grade on the top row, the 48sp main reading centred horizontally and vertically in the middle,
 * and "vs 12-08  down ¥0.35" on the bottom row.
 *
 * The change is not made a corner badge: the right column is 184dp wide, and packing "grade + price + badge" into one row squeezes the badge
 * down to an arrow only (all three rows measured clipped on device). Moving it to the bottom row as text makes the main cell the card's only change outlet,
 * which actually carries more information — it even says which day's price it is compared with, no guessing needed.
 */
@Composable
private fun HomeQuoteHero(
    tag: String,
    price: Double?,
    delta: Double?,
    priceDate: String?,
    stranded: Boolean,
    modifier: Modifier = Modifier,
) {
    // Whether the change is visible is judged on the display basis (non-zero after rounding to cents), no longer the abs >= 0.005 magic number:
    // a "half cent" shows as ¥0.01 on this basis and should not be swallowed.
    val deltaValue = delta?.takeIf { !NumberFormat.isZeroAtDisplay(it) }
    val priceText = price?.let { NumberFormat.measure(it) } ?: "--"
    // Three slot heights = the right column's three real slots: 45 / 60 / 45 (150dp total), while the right column is 44.7 / 44.7 / 44.7
    // plus two 8dp gaps, centres at 22.3 / 75 / 127.7. That way the main cell's "92#" sits on the same horizontal centre line as the right column's "95#",
    // and the main cell's bottom row "11-27 adjusted · down ¥0.35" as the right column's "0# diesel", no longer drifting apart.
    // The middle slot is 60dp rather than 54dp: a 48sp price line is about 62dp high, and with too short a slot Text squeezes the line height to the parent constraint
    // and clips the glyph bottoms (the previous version overflowed 4dp in 54dp and only survived because the glyphs themselves held it, with no margin left).
    // The price centre lands at 75dp, on the same line as the right column's middle row (10.71) — a 48sp line can never share the 8.71 of the first row,
    // whose slot is only 44.7dp; putting the price centre there would overflow above the block.
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.055f)),
    ) {
        // Row 1: grade (centre-aligned with the right column's first row)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(fontScaled(45.dp))
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            FuelTag(tag)
        }
        // Row 2: the main reading (centre-aligned with the right column's second row)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(fontScaled(60.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = "¥",
                    fontSize = KOiLType.Headline,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.onBackground,
                    modifier = Modifier
                        .alignByBaseline()
                        .padding(end = 4.dp),
                )
                Text(
                    text = priceText,
                    fontSize = KOiLType.DisplayHero,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = KOiLLineHeight.LineSixtyTwo,
                    letterSpacing = (-0.5).sp,
                    color = MiuixTheme.colorScheme.onBackground,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.alignByBaseline(),
                )
            }
        }
        // Row 3: "12-10 adjusted" on the left, "down ¥0.35" / "stranded · no change" on the right (centre-aligned with the right column's third row).
        // The date on the left is the **window day** (which window carried out this round of adjustment); the effective day = window day + 1, already converted in the data layer.
        // A stranded window has no change, but this row must not be empty: it says "stranded · no change",
        // otherwise the whole row disappears as soon as a stranded window appears and the price's provenance looks lost.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(fontScaled(45.dp))
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            // Draw this row whenever there is a window day: having provenance but drawing no row looks more like "data lost" than inaccurate text.
            // The right-hand text has three states: stranded → no change; a difference visible on the display basis → up / down; the rest (no baseline,
            // a display-basis zero) → leave empty, keeping only the date on the left.
            if (priceDate != null) {
                val d = deltaValue
                val tone = when {
                    stranded || d == null -> MiuixTheme.colorScheme.onBackgroundVariant
                    d > 0 -> KOiLColors.PriceUp
                    else -> KOiLColors.PriceDown
                }
                val label = when {
                    stranded -> stringResource(R.string.koil_home_price_stranded)
                    d != null && d > 0 ->
                        stringResource(R.string.koil_home_price_up, NumberFormat.measure(kotlin.math.abs(d)))
                    d != null ->
                        stringResource(R.string.koil_home_price_down, NumberFormat.measure(kotlin.math.abs(d)))
                    else -> ""
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.koil_pdb_main_label_year, priceDate),
                        fontSize = KOiLType.CaptionXLarge,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                        maxLines = 1,
                    )
                    Spacer(Modifier.weight(1f))
                    if (label.isNotEmpty()) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = label,
                            fontSize = KOiLType.CaptionXLarge,
                            fontWeight = if (stranded) FontWeight.Normal else FontWeight.Medium,
                            color = tone,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** Right column's three rows: grade (left) + price (right) + change badge (far right), the badges' right edges collinear. */
@Composable
private fun HomeQuoteRow(
    tag: String,
    price: Double?,
    modifier: Modifier = Modifier,
) {
    val priceText = price?.let { NumberFormat.measure(it) } ?: "--"
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MiuixTheme.colorScheme.onBackgroundVariant.copy(alpha = 0.055f))
            // The right column is only ~184dp wide. Packing "grade + a 20sp price + a change badge" into one row squeezes
            // a 12sp badge down to an arrow only (all three rows 95#/98#/0# measured clipped on device).
            // So the right column carries no change here — the change stays in the main cell only; the right column says only "which grade, what price",
            // the price returns to 20sp and the padding to 10dp, with only two items per row and ~30dp of spare width.
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FuelTag(tag)
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = "¥",
                // In the same proportion as the number: 11.5sp / 21sp = 0.55 (the old 11/20 was 0.55 too),
                // changing only the number without the symbol would instantly look top-heavy.
                fontSize = KOiLType.CaptionXLarge,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onBackground,
                modifier = Modifier
                    .alignByBaseline()
                    .padding(end = 2.dp),
            )
            Text(
                text = priceText,
                // 20 → 21sp (half a tier of DisplayLarge): only one step up from the 4-grid era,
                // leaving ~11dp above and below in the 44.67dp row height, so it neither touches the corner radius nor overtakes the main cell's 48sp.
                fontSize = KOiLType.DisplayLarge,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.3).sp,
                color = MiuixTheme.colorScheme.onBackground,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.alignByBaseline(),
            )
        }
    }
}

/**
 * Adjustment forecast card: card head (title + window time + suggestion pill) → mechanism forecast → data as-of.
 *
 * The whole card is one layer of glass: it used to hold an emphasis block with a tinted rounded background and a 4dp bar on the left,
 * which with the surrounding padding became a "frame within a frame"; the tinted block, the corners and the bar are all gone now and the content sits
 * directly in the card body, with emphasis carried by the text colour and the badges. All data comes from AddUiState.
 */
@Composable
private fun PriceForecastCard(uiState: AddUiState) {
    val accent = MiuixTheme.colorScheme.primary
    Column(
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 13.dp, bottom = 16.dp),
    ) {
        // Adjustment window hint (aligned with the web version's three parts: expected change yuan/tonne · equivalent yuan/litre · suggestion)
        // Shown or hidden by the settings page's "price-adjustment window reminder" switch (on shows it, off hides it)
        if (uiState.showPriceAdjust) {
            val nextDate = uiState.nextAdjustDate
            val forecast = uiState.forecastAmount
            val perLiter = uiState.perLiterEquivalent
            val rising = forecast != null && forecast > 0
            // The stranded judgement must come before the suggestion: stranded depends on eiaSource + direction and used to sit inside the forecast != null
            // block, so the suggestion saw only the up / down states and wrongly showed "suggest waiting for a drop" when stranded.
            val eiaSource = uiState.forecastSource != SourceCodes.TENCENT
            val direction = forecast?.let { forecastDirection(it) }
            // The pill is decided by forecastAdvice(), not by the sign of the number: the single-day source gets DIRECTION_ONLY and no
            // "fill up soon / fill up after the drop" claim, because a one-day move is not a statement about the round. Keeping this
            // separate from `stranded` also keeps the STRANDED branch mechanism-only -- its card-head string reads "mechanism forecast".
            val advice = forecastAdvice(uiState.forecastSource, forecast)
            val stranded = advice == ForecastAdvice.STRANDED
            val singleDay = advice == ForecastAdvice.DIRECTION_ONLY
            // A failed estimate does not drive the suggestion — historical changes do not predict the next direction (the causality does not hold), so no badge of any kind;
            // with forecast == null the area below shows one of two empty states by cause: no FX rate shows "fetching FX", otherwise nothing
            val suggestion = when (advice) {
                ForecastAdvice.NONE -> ""
                ForecastAdvice.STRANDED -> stringResource(R.string.koil_add_suggest_stranded)
                ForecastAdvice.FILL_EARLY -> stringResource(R.string.koil_add_suggest_early)
                ForecastAdvice.FILL_AFTER_DROP -> stringResource(R.string.koil_add_suggest_wait)
                ForecastAdvice.DIRECTION_ONLY -> stringResource(R.string.koil_add_suggest_reference)
            }
            // The conclusion colour follows the change, the same basis as the 2×2 badges and the trend chart: up red, down green, stranded grey.
            // Urgency no longer takes the body colour; it goes to the dot after the title (orange within 3 days, else grey) and the "consider refuelling early" text.
            val conclusionColor = when {
                stranded -> MiuixTheme.colorScheme.onBackgroundVariant
                rising -> KOiLColors.PriceUp
                else -> KOiLColors.PriceDown
            }
            // The pill carries a conclusion only on the mechanism source. DIRECTION_ONLY is not a conclusion, so it takes the same
            // neutral grey as STRANDED instead of borrowing the up / down colour: a grey "direction only" cannot be read as "prices
            // will move this round". The head line keeps its direction colour -- it is labelled "1-day ref." and that is a direction.
            val suggestionColor = if (singleDay) MiuixTheme.colorScheme.onBackgroundVariant else conclusionColor
            val textColor = conclusionColor
            // Card head: title on the left, suggestion badge on the right — the badge is this round's conclusion and belongs in the most visible place
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Isomorphic with "latest fuel price": a 22dp icon slot + 8dp gap, the title sharing the same x origin as other card heads
                Icon(
                    imageVector = KOiLIcons.Timer,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.koil_add_forecast_title),
                    fontSize = KOiLType.Title,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // The window time follows the title (a dot + "MM-dd 24:00") and reads as one sentence with it;
                // the former separate "next adjustment window …" line has been removed
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(MiuixTheme.colorScheme.onBackground),
                )
                Spacer(Modifier.width(6.dp))
                // The same size / colour tier as the title: read as one sentence "adjustment forecast 12-10".
                // "24:00" is identical every round (effective at 24:00 on the window day), so writing it is mere repetition and it is dropped, keeping the date only.
                    // The same size / colour tier as the title: read as one sentence "adjustment forecast 12-10".
                    // "24:00" is identical every round (effective at 24:00 on the window day), so writing it is mere repetition and it is dropped, keeping the date only.
                    // With no window day known this reads "adjustment forecast pending" instead: the sentence stays complete and no invented date is shown.
                    Text(
                        text = nextDate?.let { if (it.length >= 5) it.substring(5) else it }
                            ?: stringResource(R.string.koil_add_forecast_window_pending),
                    fontSize = KOiLType.Title,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onBackground,
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                if (suggestion.isNotEmpty()) {
                    Spacer(Modifier.width(10.dp))
                    // The same glass pill as "re-validate", only with the text colour switched to the suggestion colour
                    KOiLGlassCapsule(
                        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = suggestion,
                            fontSize = KOiLType.CaptionLarge,
                            fontWeight = FontWeight.Medium,
                            color = suggestionColor,
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            KOiLHorizontalDivider()
            Spacer(Modifier.height(12.dp))
            if (forecast != null) {
                // The head line gives the conclusion ("mechanism forecast: up about X yuan/tonne"), followed by the data as-of line;
                // the disclaimer is merged into the brackets at the end of the data as-of line, no longer taking a line of its own.
                // The official stranded threshold: |change| < 50 yuan/tonne means no adjustment this round. Without a separate branch it would show
                // "expected down about 0 yuan/tonne" or "expected up about 47 yuan/tonne" and the user would expect a change while the notice says "no change"
                val headRes = when {
                    stranded -> R.string.koil_add_forecast_mech_stranded
                    eiaSource && direction == ForecastDirection.UP -> R.string.koil_add_forecast_mech_up
                    eiaSource -> R.string.koil_add_forecast_mech_down
                    rising -> R.string.koil_add_forecast_single_up
                    else -> R.string.koil_add_forecast_single_down
                }
                // The equivalent value's direction must share the source with headRes: the EIA source carries a direction vector (stranded included),
                // the Tencent source has only up / down. Looking only at rising (forecast > 0) would, when stranded,
                // produce "mechanism forecast: stranded" + "equivalent up" contradicting each other.
                // Stranded shows no equivalent: under 50 yuan/tonne the equivalent is below 0.04 yuan/litre, which rounds to 0.00.
                val perLiterRes = when {
                    // Stranded shows no equivalent: under 50 CNY/tonne it is below 0.04 CNY/litre, which rounds to 0.00.
                    // The single-day source is suppressed for the same reason one level up: a daily tick of 8 CNY/tonne converts to
                    // "≈ 0.01 ¥/L", and printing that number beside a "direction only" pill reads as a real per-litre move.
                    stranded || singleDay -> null
                    eiaSource && direction == ForecastDirection.UP -> R.string.koil_add_forecast_per_liter_up
                    eiaSource -> R.string.koil_add_forecast_per_liter_down
                    rising -> R.string.koil_add_forecast_per_liter_up
                    else -> R.string.koil_add_forecast_per_liter_down
                }
                val perLiterText = if (perLiterRes != null && perLiter != null) {
                    stringResource(perLiterRes, kotlin.math.abs(perLiter))
                } else {
                    ""
                }
                Text(
                    text = stringResource(
                        headRes,
                        kotlin.math.abs(forecast).toInt().toString(),
                    ) + perLiterText,
                    fontSize = KOiLType.BodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = textColor,
                )
                if (eiaSource) {
                    // The sample day count is always shown: a full window says "10 trading days counted" too,
                    // showing it only below 10 would make a full window look like a final value without a sample label.
                    // The footnote keeps only two facts: the data's as-of day and how many trading days are counted, with the disclaimer appended.
                    val meta = buildList {
                        uiState.forecastDataDate?.let {
                            add(
                                stringResource(
                                    R.string.koil_add_forecast_as_of,
                                    it.takeLast(5),
                                ),
                            )
                        }
                        uiState.forecastSampleDays?.let {
                            add(stringResource(R.string.koil_add_forecast_sample, it))
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = meta.joinToString(
                            stringResource(R.string.koil_add_forecast_meta_sep),
                        ) + stringResource(R.string.koil_add_forecast_caveat_inline),
                        fontSize = KOiLType.BodySmall,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                } else {
                    // Without EIA there is no "as of" line, but the disclaimer still has to appear, as a final paragraph of its own
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = stringResource(R.string.koil_add_forecast_caveat),
                        fontSize = KOiLType.BodySmall,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
                if (uiState.forecastFxStale) {
                    // The FX cache is over 90 days old: the value is still given (bounded is better than none) but the data's age is told honestly
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.koil_add_forecast_fx_stale),
                        fontSize = KOiLType.BodySmall,
                        color = MiuixTheme.colorScheme.onBackgroundVariant,
                    )
                }
            } else if (uiState.forecastFxMissing) {
                // Kept apart from the ordinary "to be checked": this is the FX rate not fetched, not both EIA and Tencent being down
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.koil_add_forecast_fx_pending),
                    fontSize = KOiLType.CaptionLarge,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            } else if (uiState.forecastCollectingDays != null) {
                // The window is too young to compare (an adjustment just landed and EIA's T+1 series plus its ~3-day batch lag
                // leave the first days empty). Say so with the count instead of showing a daily tick as the round's answer:
                // this is the honest replacement for the single-day fallback that used to appear for those 1-3 days.
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.koil_add_forecast_collecting, uiState.forecastCollectingDays),
                    fontSize = KOiLType.CaptionLarge,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
            }
        }
    }
}

/**
 * The forecast refresh glyph: turns while [active], still otherwise.
 *
 * The rotation lives in its own composable so a spin re-composes this icon alone. Reading the angle at the page level would
 * invalidate the whole screen every frame, and the home page is one large composable - cheap for one icon, expensive there.
 *
 * The icon turns rather than being swapped for a progress ring: there is no progress to report on a request of unknown
 * length, and a ring that sits still reads as stuck. It also is not tinted down while busy - something that is moving is
 * already legible as "working", and dimming it works against that.
 */
@Composable
private fun ForecastRefreshIcon(active: Boolean, contentDescription: String) {
    // Created only while busy: idle costs no animation at all, and the transition is torn down with the state
    val angle = if (active) {
        rememberInfiniteTransition(label = "forecastSpin").animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(durationMillis = 900, easing = LinearEasing)),
            label = "forecastSpinAngle",
        ).value
    } else {
        0f
    }
    Icon(
        imageVector = KOiLIcons.Refresh,
        contentDescription = contentDescription,
        tint = MiuixTheme.colorScheme.onSurface,
        modifier = Modifier
            .size(28.dp)
            .rotate(angle),
    )
}
