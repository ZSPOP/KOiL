package com.llpop.koil.ui.screen


import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.llpop.koil.R
import com.llpop.koil.data.diagnostics.DiagnosticCollector
import com.llpop.koil.data.update.UpdateChecker
import com.llpop.koil.ui.component.CardItem
import com.llpop.koil.ui.component.KOiLScreenScaffold
import com.llpop.koil.ui.component.blur.rememberBlurBackdrop
import com.llpop.koil.ui.component.groupedCardItems
import com.llpop.koil.ui.component.pageContentPadding
import com.llpop.koil.ui.component.pageScrollModifiers
import com.llpop.koil.ui.screen.settings.SettingsCrashLogSheet
import com.llpop.koil.ui.screen.settings.SettingsDataIoSheet
import com.llpop.koil.ui.screen.settings.SettingsDiagnosticSheet
import com.llpop.koil.ui.screen.settings.SettingsViewModel
import com.llpop.koil.ui.screen.settings.SyncViewModel
import com.llpop.koil.ui.screen.settings.dataSyncSection
import com.llpop.koil.ui.screen.settings.notificationSection
import com.llpop.koil.ui.screen.settings.priceDbSection
import com.llpop.koil.ui.screen.settings.rememberNotificationPermissionState
import com.llpop.koil.util.CrashReporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel
import top.yukonga.miuix.kmp.basic.SmallTitle

/**
 * Settings page.
 *
 * The page is an assembly of groups rather than one body: each section owns its rows, and the page owns only
 * what spans them — the shared dialogs, the crash-log load, and the scroll container. [aboutSection] and
 * [openNotificationSettings] live here because the about group is the page's own footer.
 */
@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
    onOpenDiagnostics: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    onOpenGeneralSettings: () -> Unit = {},
    viewModel: SettingsViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // Global focus management + input-tap flag (used for "tapping outside an input collapses and submits", no coordinate math needed)
    val focusManager = LocalFocusManager.current
    val tappedOnField = remember { mutableStateOf(false) }
    // Data import / export dialog switches: shared by the cloud-sync card and the dialog at the tail of the main function, declared at page level (lifted during the M-07 split)
    val showDataIoDialog = remember { mutableStateOf(false) }
    // WebDAV config dialog: the entry is the row under "export & backup", no longer stuffed into the sync panel
    val showWebDavDialog = remember { mutableStateOf(false) }
    // EIA config dialog: the switch moved inside, so the row only opens this (same shape as the cloud-config row)
    val showEiaDialog = remember { mutableStateOf(false) }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let { viewModel.previewCsv(it) } }

    val backupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let { viewModel.importBackup(it) } }

    val context = LocalContext.current
    // Notification permission + update-channel health: re-read on every resume, and the switch write deals with
    // the permission in the same place (see rememberNotificationPermissionState)
    val permission = rememberNotificationPermissionState(onEnable = viewModel::setNotifyEnabled)

    LaunchedEffect(Unit) {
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

        // The crash log is read whenever the sheet flips either way: it is hoisted here (not inside the sheet)
        // because the "about" row shows how many entries there are without the sheet ever being opened.
        var showCrashDialog by remember { mutableStateOf(false) }
        var crashLogText by remember { mutableStateOf("") }
        var crashEntries by remember { mutableStateOf<List<String>>(emptyList()) }
        LaunchedEffect(showCrashDialog) {
            crashLogText = withContext(Dispatchers.IO) { CrashReporter.readLogs(context) }
            crashEntries = withContext(Dispatchers.IO) { CrashReporter.readEntries(context) }
        }

        // Built when the sheet opens rather than at page load: it reads DataStore, Room and the crash log, none of which
        // should run on every visit to settings.
        var showDiagSheet by remember { mutableStateOf(false) }
        var diagText by remember { mutableStateOf("") }
        // Starts true: the sheet is shown before the effect below gets to run, and a frame of empty text would read as an
        // empty report rather than as "still collecting"
        var diagLoading by remember { mutableStateOf(true) }
        var diagFailed by remember { mutableStateOf(false) }
        LaunchedEffect(showDiagSheet) {
            if (!showDiagSheet) return@LaunchedEffect
            diagLoading = true
            diagFailed = false
            val collected = withContext(Dispatchers.IO) {
                runCatching {
                    val koin = org.koin.core.context.GlobalContext.get()
                    DiagnosticCollector(
                        context = context.applicationContext,
                        settings = koin.get(),
                        records = koin.get(),
                        priceDao = koin.get(),
                    ).build()
                }.getOrNull()
            }
            // A failed collection is told apart from an empty one: with no text the copy button is useless, so the sheet
            // says so instead of showing nothing
            diagFailed = collected.isNullOrBlank()
            diagText = collected.orEmpty()
            diagLoading = false
        }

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
                                onClick = onOpenGeneralSettings,
                            )
                        },
                    ),
                )
            }

            // ===== Message push: managed app-wide in one place (master switch + price-adjustment reminder) =====
            notificationSection(
                uiState = uiState,
                permission = permission,
                context = context,
                onPriceAlertChange = viewModel::setPriceAlert,
                onAddMonthSpendChange = viewModel::setAddMonthSpend,
            )

            // ===== Price database: maintenance rows only (the data card moved to the home page) =====
            priceDbSection(
                viewModel = viewModel,
                uiState = uiState,
                status = priceDbStatus,
                eiaKey = eiaKey,
                eiaEnabled = eiaEnabled,
                eiaProbe = eiaProbe,
                eiaLoaded = eiaLoaded,
                eiaDialogOpen = showEiaDialog.value,
                onOpenEiaDialog = { showEiaDialog.value = true },
                onOpenDiagnostics = onOpenDiagnostics,
            )

            // ===== Data and sync: export entry / cloud-sync switch / cloud-sync panel =====
            dataSyncSection(
                sync = syncUi,
                dataIoDialogOpen = showDataIoDialog.value,
                webDavDialogOpen = showWebDavDialog.value,
                onOpenDataIo = { showDataIoDialog.value = true },
                onOpenWebDav = { showWebDavDialog.value = true },
                onToggleSync = syncVm::setEnabled,
                onTestAndEnable = syncVm::testAndEnable,
            )

            // ===== About and support (complete section) =====
            // Version, update check and diagnostics gathered in one place; the group's bottom gap comes from groupedCardItems' outerBottomPadding.
            aboutSection(
                crashCount = crashEntries.size,
                onOpenCrashLog = { showCrashDialog = true },
                onOpenDiagnosticReport = {
                    // Reset here rather than in the effect: the sheet starts composing before the effect runs, so a
                    // re-open would otherwise show the previous report for a frame, and the copy button would still hold
                    // the previous text while the sheet says it is collecting
                    diagText = ""
                    diagLoading = true
                    diagFailed = false
                    showDiagSheet = true
                },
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

        SettingsDataIoSheet(
            show = showDataIoDialog.value,
            onDismiss = { showDataIoDialog.value = false },
            onExportCsv = viewModel::exportCsv,
            onImportRecords = { importLauncher.launch(arrayOf("text/csv", "*/*")) },
            onExportBackup = viewModel::exportBackup,
            onRestore = { backupLauncher.launch(arrayOf("application/json", "*/*")) },
        )

        SettingsCrashLogSheet(
            show = showCrashDialog,
            context = context,
            logText = crashLogText,
            entries = crashEntries,
            onDismiss = { showCrashDialog = false },
            onCleared = {
                crashLogText = ""
                crashEntries = emptyList()
            },
        )

        SettingsDiagnosticSheet(
            show = showDiagSheet,
            context = context,
            text = diagText,
            loading = diagLoading,
            failed = diagFailed,
            onDismiss = { showDiagSheet = false },
        )

        // Export / backup / import results are no longer consumed here: the root host owns that single subscription
        // (see MainScreen). Two page-level collectors showed the same message twice whenever both pages were composed.
    }

    // The import preview dialog is rendered by MainScreen's root host, outside the page's recording layer,
    // its sampling source reuses the outer whole-page backdrop, so no CompositionLocal is needed here.
    ImportPreviewDialog(viewModel)
}

