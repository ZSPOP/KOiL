package com.llpop.koil.ui.screen.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.app.Application
import android.net.Uri
import androidx.core.net.toUri
import com.llpop.koil.data.local.RecordStore
import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.location.LocationHelper
import com.llpop.koil.data.oil.EiaProbe
import com.llpop.koil.data.oil.PriceDbWriteSummary
import com.llpop.koil.data.oil.OilPriceNetwork
import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.data.oil.PriceDbOutcome
import com.llpop.koil.data.settings.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val settings: AppSettings,
    private val recordDao: KOiLRecordDao,
    private val recordStore: RecordStore,
    private val priceDao: KOiLPriceDao,
    private val syncer: OilPriceDbSyncer,
    private val locationHelper: LocationHelper,
    private val network: OilPriceNetwork,
    // The type is Application. A ViewModel outlives the Activity, and holding an Activity Context would leak;
    // what is actually injected here is the application (Koin androidContext), only declared as Context so lint cannot tell.
    private val context: Application,
) : ViewModel() {

    /**
     * The sync flows (second-level page's "recent sync") observe DataStore directly, no longer just one field of [PriceDbStatus].
     *
     * It used to be read once with the snapshot inside [loadPriceDbHeavy]: the check finished and the flows were written, but that re-read
     * was often blocked by a round in progress, or no new rows appeared so the row-count flow did not emit — and the UI stayed
     * on "no sync records yet". With an independent subscription, every DataStore write reaches the screen.
     *
     * The field must be declared before init: DataStore's data flow may emit synchronously on first collection,
     * and declaring it after init would read an uninitialized field and crash outright (that is exactly how the previous version crashed).
     */
    private val _syncHistory = MutableStateFlow<List<SyncLogEntry>>(emptyList())
    val syncHistory: StateFlow<List<SyncLogEntry>> = _syncHistory.asStateFlow()

    init {
        // Refresh the gap statistics automatically when the library row count changes (a nationwide top-up / update writes rows),
        // fixing "after a reinstall the automatic top-up finishes but the settings page gap stays on the old snapshot";
        // loadPriceDbStatus only reads and never writes, so there is no loop risk
        // The row-count subscription that drives the price-library refresh now lives inside PriceDbStatusEngine,
        // next to the state it updates: the engine is constructed below and starts collecting from its own init.
        // Independent flow subscription: only writes _syncHistory (initialized before init), never touches _priceDbStatus,
        // so the initialization-order problem above cannot reappear
        viewModelScope.launch {
            settings.priceDbHistory.collect { raw -> _syncHistory.value = parseSyncHistory(raw) }
        }
    }

    private val _exportMessage = MutableStateFlow(ExportNotice())
    val exportMessage: StateFlow<ExportNotice> = _exportMessage.asStateFlow()

    // ===== Price library status =====
    // The status engine owns the snapshot, the re-entry guards and the light/heavy two-stage load.
    // It is constructed here, after _exportMessage and after the sync-history flow: the guards travel with
    // the state they guard, so the old "field must be declared before init" hazard cannot follow them out.
    private val priceDb = PriceDbStatusEngine(
        priceDao = priceDao,
        syncer = syncer,
        settings = settings,
        context = context,
        scope = viewModelScope,
        notice = _exportMessage,
    )
    val priceDbStatus: StateFlow<PriceDbStatus> = priceDb.status
    val priceDbUpdating: StateFlow<Boolean> = priceDb.updating

    /** Clears the stored recent-sync history shown by the history sheet; the price database and records are unchanged. */
    fun clearSyncHistory() {
        viewModelScope.launch {
            settings.clearPriceDbHistory()
        }
    }

    fun loadPriceDbStatus() = priceDb.load()
    fun runPriceDbMaintenanceOnce() = priceDb.runMaintenanceOnce()
    fun checkPriceDbNow() = priceDb.checkNow()

    // ===== Price library status =====
    data class PriceDbStatus(
        val latestDate: String = "",
        /**
         * The newest effective day that has already taken effect (`MAX(effectiveDate) WHERE effectiveDate <= today`).
         * [latestDate] is the full-table MAX and may sit in the future when the source pre-announces the next window;
         * freshness ("up to date" / "N days behind") must be judged from this one instead.
         */
        val latestSettledDate: String = "",
        val total: Int = 0,
        val provinceCount: Int = 0,
        val gradeCount: Int = 0,
        val adjustmentCount: Int = 0,
        /** Number of adjustment periods in the library (distinct effective days), the same source as [earliestDate] */
        val collectedPeriods: Int = 0,
        /** Earliest effective day in the library (yyyy-MM-dd); empty = the library is empty. Used by the settings card's main block subtitle "start to now" */
        val earliestDate: String = "",
        /**
         * The settings card main block's "year basis" is the calendar year of today. Before the first round of the new
         * year lands, the block shows an empty current-year state; last year's completed total lives on the records page's
         * year switcher. A 12-31 window opening on 01-01 still belongs to the previous year on the record basis.
         */
        val mainYear: String = "",
        /** Number of periods that actually got a price within [mainYear] (distinct effective days) */
        val mainPeriods: Int = 0,
        /**
         * The **whole year's** window count for [mainYear] (including future windows), the **denominator** of the main block's ratio.
         * The whole year rather than "already occurred": the denominator is fixed within the year, and a ratio advancing with collection is itself progress;
         * with "already occurred" the denominator grows every day and the ratio sits at full or one or two short for ages, carrying almost no information.
         * 0 = the window calendar has no data for that year (after New Year the old year's calendar is void), then the main block only shows "N periods collected".
         */
        val mainWindowTotal: Int = 0,
        /** First / last month covered by the collected periods in [mainYear] (yyyy-MM), empty = no data that year */
        val mainFirstMonth: String = "",
        val mainLastMonth: String = "",
        /**
         * The annual change summary of the grid's main block ([mainYear]), used by the centred dialog popped from the grid.
         * The basis follows the "adjustment details" page strictly: the default province + 92#, the same pure function [computePriceAdjustItems],
         * so the dialog's net change / rises / drops / stranded counts are digit-identical to the details page, with no second statistics set.
         */
        val mainYearRise: Double = 0.0,
        val mainYearFall: Double = 0.0,
        val mainYearUpCount: Int = 0,
        val mainYearDownCount: Int = 0,
        val mainYearStrandedCount: Int = 0,
        val mainYearStatisticsComplete: Boolean = true,
        /** The last few sync flows (newest first), used by the "diagnostics & sync" page */
        val syncHistory: List<SyncLogEntry> = emptyList(),
        /** Whether the crude source (EIA) is configured and enabled — used by the diagnostics page's "source" third row */
        val eiaConfigured: Boolean = false,
        // Real status fields (aligned with Web OilPriceDbStatusResponse)
        val initialized: Boolean = false,
        val lastPriceChangeDate: String? = null,
        val lastWindowChecked: String? = null,
        val versionDate: String? = null,
        val lastCheckedAt: Long = 0,
        val lastUpdatedAt: String? = null,
        val initializedAt: Long = 0,
        val autoUpdateEnabled: Boolean = false,
        val checkIntervalHours: Int = 8,
        /** Last verification conclusion (structured); null when unreadable or never checked */
        val lastOutcome: PriceDbOutcome? = null,
        val isStranded: Boolean = false,
        // Adjustment window (plan B: derived from 10 working days)
        val adjustWindowDate: String? = null,       // most recent adjustment window day (the latest real adjustment day + 10 working days)
        // That window's effective day = window day + 1 (the window takes effect at midnight, the same basis as the library's effectiveDate).
        // Computed only here once: both the UI display and the library lookup take it, avoiding computing twice and missing one place when the rule changes.
        val adjustWindowEffectiveDate: String? = null,
        val nextAdjustWindowDate: String? = null,   // the next adjustment window day
        val windowStranded: Boolean = false,        // the latest window is stranded (the commission confirmed holding; the library has that window's record with isStranded=true)
        val windowRecordMissing: Boolean = false,   // the library has no record for that window at all (pending top-up / verification) — strictly distinguished from stranded
        val adjustWindowPrice: String? = null,      // the price text when the latest window did adjust (yuan / litre)
        val strandedKeptDate: String? = null,       // when stranded, the effective day of the previous adjustment it held (e.g. 09-25)
        val strandedKeptPrice: String? = null,      // when stranded, the price held (yuan / litre)
        // The change of this window against the previous adjustment record (yuan / litre, positive = up).
        // Same basis as adjustWindowPrice (default province + 92#); null when stranded or with no previous record, and then the UI hides it.
        val adjustWindowDelta: Double? = null,
        val incompleteProvinceCount: Int = 0,       // number of provinces under-covered by the window day (completeness hint)
        // Observable top-up state — distinguishes "topping up N/31" from "given up, manual retry needed"
        val seedState: OilPriceDbSyncer.SeedState = OilPriceDbSyncer.SeedState.IDLE,
        val seedDone: Int = 0,
        val seedTotal: Int = 0,
        val seedFailedCount: Int = 0,               // failed provinces in this top-up round (the gap behind "looks complete on a weak first install")
        val versionLabel: String = "V——",           // version label (V + latest adjustment window day, unaffected by stranded)
        // Multi-source consistency (the latest sync source snapshot, e.g. "anchor:xxapi · today's price:xxapi")
        val lastSyncSources: String = "",
        // First-frame gate: lightLoaded = the light fields (row count / latest day / window / version label / last check) have landed;
        // statsLoaded = the heavy fields (province-grade coverage, window price and change, source snapshot) are also complete.
        // The settings page renders this card only when statsLoaded is true, avoiding the flicker of "paint an empty shell (V—— / 0 records) then fill it in item by item".
        val lightLoaded: Boolean = false,
        val statsLoaded: Boolean = false,
    )

    /** One sync flow entry (diagnostics page's "recent sync"). outcome null = legacy dirty data, rendered as "no change" */
    /**
     * One sync flow entry. [source] is the upstream code this round's "today's price" actually hit (xxapi / youjia);
     * old records stored only ts+o without this field, so it reads null and the UI falls back to the generic "data source".
     */
    data class SyncLogEntry(
        val at: Long,
        val outcome: PriceDbOutcome?,
        val source: String? = null,
        val writeSummary: PriceDbWriteSummary? = null,
    )

    // ===== EIA crude-estimate source =====
    // Key, switch, probe records and the on-demand test live in the controller; the flows and entry points below
    // are thin delegations so the screen keeps talking to one object.
    private val eia = SettingsEiaController(
        settings = settings,
        network = network,
        scope = viewModelScope,
    )
    val eiaApiKey: StateFlow<String> = eia.eiaApiKey
    val eiaEnabled: StateFlow<Boolean> = eia.eiaEnabled
    val eiaLoaded: StateFlow<Boolean> = eia.eiaLoaded
    val eiaProbe: StateFlow<EiaProbe?> = eia.eiaProbe
    val eiaLastSuccess: StateFlow<EiaProbe?> = eia.eiaLastSuccess
    val eiaTesting: StateFlow<Boolean> = eia.eiaTesting
    val eiaTestResult: StateFlow<String> = eia.eiaTestResult

    fun loadEiaApiKey() = eia.load()
    fun clearEiaTestResult() = eia.clearTestResult()
    fun saveAndTestEia(key: String) = eia.saveAndTest(key)
    fun setEiaEnabled(enabled: Boolean) = eia.setEnabled(enabled)

    private val _importPreview = MutableStateFlow<ImportPreview?>(null)
    val importPreview: StateFlow<ImportPreview?> = _importPreview.asStateFlow()

    // ===== Preferences =====
    // The merged UI state and every DataStore writer live in SettingsPreferences; the delegations keep the
    // existing call sites on this class unchanged.
    private val prefs = SettingsPreferences(
        settings = settings,
        locationHelper = locationHelper,
        scope = viewModelScope,
    )
    val uiState: StateFlow<SettingsUiState> = prefs.uiState

    fun setThemeMode(mode: AppSettings.ThemeMode) = prefs.setThemeMode(mode)

    fun setLanguage(lang: AppSettings.Language) = prefs.setLanguage(lang)

    fun setFloatingBottomBarStyle(style: String) = prefs.setFloatingBottomBarStyle(style)

    fun setPagerGestureMode(mode: String) = prefs.setPagerGestureMode(mode)

    fun setBlurEnabled(enabled: Boolean) = prefs.setBlurEnabled(enabled)

    fun setAddMonthSpend(enabled: Boolean) = prefs.setAddMonthSpend(enabled)

    fun setSwipeDismissEnabled(enabled: Boolean) = prefs.setSwipeDismissEnabled(enabled)

    fun setPredictiveBack(enabled: Boolean) = prefs.setPredictiveBack(enabled)

    fun setDefaultProvince(province: String) = prefs.setDefaultProvince(province)

    fun setDefaultOilGrade(grade: String) = prefs.setDefaultOilGrade(grade)

    fun setTankCapacity(capacity: Float) = prefs.setTankCapacity(capacity)

    fun setKeepLastGrade(keep: Boolean) = prefs.setKeepLastGrade(keep)

    fun setAbnormalThreshold(pct: Double) = prefs.setAbnormalThreshold(pct)

    fun setPriceAlert(on: Boolean) = prefs.setPriceAlert(on)

    fun setNotifyEnabled(on: Boolean) = prefs.setNotifyEnabled(on)

    fun setLocationEnabled(on: Boolean) = prefs.setLocationEnabled(on)

    fun setPriceDbAutoUpdate(on: Boolean) = prefs.setPriceDbAutoUpdate(on)

    fun setDeviationThreshold(pct: Double) = prefs.setDeviationThreshold(pct)

    fun locateAndSetProvince(onSuccess: (String) -> Unit = {}) = prefs.locateAndSetProvince(onSuccess)

    fun hasLocationPermission(): Boolean = prefs.hasLocationPermission()

    // CSV / backup export and import moved wholesale into SettingsCsvTransfer: only the entry points remain here
    private val transfers = SettingsCsvTransfer(
        settings = settings,
        recordDao = recordDao,
        priceDao = priceDao,
        recordStore = recordStore,
        context = context,
        scope = viewModelScope,
        exportMessage = _exportMessage,
        importPreview = _importPreview,
    )

    init {
        // Re-parse the previously selected file after an Activity recreation (e.g. returning from the system file picker) to restore the import preview.
        // Must come after transfers: restoring the preview goes through transfers, and transfers is constructed
        // at its declaration (above this init) — moving it back earlier would dereference an unconstructed transfers.
        PendingCsvImport.uri?.let { it.toUri() }?.let { transfers.previewCsv(it) }
    }

    fun clearExportMessage() { _exportMessage.value = ExportNotice() }

    /**
     * Publishes one notice into the route-level snackbar channel ([MainScreen] is its only consumer).
     *
     * For pages that do not own the channel but still have a result to report - the home page's forecast refresh, which
     * answers with the same grammar the price-library "check again" uses ("N rows stored" / "nothing new" / "failed"),
     * so the two refresh entries on that page behave alike.
     */
    fun publishNotice(notice: ExportNotice) { _exportMessage.value = notice }

    fun exportCsv() = transfers.exportCsv()

    fun previewCsv(uri: Uri) = transfers.previewCsv(uri)

    fun confirmImport() = transfers.confirmImport()

    fun dismissImportPreview() = transfers.dismissImportPreview()

    fun importBackup(uri: Uri) = transfers.importBackup(uri)

    fun exportBackup() = transfers.exportBackup()

}
