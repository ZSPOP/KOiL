package com.llpop.koil.ui.screen


import android.util.Log
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import com.llpop.koil.ui.component.groupedCardItems
import com.llpop.koil.ui.component.CardItem
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import top.yukonga.miuix.kmp.basic.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.key
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.DisposableEffect
import com.llpop.koil.R
import com.llpop.koil.ui.component.KOiLFormSheet
import com.llpop.koil.ui.component.GlassDialogTextButton
import com.llpop.koil.ui.component.pageScrollModifiers
import com.llpop.koil.ui.component.KOiLScreenScaffold
import com.llpop.koil.ui.component.pageContentPadding
import androidx.compose.ui.input.pointer.pointerInput
import com.llpop.koil.ui.screen.settings.SettingsViewModel
import com.llpop.koil.ui.screen.settings.SyncViewModel
import com.llpop.koil.ui.theme.KOiLColors
import org.koin.androidx.compose.koinViewModel
import org.koin.core.context.GlobalContext
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.SnackbarDuration
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.llpop.koil.util.CrashReporter
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import com.llpop.koil.ui.theme.KOiLType
import com.llpop.koil.ui.theme.KOiLLineHeight
import com.llpop.koil.data.update.UpdateChannelIssue
import com.llpop.koil.data.update.updateChannelIssue
import com.llpop.koil.data.update.UpdateChecker
import com.llpop.koil.ui.component.KOiLSpace
import com.llpop.koil.ui.component.rememberSnackbar
import com.llpop.koil.ui.component.blur.rememberBlurBackdrop
import com.llpop.koil.ui.component.icons.KOiLIcons



/**
 * Settings page (M4: all 14 settings implemented)
 */