// ===== Components =====
// ===== About section =====

/** Check entries are gathered in data.update.UpdateChecker (the silent cold-start check and the manual check share one channel) */

/**
 * The "about and support" block (crash log / about KOiL, two rows stacked), producing the lazy items directly
 * as a LazyListScope extension; the group's bottom gap uniformly uses groupedCardItems' outerBottomPadding, no hand-written CardSegment any more.
 */
fun LazyListScope.aboutSection(
    crashCount: Int,
    onOpenCrashLog: () -> Unit,
    onOpenDiagnosticReport: () -> Unit,
    onOpenAbout: () -> Unit,
    /** Whether the crash-log dialog is open on this row: while open the row keeps its pressed highlight, so which row was tapped is never lost */
    crashDialogOpen: Boolean = false,
) {
    item {
        SmallTitle(
            // The two words "about" are left to the row title (about KOiL), the group name becomes "other",
            // otherwise the screen shows "about" -> "about KOiL", two levels with the same name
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
            CardItem("diagnosticReport") {
                // Below the crash log on purpose: both are "something went wrong, what do I send you", but this one also
                // covers the failures that never crash (sync, import, a price that will not update), so it is not folded
                // into the crash-log sheet -- a user with a sync problem would never look there.
                SettingRow(
                    title = stringResource(R.string.koil_set_diag),
                    subtitle = stringResource(R.string.koil_set_diag_sub),
                    value = "",
                    onClick = onOpenDiagnosticReport,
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
    // No Settings page at all (some OEM builds) -> nothing to open; log rather than throw silently into the void.
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .setData(android.net.Uri.fromParts("package", pkg, null))
        )
    }.onFailure { Log.w("KOiL", "app details fallback failed: ${it.javaClass.simpleName} ${it.message}") }
}