@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    bottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
    onOpenDiagnostics: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    onOpenMore: () -> Unit = {},
    viewModel: SettingsViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // Global focus management + input-tap flag (used for "tapping outside an input collapses and submits", no coordinate math needed)
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val tappedOnField = remember { mutableStateOf(false) }
    // Data import / export dialog switches: shared by the cloud-sync card and the dialog at the tail of the main function, declared at page level (lifted during the M-07 split)
    val showDataIoDialog = remember { mutableStateOf(false) }
    // WebDAV config dialog: the entry is the row under "export & backup", no longer stuffed into the sync panel
    val showWebDavDialog = remember { mutableStateOf(false) }
    // EIA config dialog: the switch moved inside, so the row only opens this (same shape as the cloud-config row)
    val showEiaDialog = remember { mutableStateOf(false) }

    val importLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let { viewModel.previewCsv(it) } }

    val backupLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let { viewModel.importBackup(it) } }


    // Notification permission linkage — always shown off when not granted; tapping first requests; a denial keeps it off + hint
    val context = LocalContext.current
    var pushPermissionGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    // The user tapped the switch wanting it on but it is not granted → jump to the system notification settings and wait for the return; if ON_RESUME sees it granted, turn the switch on automatically
    var pendingOpenPush by remember { mutableStateOf(false) }
    // The "app update" channel may be turned off on the system side, or merely muted — neither pops a banner,
    // and the app's own switch cannot tell which, so the subtitle states which one it is
    var channelIssue by remember {
        mutableStateOf(updateChannelIssue(context))
    }
    // Refresh permission state on returning to the foreground (the user may have changed notification / location permissions in system settings)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                pushPermissionGranted =
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
                channelIssue = updateChannelIssue(context)
                // After returning from the system notification settings with the grant, turn the push switch on automatically (the user just expressed the intent "I want it on")
                if (pushPermissionGranted && pendingOpenPush) {
                    pendingOpenPush = false
                    viewModel.setNotifyEnabled(true)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        // Run a fake-effective-date maintenance sweep once when the page opens. It is already decoupled from the status refresh: it has its own re-entry guard,
        // waits for the first-frame data to land before touching the database, no longer holds the status-refresh lock, and does not delay the "price database" card's first frame.
        viewModel.runPriceDbMaintenanceOnce()
        viewModel.loadEiaApiKey()
    }

    val pageBackdrop = rememberBlurBackdrop()
    val listState = rememberLazyListState()
    KOiLScreenScaffold(
        title = stringResource(R.string.koil_set_title),
        modifier = modifier,
        backdrop = pageBackdrop,
        listState = listState,
    ) { innerPadding, topPadding, scrollBehavior, pageBackdrop ->
        val priceDbStatus by viewModel.priceDbStatus.collectAsStateWithLifecycle()
        val eiaKey by viewModel.eiaApiKey.collectAsStateWithLifecycle()
        val eiaEnabled by viewModel.eiaEnabled.collectAsStateWithLifecycle()
        val eiaLoaded by viewModel.eiaLoaded.collectAsStateWithLifecycle()
        val eiaProbe by viewModel.eiaProbe.collectAsStateWithLifecycle()

        // The crash-log state is hoisted outside the list: both the about section (a LazyListScope extension) and the log status item read it
        val crashContext = LocalContext.current
        var showCrashDialog by remember { mutableStateOf(false) }
        var crashLogText by remember { mutableStateOf("") }
        var crashCount by remember { mutableIntStateOf(0) }
        // The dialog shows one crash at a time (new → old), crashIndex points at the current one
        var crashEntries by remember { mutableStateOf<List<String>>(emptyList()) }
        var crashIndex by remember { mutableIntStateOf(0) }
        val crashClearedText = stringResource(R.string.koil_set_crash_cleared)
        val crashExportOkText = stringResource(R.string.koil_set_crash_export_ok)
        val crashExportFailText = stringResource(R.string.koil_set_crash_export_fail)
        val crashScope = rememberCoroutineScope()
        // Crash-log action results go through the global Snackbar
        // Clearing is a one-line confirmation (4s); exporting carries a file path worth reading (10s, with the ×)
        val crashSnackbar = rememberSnackbar()
        val crashSnackbarLong = rememberSnackbar(
            duration = SnackbarDuration.Long,
            withDismissAction = true,
        )
        val syncVm: SyncViewModel = koinViewModel()
        val syncUi by syncVm.uiState.collectAsStateWithLifecycle()

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .pageScrollModifiers(
                    enableScrollEndHaptic = true,
                    showTopAppBar = true,
                    topAppBarScrollBehavior = scrollBehavior,
                )
                .imePadding()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        val up = waitForUpOrCancellation()
                        if (up != null) {
                            if (!tappedOnField.value) {
                                focusManager.clearFocus()
                            }
                            tappedOnField.value = false
                        }
                    }
                },
            overscrollEffect = null,
            contentPadding = pageContentPadding(innerPadding, extraBottom = bottomPadding),
        ) {
            // Top inset that clears the TopAppBar (including the status bar, heights linked when collapsing)

            // ===== General settings: appearance, entry, interaction and thresholds all live on the second-level page =====
            if (uiState.loaded) {
                item { SmallTitle(text = stringResource(R.string.koil_set_section_preset)) }
                groupedCardItems(
                    keyPrefix = "settings_more",
                    outerBottomPadding = 12.dp,
                    items = listOf(
                        CardItem("more_entry") {
                            SettingRow(
                                title = stringResource(R.string.koil_set_more),
                                subtitle = stringResource(R.string.koil_set_more_sub),
                                value = "",
                                onClick = onOpenMore,
                            )
                        },
                    ),
                )
            }

            // ===== Message push: managed app-wide in one place (master switch + price-adjustment reminder) =====
            if (uiState.loaded) {
                item { SmallTitle(text = stringResource(R.string.koil_set_section_notify)) }
            }
            groupedCardItems(
                keyPrefix = "settings_notify",
                outerBottomPadding = 12.dp,
                items = buildList {
                    if (uiState.loaded) {
                        // The "system notifications" master switch: the price-adjustment and new-version reminders share the system notification permission,
                        // one switch governs both ends (channels stay independent, the user can still turn one channel off in the system settings)
                        // The same disease as blur: notifyEnabled defaults to true, so an existing user who had turned it off sees an "on→off" flash on a cold start
                        add(CardItem("notify") {
                            SettingSwitchRow(
                                title = stringResource(R.string.koil_set_notify),
                                subtitle = when (channelIssue) {
                                    UpdateChannelIssue.Disabled ->
                                        stringResource(R.string.koil_set_notify_sub_channel_off)
                                    UpdateChannelIssue.Quiet ->
                                        stringResource(R.string.koil_set_notify_sub_channel_quiet)
                                    UpdateChannelIssue.None ->
                                        stringResource(R.string.koil_set_notify_sub)
                                },
                                checked = uiState.notifyEnabled && pushPermissionGranted,
                                onCheckedChange = { on ->
                                    if (on) {
                                        if (pushPermissionGranted) {
                                            viewModel.setNotifyEnabled(true)
                                        } else {
                                            // HyperOS silently rejects a runtime request after the notification permission is denied → jump straight to the system notification settings,
                                            // and after the user enables it and returns to the app (ON_RESUME) the switch is turned on automatically; the jump uses NEW_TASK + a fallback for safety
                                            pendingOpenPush = true
                                            openNotificationSettings(context)
                                        }
                                    } else {
                                        viewModel.setNotifyEnabled(false)
                                    }
                                },
                            )
                        })
                        if (!pushPermissionGranted) {
                            add(CardItem("notifyDenied") {
                                Text(
                                    text = stringResource(R.string.koil_set_notify_denied),
                                    fontSize = KOiLType.CaptionLarge,
                                    lineHeight = KOiLLineHeight.LineFourteen,
                                    color = KOiLColors.Warning,
                                    modifier = Modifier
                                        .padding(horizontal = KOiLSpace.CardInset)
                                        .offset(y = (-3).dp)
                                        .clickable { openNotificationSettings(context) },
                                )
                            })
                        }
                        // The price-adjustment reminder used to sit in the "price data" section, two sections away from the master switch — to turn the reminder off the user had to find the right section;
                        // moved under the master switch so "master switch / one of its branches" is visible within one cell
                        add(CardItem("priceAlert") {
                            SettingSwitchRow(
                                title = stringResource(R.string.koil_set_price_alert),
                                subtitle = stringResource(R.string.koil_set_price_alert_sub),
                                checked = uiState.priceAlert,
                                onCheckedChange = viewModel::setPriceAlert,
                            )
                        })
                        // The show / hide switch for the home page's "this month / last month fuel cost" two columns: the user explicitly asked for it in the "message push" group,
                        // right after the price-adjustment reminder. It involves neither notifications nor permissions, purely a home-page display item, so it carries no permission linkage
                        add(CardItem("homeMonthSpend") {
                            SettingSwitchRow(
                                title = stringResource(R.string.koil_set_home_month_spend),
                                subtitle = stringResource(R.string.koil_set_home_month_spend_sub),
                                checked = uiState.homeMonthSpend,
                                onCheckedChange = viewModel::setHomeMonthSpend,
                            )
                        })
                    }
                },
            )

            // ===== Price database: status card + data sources (the reminder has moved to "message push") =====
            // The whole group hangs on the statsLoaded gate: it enters only with light and heavy fields both complete, avoiding a cold start that paints
            // an "V—— / 0 records" empty shell first and fills the data in item by item (the title is gated too, or there is "a title while the card is not there").
            if (priceDbStatus.statsLoaded) {
                item { SmallTitle(text = stringResource(R.string.koil_set_section_price_db)) }

                // The data card (price / progress / grid / update now) has moved up to the home page;
                // the settings page keeps only the maintenance card for "how to maintain this library".
                // Maintenance card: diagnostics entry / auto-update / API key — about "how to maintain this library"
                groupedCardItems(
                    keyPrefix = "settings_source_rows",
                    outerBottomPadding = 12.dp,
                    items = buildList {
                        add(CardItem("rows") { PriceDbRowsSection(viewModel, uiState, onOpenDiagnostics) })
                        if (eiaLoaded) {
                            add(CardItem("eia") {
                                SettingRow(
                                    title = stringResource(R.string.koil_set_eia_key_title),
                                    subtitle = stringResource(R.string.koil_set_eia_key_sub),
                                    value = "",
                                    onClick = { showEiaDialog.value = true },
                                    holdDownState = showEiaDialog.value,
                                    // Same capsule + chevron as the cloud-config row: the switch moved into the dialog,
                                    // so what is left here is "what is the state" and "there is more behind this".
                                    endContent = {
                                        EiaStatusBadge(
                                            status = eiaRowStatusOf(
                                                enabled = eiaEnabled,
                                                keySet = eiaKey.isNotBlank(),
                                                probe = eiaProbe,
                                            ),
                                        )
                                    },
                                )
                            })
                        }
                        // Auto update last: with API（EIA）now a link row, the two arrow rows sit next to each other
                        // and the only switch sits at the end of the card instead of splitting them.
                        add(CardItem("auto") { PriceDbAutoUpdateRow(viewModel, uiState) })
                        // The card face no longer pins the "sync source: …" raw snapshot string:
                        // that string is a Chinese key hard-concatenated in code (anchor: / today's price:, plus internal markers like "(date lagging)"),
                        // unreadable and unlocalizable on the traditional Chinese / English UI; the same information is already split per source with badges on the "diagnostics & sync" page.
                    },
                )
            }

            item {
                // —— Crash-log status: refreshed on the first frame and every time the dialog opens (exporting / clearing then reopening also gets the latest value) ——
                LaunchedEffect(showCrashDialog) {
                    crashLogText = withContext(Dispatchers.IO) { CrashReporter.readLogs(crashContext) }
                    // The count is taken from the very list the dialog pages through. Counting on its own split the whole
                    // text and rebuilt every entry just to read its size, on the main thread, while the list had already
                    // done that same split on IO: same value, one less split, and the count can no longer disagree with
                    // the list it labels.
                    crashEntries = withContext(Dispatchers.IO) { CrashReporter.readEntries(crashContext) }
                    crashCount = crashEntries.size
                    crashIndex = 0
                }

                // ===== Data and sync =====
                // Entries pair up as "fuel records / full backup / price history" in three groups;
                // ungrouped, the 6 rows look identical and the user must read every subtitle to know which pair goes together.
                SmallTitle(
                    text = stringResource(R.string.koil_set_section_data),
                    insideMargin = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            // ===== Data and sync: export entry / cloud-sync switch / cloud-sync panel =====
            groupedCardItems(
                keyPrefix = "settings_data",
                outerBottomPadding = 12.dp,
                items = buildList {
                    add(CardItem("dataIo") {
                        SettingRow(
                            title = stringResource(R.string.koil_set_data_io_title),
                            subtitle = stringResource(R.string.koil_set_data_io_sub),
                            value = "",
                            onClick = { showDataIoDialog.value = true },
                            holdDownState = showDataIoDialog.value,
                        )
                    })
                    add(CardItem("webDav") {
                        SettingRow(
                            title = stringResource(R.string.koil_sync_cloud_config_title),
                            subtitle = stringResource(R.string.koil_sync_cloud_config_sub),
                            value = "",
                            onClick = { showWebDavDialog.value = true },
                            holdDownState = showWebDavDialog.value,
                            // The status badge always shows on this row: grey when unconfigured, blue when usable.
                            // Not rendered before the config has been read back from storage, otherwise the first frame flashes "not configured"
                            endContent = if (syncUi.loaded) ({
                                SyncStatusBadge(healthy = syncUi.verified, configured = syncUi.configured)
                            }) else null,
                        )
                    })
                    if (syncUi.loaded) {
                        add(CardItem("syncSwitch") {
                            SettingSwitchRow(
                                title = stringResource(R.string.koil_sync_switch),
                                subtitle = stringResource(R.string.koil_sync_switch_sub),
                                checked = syncUi.enabled,
                                onCheckedChange = { on ->
                                    // No longer passing the default value down as a draft: the effective config is backed by SyncConfig in the data layer,
                                    // the default value is never written to disk. The switch only handles "on / off + trigger one sync".
                                    //
                                    // Turning it on while unconfigured = the switch lights up and nothing happens (the silence the old version was most criticized for):
                                    // the switch is a controlled component (checked = syncUi.enabled), so not calling here just bounces back.
                                    // The off direction is always allowed — including when "turned on but the password will not decrypt", so the user can turn it off.
                                    when {
                                        !on -> syncVm.setEnabled(false)      // the off direction is always allowed
                                        // Never configured: treat this tap as "go configure"
                                        !syncUi.configured -> showWebDavDialog.value = true
                                        // Configured: always test before turning on, even when this configuration was verified before.
                                        // The switch is a remembered state; a "verified" marker only says it worked once, and after the
                                        // credentials change on the server side the switch would light up while every push fails silently.
                                        // One PROPFIND per turn-on is cheap, and it makes "lit" mean "reachable right now".
                                        else -> syncVm.testAndEnable()
                                    }
                                },
                                trailingContent = null,
                                titleTrailing = null,
                            )
                        })
                    }
                    // Exposed only while the switch is on: the config entry is already its own "cloud config" row,
                    // and with two buttons bound to fail plus a red line when unconfigured it only scares people; that fallback is no longer needed
                    if (syncUi.enabled) {
                        add(CardItem("syncPanel") {
                            SyncPanelBody()
                        })
                    }
                },
            )

            // ===== About and support (complete section) =====
            // Version, update check and diagnostics gathered in one place; the group's bottom gap comes from groupedCardItems' outerBottomPadding.
            aboutSection(
                crashCount = crashCount,
                onOpenCrashLog = { showCrashDialog = true },
                onOpenAbout = onOpenAbout,
                crashDialogOpen = showCrashDialog,
            )
        }

        // The WebDAV config dialog hangs at page level: the sync panel may be entirely unrendered because the switch is off,
        // and if the dialog followed the panel, turning the switch off would make the "WebDAV" row open nothing.
        if (showEiaDialog.value) {
            EiaConfigDialog(onDismiss = { showEiaDialog.value = false })
        }

        if (showWebDavDialog.value) {
            WebDavConfigDialog(
                tappedOnField = tappedOnField,
                onDismiss = { showWebDavDialog.value = false },
            )
        }

        if (showDataIoDialog.value) {
            // The same shape as the edit / back-entry card: bottom sheet, a round × at the top left, centred title,
            // row nodes still span the panel width (insideMargin 0), and the panel clips its own corners for the full-width highlight.
            KOiLFormSheet(
                show = true,
                onDismissRequest = { showDataIoDialog.value = false },
                // The title matches the entry row's name, so the sheet itself says "which actions these are";
                // the content then does not repeat a big title at the top.
                title = stringResource(R.string.koil_set_data_io_title),
            ) {
                // Row padding 24/12: the horizontal 24 is the text indent while the row node still spans the panel width,
                // so the highlight is full width; the vertical 12 gives a row height that fits the 4 options on one screen without them sticking together.
                val rowMargin = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
                // —— CSV section: human-readable, Excel can open it ——
                DataIoDialogItem(
                    insideMargin = rowMargin,
                    icon = KOiLIcons.Forward,
                    title = stringResource(R.string.koil_set_export_records),
                    onClick = {
                        showDataIoDialog.value = false
                        viewModel.exportCsv()
                    },
                )
                DataIoDialogItem(
                    dividerAbove = true,
                    insideMargin = rowMargin,
                    icon = KOiLIcons.Import,
                    title = stringResource(R.string.koil_set_import_records),
                    onClick = {
                        showDataIoDialog.value = false
                        importLauncher.launch(arrayOf("text/csv", "*/*"))
                    },
                )

                // —— JSON section: the whole package, only this app can restore it ——
                DataIoDialogItem(
                    dividerAbove = true,
                    insideMargin = rowMargin,
                    icon = KOiLIcons.Backup,
                    title = stringResource(R.string.koil_set_backup),
                    onClick = {
                        showDataIoDialog.value = false
                        viewModel.exportBackup()
                    },
                )
                DataIoDialogItem(
                    dividerAbove = true,
                    insideMargin = rowMargin,
                    icon = KOiLIcons.MoveFile,
                    title = stringResource(R.string.koil_set_restore),
                    onClick = {
                        showDataIoDialog.value = false
                        backupLauncher.launch(arrayOf("application/json", "*/*"))
                    },
                )
                // Cancel: horizontal 24, top 12. The sheet can also be dismissed by tapping outside, pulling down or back,
                // this is a clear exit for "I do not want to choose any".
                GlassDialogTextButton(
                    text = stringResource(R.string.koil_common_cancel),
                    onClick = { showDataIoDialog.value = false },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp, start = 24.dp, end = 24.dp),
                )
            }
        }

        if (showCrashDialog) {
            // The crash log now uses GlassBottomSheet (the same shell as back-entry, sync conflict and the other sheets):
            // the body limits its own height and scrolls, the action bar stays pinned at the bottom, no scrolling through the whole stack to reach "clear / export".
            KOiLFormSheet(
                show = true,
                onDismissRequest = { showCrashDialog = false },
                title = stringResource(R.string.koil_set_crash_log),
                bottomAction = {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(KOiLSpace.RowGap),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (crashLogText.isNotBlank()) {
                            GlassDialogButton(
                                onClick = {
                                    crashScope.launch {
                                        CrashReporter.clear(crashContext)
                                        crashLogText = ""
                                        crashCount = 0
                                        crashEntries = emptyList()
                                        crashIndex = 0
                                        crashSnackbar(crashClearedText)
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                role = GlassDialogButtonRole.Normal,
                            ) {
                                Text(
                                    text = stringResource(R.string.koil_set_crash_clear),
                                    style = MiuixTheme.textStyles.button,
                                )
                            }
                        }
                        GlassDialogButton(
                            onClick = {
                                crashScope.launch {
                                    val ok = withContext(Dispatchers.IO) { CrashReporter.exportToDownloads(crashContext) }
                                    crashSnackbarLong(if (ok) crashExportOkText else crashExportFailText)
                                }
                            },
                            modifier = Modifier.weight(1f),
                            enabled = crashLogText.isNotBlank(),
                            role = GlassDialogButtonRole.Normal,
                        ) {
                            Text(
                                text = stringResource(R.string.koil_set_crash_export),
                                style = MiuixTheme.textStyles.button,
                            )
                        }
                    }
                },
            ) {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    if (crashLogText.isBlank() || crashEntries.isEmpty()) {
                        Text(
                            text = stringResource(R.string.koil_set_crash_none),
                            fontSize = KOiLType.Body,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                        )
                    } else {
                        // One crash at a time (new → old), paging within the page; the body limits its own height and scrolls
                        val current = crashEntries.getOrNull(crashIndex.coerceIn(0, crashEntries.lastIndex))
                            ?: crashLogText
                        val entryScroll = rememberScrollState()
                        LaunchedEffect(crashIndex) { entryScroll.scrollTo(0) }
                        Text(
                            // plurals can only use pluralStringResource: stringResource only accepts R.string,
                            // passing R.plurals is a direct lint Error (ResourceType)
                            text = pluralStringResource(
                                R.plurals.koil_set_crash_count,
                                crashEntries.size,
                                crashEntries.size,
                            ),
                            fontSize = KOiLType.BodySmall,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 340.dp)
                                .verticalScroll(entryScroll),
                        ) {
                            Text(
                                text = current,
                                fontSize = KOiLType.CaptionLarge,
                                lineHeight = KOiLLineHeight.LineFourteen,
                                color = MiuixTheme.colorScheme.onBackgroundVariant,
                            )
                        }
                        // The paging row: ‹ older · x / y · newer › (the list runs new → old, the left arrow points older)
                        if (crashEntries.size > 1) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                IconButton(
                                    onClick = { crashIndex = (crashIndex + 1).coerceAtMost(crashEntries.lastIndex) },
                                    enabled = crashIndex < crashEntries.lastIndex,
                                ) {
                                    Icon(
                                        imageVector = KOiLIcons.ChevronBack,
                                        contentDescription = stringResource(R.string.koil_set_crash_older),
                                        tint = MiuixTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                                Text(
                                    text = stringResource(
                                        R.string.koil_set_crash_position,
                                        crashIndex + 1,
                                        crashEntries.size,
                                    ),
                                    fontSize = KOiLType.BodySmall,
                                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                )
                                IconButton(
                                    onClick = { crashIndex = (crashIndex - 1).coerceAtLeast(0) },
                                    enabled = crashIndex > 0,
                                ) {
                                    Icon(
                                        imageVector = KOiLIcons.ChevronForward,
                                        contentDescription = stringResource(R.string.koil_set_crash_newer),
                                        tint = MiuixTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }

        // Export / backup / import results are no longer consumed here: the root host owns that single subscription
        // (see MainScreen). Two page-level collectors showed the same message twice whenever both pages were composed.
    }

    // Province selection dialog

    // The import preview dialog is rendered by MainScreen's root host, outside the page's recording layer,
    // its sampling source reuses the outer whole-page backdrop, so no CompositionLocal is needed here.
    ImportPreviewDialog(viewModel)
}

// ===== Components =====
// ===== About section =====

/** Check entries are gathered in data.update.UpdateChecker (the silent cold-start check and the manual check share one channel) */

/**
 * The "last check" relative time (just now / 12 minutes ago / 3 hours ago / 2 days ago).
 * Returns null when never checked (0) or the clock runs backwards, the caller falls back to the default subtitle.
 */

/**
 * The "about and support" block (crash log / about KOiL, two rows stacked), producing the lazy items directly
 * as a LazyListScope extension; the group's bottom gap uniformly uses groupedCardItems' outerBottomPadding, no hand-written CardSegment any more.
 */
fun LazyListScope.aboutSection(
    crashCount: Int,
    onOpenCrashLog: () -> Unit,
    onOpenAbout: () -> Unit,
    /** Whether the crash-log dialog is open on this row: while open the row keeps its pressed highlight, so which row was tapped is never lost */
    crashDialogOpen: Boolean = false,
) {
    item {
        SmallTitle(
            // The two words "about" are left to the row title (about KOiL), the group name becomes "other",
            // otherwise the screen shows "about" → "about KOiL", two levels with the same name
            text = stringResource(R.string.koil_set_other),
            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        )
    }
    groupedCardItems(
        keyPrefix = "about_app",
        outerBottomPadding = 12.dp,
        items = listOf(
            // The crash log folds into "other", above "about KOiL"; the former "diagnostics" group is withdrawn
            CardItem("crashLog") {
                SettingRow(
                    title = stringResource(R.string.koil_set_crash_log),
                    subtitle = stringResource(R.string.koil_set_crash_log_sub),
                    value = if (crashCount > 0) pluralStringResource(R.plurals.koil_set_crash_count, crashCount, crashCount) else "",
                    onClick = onOpenCrashLog,
                    holdDownState = crashDialogOpen,
                )
            },
            CardItem("about") {
                // The red dot only looks at "is there a new version", unaffected by the "system notifications" switch:
                // it stays lit until the newest version is installed — after a successful install the version number is no longer newer, so the dot goes out naturally.
                val updateChecker = remember {
                    org.koin.core.context.GlobalContext.get()
                        .get<UpdateChecker>()
                }
                val target by updateChecker.updateTarget()
                    .collectAsStateWithLifecycle(initialValue = null)
                // A failed background silent check is completely soundless: no pop, no red dot, so with Gitee long unavailable the user only ever feels
                // "there is never a new version". Here the right-hand text slot hints it once; any successful check clears it, no read state needed.
                val lastFailedAt by updateChecker.lastFailedAt()
                    .collectAsStateWithLifecycle(initialValue = 0L)
                SettingRow(
                    // The title is "about KOiL", the subtitle stays the current version number (it does not change because a new version exists)
                    title = stringResource(R.string.koil_set_about_koil),
                    subtitle = stringResource(R.string.koil_set_about_version, com.llpop.koil.BuildConfig.VERSION_NAME, com.llpop.koil.BuildConfig.VERSION_CODE),
                    value = if (lastFailedAt > 0) {
                        stringResource(R.string.koil_set_update_check_failed)
                    } else {
                        ""
                    },
                    onClick = onOpenAbout,
                    badgeDot = com.llpop.koil.data.update.shouldBadgeUpdate(
                        target?.tag.orEmpty(),
                        com.llpop.koil.BuildConfig.VERSION_NAME,
                    ),
                )
            },
        ),
    )
}

/**
 * Jump to the system notification settings (shared by the notification switch / hint row).
 * Hardening points:
 * 1. NEW_TASK — with a non-Activity context (e.g. application context) startActivity throws otherwise (swallowed silently by runCatching
 *    and causing "tapping the switch does nothing");
 * 2. resolveActivity pre-check — some ROMs have no handler for ACTION_APP_NOTIFICATION_SETTINGS (ActivityNotFoundException),
 *    so on failure fall back to the app info page (which every ROM has);
 * 3. Do not swallow the exception silently — if it still throws, fall back to the app info page, guaranteeing a perceptible jump result.
 */
internal fun openNotificationSettings(context: Context) {
    val pkg = context.packageName
    val target = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
    if (target.resolveActivity(context.packageManager) != null) {
        context.startActivity(target)
        return
    }
    // fallback: the app info page (the notification switch lives in the app details).
    // No Settings page at all (some OEM builds) → nothing to open; log rather than throw silently into the void.
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .setData(android.net.Uri.fromParts("package", pkg, null))
        )
    }.onFailure { Log.w("KOiL", "app details fallback failed: ${it.javaClass.simpleName} ${it.message}") }
}
