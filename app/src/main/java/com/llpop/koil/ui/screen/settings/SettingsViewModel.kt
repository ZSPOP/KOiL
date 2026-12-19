package com.llpop.koil.ui.screen.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import com.llpop.koil.data.local.RecordStore
import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.location.LocationHelper
import com.llpop.koil.data.oil.EiaProbe
import com.llpop.koil.data.oil.EiaProbeStatus
import com.llpop.koil.data.oil.OilPriceNetwork
import com.llpop.koil.data.oil.PriceDbFailure
import com.llpop.koil.data.oil.OilPriceDateUtil
import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.data.oil.PriceDbOutcome
import com.llpop.koil.data.oil.resolveNextWindowDate
import com.llpop.koil.data.oil.decodePriceDbOutcome
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.util.AppClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import com.llpop.koil.data.oil.FuelGrades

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
    val homeMonthSpend: Boolean = true,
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

class SettingsViewModel(
    private val settings: AppSettings,
    private val recordDao: KOiLRecordDao,
    private val recordStore: RecordStore,
    private val priceDao: KOiLPriceDao,
    private val syncer: OilPriceDbSyncer,
    private val locationHelper: LocationHelper,
    /** Only for "save and test": the settings page probes EIA once on demand, never on a timer. */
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

    /**
     * Status refresh re-entry guard: during a top-up the page triggers it every 3 seconds, and a single query longer than that interval stacks up concurrency and presses the DB further.
     * If the previous round has not finished, this round is skipped outright (the next round catches up).
     *
     * Declared before init and constructed eagerly: Room's `observeCount()` can emit its first value synchronously
     * while the init block is still running, so any field declared after init (or behind a lazy delegate, whose own
     * backing field is equally uninitialized) is null at that moment and the refresh crashes.
     */
    private val statusLoadInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * The "run again" flag when a refresh is blocked.
     * [loadPriceDbStatus] used to just return on hitting [statusLoadInFlight], dropping this refresh:
     * a check writing to the library triggers a row-count refresh (still running), and the refresh in finally right after the check
     * was exactly the one displaced, so the UI stayed on the pre-check snapshot (typical symptom: tapped update now / recheck, the sync flows are still empty).
     */
    private val statusReloadPending = java.util.concurrent.atomic.AtomicBoolean(false)

    init {
        // Refresh the gap statistics automatically when the library row count changes (a nationwide top-up / update writes rows),
        // fixing "after a reinstall the automatic top-up finishes but the settings page gap stays on the old snapshot";
        // loadPriceDbStatus only reads and never writes, so there is no loop risk
        viewModelScope.launch {
            priceDao.observeCount()
                .distinctUntilChanged()
                .collect { loadPriceDbStatus() }
        }
        // Independent flow subscription: only writes _syncHistory (initialized before init), never touches _priceDbStatus,
        // so the initialization-order problem above cannot reappear
        viewModelScope.launch {
            settings.priceDbHistory.collect { raw -> _syncHistory.value = parseSyncHistory(raw) }
        }
    }

    private val _exportMessage = MutableStateFlow(ExportNotice())
    val exportMessage: StateFlow<ExportNotice> = _exportMessage.asStateFlow()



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
         * The settings card main block's "year basis" is all computed around [mainYear], not the fixed calendar year:
         * when the first round of adjustments of a new year is not in the library yet, the data is still last year's, avoiding the main block showing "0/0 periods" as if the data were broken.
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
    private val _priceDbStatus = MutableStateFlow(PriceDbStatus())
    val priceDbStatus: StateFlow<PriceDbStatus> = _priceDbStatus.asStateFlow()

    /** One sync flow entry (diagnostics page's "recent sync"). outcome null = legacy dirty data, rendered as "no change" */
    /**
     * One sync flow entry. [source] is the upstream code this round's "today's price" actually hit (xxapi / ruseo / youjia);
     * old records stored only ts+o without this field, so it reads null and the UI falls back to the generic "data source".
     */
    data class SyncLogEntry(
        val at: Long,
        val outcome: PriceDbOutcome?,
        val source: String? = null,
    )

    private fun parseSyncHistory(raw: String): List<SyncLogEntry> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    // Tolerate stock written wrongly by older versions: back then put(String) stuffed the whole record into the array as a string,
                    // so optJSONObject returns null. The string element is parsed once more so old records still show.
                    val obj = arr.optJSONObject(i)
                        ?: arr.optString(i).takeIf { it.startsWith("{") }
                            ?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
                        ?: continue
                    add(
                        SyncLogEntry(
                            at = obj.optLong("ts"),
                            outcome = obj.optString("o").takeIf { it.isNotBlank() }
                                ?.let { decodePriceDbOutcome(it) },
                            source = obj.optString("src").takeIf { it.isNotBlank() },
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private val _priceDbUpdating = MutableStateFlow(false)
    val priceDbUpdating: StateFlow<Boolean> = _priceDbUpdating.asStateFlow()

    // EIA API key (the crude-estimate primary source config, built in by default; the user may change it, empty disables EIA estimation)
    private val _eiaApiKey = MutableStateFlow("")
    val eiaApiKey: StateFlow<String> = _eiaApiKey.asStateFlow()

    // EIA crude-estimate source switch (on = use EIA; off = go straight to Tencent, the field is shown for editing)
    private val _eiaEnabled = MutableStateFlow(true)
    val eiaEnabled: StateFlow<Boolean> = _eiaEnabled.asStateFlow()

    // EIA config load completion flag (the EIA switch is not rendered before the first value, eliminating the "on→off / off→on" flash)
    private val _eiaLoaded = MutableStateFlow(false)
    val eiaLoaded: StateFlow<Boolean> = _eiaLoaded.asStateFlow()

    // Last recorded EIA outcome (written passively by every forecast refresh), so the row can say "connected" / "refused"
    private val _eiaProbe = MutableStateFlow<EiaProbe?>(null)
    val eiaProbe: StateFlow<EiaProbe?> = _eiaProbe.asStateFlow()

    // Last time EIA really returned a series; kept apart from the probe so one failure does not erase the good timestamp
    private val _eiaLastSuccess = MutableStateFlow<EiaProbe?>(null)
    val eiaLastSuccess: StateFlow<EiaProbe?> = _eiaLastSuccess.asStateFlow()

    // "Save and test" is in flight: the button shows progress and ignores further taps
    private val _eiaTesting = MutableStateFlow(false)
    val eiaTesting: StateFlow<Boolean> = _eiaTesting.asStateFlow()

    // Result of the last on-demand test, as a plain token ("ok" / "rejected" / "failed" / "nokey") the screen translates
    private val _eiaTestResult = MutableStateFlow("")
    val eiaTestResult: StateFlow<String> = _eiaTestResult.asStateFlow()

    init {
        // EIA status is refreshed by the estimator in the background, so the row must follow storage rather than read it
        // once on open: otherwise the capsule would keep showing yesterday's verdict until the page is re-entered.
        // Declared here, below the two flows, because a property initialised earlier would still be null when an
        // init block above it ran.
        viewModelScope.launch {
            settings.eiaProbe.collect { raw -> _eiaProbe.value = EiaProbe.decode(raw) }
        }
        viewModelScope.launch {
            settings.eiaLastSuccess.collect { raw -> _eiaLastSuccess.value = EiaProbe.decode(raw) }
        }
    }

    private val _importPreview = MutableStateFlow<ImportPreview?>(null)
    val importPreview: StateFlow<ImportPreview?> = _importPreview.asStateFlow()

    /** Read the EIA config's initial values (key + enable switch, built-in key / on by default) */
    fun loadEiaApiKey() {
        viewModelScope.launch {
            _eiaApiKey.value = settings.eiaApiKey.first()
            _eiaEnabled.value = settings.eiaEnabled.first()
            _eiaProbe.value = EiaProbe.decode(settings.eiaProbe.first())
            _eiaLastSuccess.value = EiaProbe.decode(settings.eiaLastSuccess.first())
            _eiaLoaded.value = true
        }
    }

    /** Drops the previous test result when the dialog opens, so an old verdict does not read as this round's answer. */
    fun clearEiaTestResult() {
        _eiaTestResult.value = ""
    }

    /**
     * Persists the switch and [key], then probes EIA once.
     *
     * The key comes in as a parameter instead of being read back from the flow. Reading it made the call order load
     * bearing: the caller had to set the key first and test second, or the probe judged the previous key while the
     * screen reported the new one. A signature cannot be called in the wrong order.
     *
     * On demand only: a periodic probe is what the edge protection reacts to, so the passive record taken during a
     * normal forecast refresh is the everyday source of truth, and this exists for the moment the user wants an answer now.
     */
    fun saveAndTestEia(key: String) {
        if (_eiaTesting.value) return
        val trimmed = key.trim()
        _eiaApiKey.value = trimmed
        viewModelScope.launch {
            _eiaTesting.value = true
            _eiaTestResult.value = ""
            // Saved first: the button says "save and test", so the test must judge the value being kept, not a draft
            settings.setEiaApiKey(trimmed)
            settings.setEiaEnabled(_eiaEnabled.value)
            if (trimmed.isBlank()) {
                _eiaTestResult.value = "nokey"
                _eiaTesting.value = false
                return@launch
            }
            val series = try {
                network.fetchEiaBrentDaily(trimmed, length = 30)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val status = when {
                series != null && series.points.isNotEmpty() -> EiaProbeStatus.OK
                // The request itself succeeded but brought nothing usable: that is the edge refusing us, not a dead network
                network.lastEiaStatus == EiaProbeStatus.OK -> EiaProbeStatus.REJECTED
                else -> network.lastEiaStatus
            }
            // The test only learns "reachable, and the series ends at date X" — it does not compute a window, so the
            // trading-day count is carried over from the previous successful run rather than blanked out. That count is a
            // property of the price window, not of this request, so a key change must not erase it. If the series has
            // moved on to a newer date the old count is stale and is dropped, leaving just the date.
            val previous = EiaProbe.decode(settings.eiaLastSuccess.first())
            val newDate = series?.points?.lastOrNull()?.first
            val probe = EiaProbe(
                status = status,
                atMillis = AppClock.millis(),
                dataDate = newDate,
                sampleDays = previous?.sampleDays?.takeIf { previous.dataDate == newDate },
            )
            settings.setEiaProbe(probe.encode())
            if (status == EiaProbeStatus.OK) settings.setEiaLastSuccess(probe.encode())
            _eiaProbe.value = probe
            if (status == EiaProbeStatus.OK) _eiaLastSuccess.value = probe
            _eiaTestResult.value = when (status) {
                EiaProbeStatus.OK -> "ok"
                EiaProbeStatus.REJECTED -> "rejected"
                EiaProbeStatus.FAILED -> "failed"
            }
            _eiaTesting.value = false
        }
    }


    /** Toggle the EIA crude-estimate source (on = EIA, off = Tencent) */
    fun setEiaEnabled(enabled: Boolean) {
        _eiaEnabled.value = enabled
        viewModelScope.launch { settings.setEiaEnabled(enabled) }
    }


    /** Consecutive failures of the status refresh: distinguishes transient failures like "DB not ready on a cold start" from real ones (see loadPriceDbStatus). */
    private var statusFailCount = 0

    /**
     * The fake-effective-day maintenance sweep done once when the settings page opens (once per process).
     *
     * Fully decoupled from the status refresh. It used to share [statusLoadInFlight]: whoever won ran, the later one just
     * returned, so the "sweep once on opening the settings page" maintenance was often skipped wholesale while the first-frame statistics queued behind a full-table scan.
     * Now: its own switch, off the first-frame path — waits for the light fields to land before touching the library, not racing the first COUNT for SQLite;
     * when rows are really deleted Room re-emits observeCount(), and the status refresh is driven naturally by that flow, with no callback here.
     */
    private val maintenanceStarted = java.util.concurrent.atomic.AtomicBoolean(false)

    fun runPriceDbMaintenanceOnce() {
        if (!maintenanceStarted.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                // On a cold start the DB file may not even be open yet: wait for the first frame's real values before sweeping
                priceDbStatus.first { it.lightLoaded }
                syncer.purgeIllegalEffectiveDatesIfReady()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("KOiL", "price db maintenance failed: ${e.javaClass.simpleName} ${e.message}")
            }
        }
    }

    /**
     * Refresh the price library status: emit the light fields first ([loadPriceDbLight]), the heavy ones ([loadPriceDbHeavy]) fill in after.
     * The settings page renders this card only when [PriceDbStatus.statsLoaded] is true, so nobody sees "paint an empty shell then fill it in".
     */
    fun loadPriceDbStatus() {
        if (!statusLoadInFlight.compareAndSet(false, true)) {
            // A refresh is already running: record it, then run once more immediately after it settles, never swallowing this request
            statusReloadPending.set(true)
            return
        }
        viewModelScope.launch {
            try {
                loadPriceDbHeavy(loadPriceDbLight())
                statusFailCount = 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The whole card group hangs on statsLoaded, so the gate must not open right away on error — that would paint
                // the default values "V—— / 0 records / no province covered" as the result, exactly the empty shell this change removes.
                // A cold start with the DB not ready is transient: keep the gate closed and retry briefly; only consecutive failures degrade the display,
                // guaranteeing this card never disappears for good in the extreme case.
                Log.w("KOiL", "price db status load failed: ${e.javaClass.simpleName} ${e.message}")
                statusFailCount++
                if (statusFailCount < 3) {
                    viewModelScope.launch {
                        delay(500L * statusFailCount)
                        loadPriceDbStatus()
                    }
                } else {
                    Log.w("KOiL", "price db status load keeps failing, render degraded defaults")
                    _priceDbStatus.update { it.copy(lightLoaded = true, statsLoaded = true) }
                }
            } finally {
                // Released on success / cancel / error alike, otherwise one error stops the status from ever refreshing again
                statusLoadInFlight.set(false)
                // A refresh was blocked meanwhile → run once more (once only, no self-feeding)
                if (statusReloadPending.compareAndSet(true, false)) loadPriceDbStatus()
            }
        }
    }

    /** Light-field snapshot: one COUNT, one MAX, a few DataStore first(), landing on the first cold-start frame. */
    private data class PriceDbLight(
        val total: Int,
        val latest: String,
        val latestSettled: String,
        val windowDates: List<String>,
        val todayStr: String,
        val lastCheckedAt: Long,
        val lastWindowChecked: String,
        val versionDate: String?,
        val isStranded: Boolean,
        val adjustWindowDate: String?,
        val adjustWindowEffectiveDate: String?,
        val nextAdjustWindowDate: String?,
        val versionLabel: String,
    )

    /**
     * Light stage: touches only "row count / latest effective day / adjustment window calendar / version label".
     * Before the fix these values were all assigned only after 31 provinces' COUNTs + a query per window + the full-table maintenance sweep,
     * so opening the settings page first showed a "V—— / 0 records" empty shell.
     */
    private suspend fun loadPriceDbLight(): PriceDbLight {
        val total = priceDao.count()
        val latest = priceDao.maxDate() ?: ""
        val windowDates = settings.priceDbAdjustDates.first()
            .split(",").map { it.trim() }.filter { it.isNotBlank() }
        val todayStr = AppClock.today().format(DateTimeFormatter.ISO_LOCAL_DATE)
        // Freshness basis: a future-dated (pre-announced) row may be the full-table MAX, it cannot prove the library is current
        val latestSettled = priceDao.maxDateUpTo(todayStr) ?: ""
        val lastCheckTs = settings.priceDbLastCheckAt.first()
        val lastWindowChecked = settings.priceDbLastWindowChecked.first()

        // Aligned with Web getStatus: versionDate / isStranded judgement
        var versionDate: String? = null
        var isStranded = false
        when {
            latest.isNotBlank() && lastWindowChecked.isNotBlank() && lastWindowChecked > latest -> {
                versionDate = lastWindowChecked
                isStranded = true
            }
            latest.isNotBlank() -> versionDate = latest
            lastWindowChecked.isNotBlank() -> versionDate = lastWindowChecked
        }

        // Adjustment window (the API's official adjustment-calendar rolling archive): W1 = the next the API announced last time (a window already passed), W2 = the current API announcement
        // Date normalization: tolerates the API returning "2026-10-29" / "2026/10/29" / "October 29" and other formats
        val prevWindow = OilPriceDateUtil.normalize(settings.priceDbPrevNextAdjustment.first())
        val nextWindow = OilPriceDateUtil.normalize(settings.priceDbNextAdjustment.first())
        var adjustWindowDate: String? = prevWindow
        var nextAdjustWindowDate: String? = nextWindow
        // When the API's next is stale / missing, take the authoritative window calendar's first window ≥ today; when both are available, the earlier one.
        // Both surfaces go through the same function now (the forecast card used to resolve it inline, and the two copies disagreed: this card fell back to
        // "last window + 14 days" here and counted down to a date no source had announced, while the card vanished on the very same screen).
        val todayDate = runCatching { LocalDate.parse(todayStr) }.getOrNull()
        if (todayDate != null) {
            nextAdjustWindowDate = resolveNextWindowDate(nextWindow, windowDates, todayDate)?.toString()
        }
        // W1 (the most recent passed adjustment window) priority: ① the API's prev archive (the rolling window chain) → ②
        // the authoritative calendar's last entry < today (including stranded window days, no next − 14 days, so holidays do not shift) →
        // ③ next − 14 days (when the first sync has no prev yet, 10-29 → 10-15, the real window) → ④ last resort lastWindowChecked
        // (only when the API carries no window information at all; note the verification day may not be an adjustment window day, so it cannot be the first choice)
        if (adjustWindowDate == null) {
            adjustWindowDate = windowDates.filter { it < todayStr }.lastOrNull()
                ?: runCatching {
                    LocalDate.parse(nextAdjustWindowDate ?: "", DateTimeFormatter.ofPattern("yyyy-MM-dd"))
                }.getOrNull()?.minusDays(14)?.toString()
                ?: OilPriceDateUtil.normalize(lastWindowChecked)
        }
        // The effective day is computed once: the UI display ("effective from 11-13") and the library lookup (w1Eff) share the same basis
        val adjustWindowEffectiveDate: String? = adjustWindowDate?.let {
            runCatching { LocalDate.parse(it).plusDays(1).toString() }.getOrNull()
        }
        // Version label: V + latest adjustment window day (unaffected by stranded); with no archive it shows V——
        val versionLabel = adjustWindowDate?.replace("-", "")?.let { "V$it" } ?: "V——"

        _priceDbStatus.update {
            it.copy(
                lightLoaded = true,
                total = total,
                latestDate = latest,
                latestSettledDate = latestSettled,
                initialized = total > 0,
                lastPriceChangeDate = latest.ifBlank { null },
                lastCheckedAt = lastCheckTs,
                versionDate = versionDate,
                isStranded = isStranded,
                adjustWindowDate = adjustWindowDate,
                adjustWindowEffectiveDate = adjustWindowEffectiveDate,
                nextAdjustWindowDate = nextAdjustWindowDate,
                versionLabel = versionLabel,
            )
        }
        return PriceDbLight(
            total = total,
            latest = latest,
            latestSettled = latestSettled,
            windowDates = windowDates,
            todayStr = todayStr,
            lastCheckedAt = lastCheckTs,
            lastWindowChecked = lastWindowChecked,
            versionDate = versionDate,
            isStranded = isStranded,
            adjustWindowDate = adjustWindowDate,
            adjustWindowEffectiveDate = adjustWindowEffectiveDate,
            nextAdjustWindowDate = nextAdjustWindowDate,
            versionLabel = versionLabel,
        )
    }

    /** Heavy stage: coverage / window price and change / source snapshot, published in one go when complete (statsLoaded gates rendering). */
    private suspend fun loadPriceDbHeavy(light: PriceDbLight) {
        // SQL aggregate statistics (avoiding a full-table getAll and in-memory aggregation stalling at large data volumes)
        val provinceCount = priceDao.countProvinces()
        val gradeCount = priceDao.countGrades()
        // Fetch the library's distinct effective days once: used both for the "adjustment count" fallback and for "has this window adjusted",
        // replacing the former N queries of "one getByDate per window"
        val presentDates = priceDao.distinctEffectiveDates()
        val presentDateSet = presentDates.toHashSet()
        // Collected periods + earliest effective day: both from the library's distinct effective days, used by the settings card's main block "N periods collected · start to now".
        // Do not reuse adjustmentCount — that is "the authoritative windows that occurred this year", a different basis from the start date,
        // and pairing it with a cross-year start date contradicts itself (e.g. "23 periods · since 2024-03").
        val collectedPeriods = presentDates.size
        val earliestDate = presentDates.minOrNull() ?: ""
        // —— The settings card main block's year basis ——
        // The year follows the data: the year of the library's latest effective day. After New Year without a first adjustment round,
        // this is still last year, and the main block keeps showing last year's whole year instead of emptying to "0/0 periods".
        // Only when the library is empty does it fall back to the calendar year of today (the main block is then empty anyway).
        val mainYear = presentDates.maxOrNull()?.take(4) ?: light.todayStr.take(4)
        val mainYearDates = presentDates.filter { it.startsWith(mainYear) }
        val mainPeriods = mainYearDates.size
        // Denominator: the **whole year's** window count for that year (including future windows), not "occurred" — see PriceDbStatus.mainWindowTotal.
        // After New Year the old year's calendar is void; when unavailable it degrades to 0 and the main block reports only "N periods collected" without forcing a ratio.
        val mainWindowTotal = light.windowDates.count { it.startsWith(mainYear) }
        val mainFirstMonth = mainYearDates.minOrNull()?.take(7) ?: ""
        val mainLastMonth = mainYearDates.maxOrNull()?.take(7) ?: ""
        // Adjustment count: prefer the number of window days that occurred this year in the "authoritative adjustment window calendar" (including stranded windows),
        // falling back to the library's distinct effective-day count only when the calendar is empty
        // (DISTINCT effectiveDate can be polluted by downgraded fake effective days and must not be the adjustment-count basis)
        // A window day before 24:00 does not count as occurred → strictly < today (today's window day not counted, avoiding "21 adjustments on the 29th")
        val adjustmentCount = if (light.windowDates.isNotEmpty()) {
            light.windowDates.count { it < light.todayStr }
        } else {
            presentDates.size
        }

        // Completeness gap: the threshold = "windows already adjusted" (excluding stranded windows — a stranded window writes no record,
        // and counting it makes every province a few short and reports false alarms), tolerating a 2-window data-fetch gap (province sources occasionally miss a window)
        // Whether the window adjusted: window day + 1 has a record in the library (effective day = window day + 1 day)
        // The gap threshold likewise uses strictly < today (today's window day not counted)
        val adjustedWindowCount = light.windowDates.count { w ->
            val eff = runCatching { LocalDate.parse(w).plusDays(1).toString() }.getOrNull()
            w < light.todayStr && eff != null && eff in presentDateSet
        }
        // Coverage: one GROUP BY aggregate gets the date coverage of all provinces, replacing the previous 31 COUNTs.
        // When the calendar is not ready it must not always return 0 — "first install / weak network stuck fetching the calendar" is exactly the case needing the hint,
        // here the threshold degrades to 1, i.e. "a province with no record at all": even without the window calendar one can see the country is not covered.
        val provinceCoverage = runCatching { priceDao.provinceDateCounts() }
            .getOrDefault(emptyList())
            .associate { it.province to it.dateCount }
        // Calendar ready → threshold = windows already adjusted − 2 (tolerating a source occasionally missing a window), at least 1;
        // calendar not ready → threshold 1, i.e. "only zero records counts as a gap"
        val threshold = if (adjustedWindowCount > 0) (adjustedWindowCount - 2).coerceAtLeast(1) else 1
        var gapCount = 0
        for (province in OilPriceDbSyncer.PROVINCES) {
            if ((provinceCoverage[province] ?: 0) < threshold) gapCount++
        }
        val incompleteProvinceCount = gapCount

        val lastUpdatedAt = settings.priceDbLastUpdateDate.first()
        val initAt = settings.priceDbInitAt.first()
        val lastMsg = settings.priceDbCache.first()
        val autoEnabled = settings.priceDbAutoUpdate.first()

        // Adjustment window: the light stage already computed it by cross-correcting the API archive and the authoritative calendar, so it is taken directly here,
        // no more repeated DataStore reads and no computing the same derivation twice.
        val adjustWindowDate = light.adjustWindowDate
        val nextAdjustWindowDate = light.nextAdjustWindowDate
        var windowStranded = false
        var windowRecordMissing = false
        var adjustWindowPrice: String? = null
        var adjustWindowDelta: Double? = null
        var strandedKeptDate: String? = null
        var strandedKeptPrice: String? = null
        // The effective day is computed once: the UI display ("effective from 11-13") and the library lookup (w1Eff) share the same basis
        val adjustWindowEffectiveDate: String? = light.adjustWindowEffectiveDate
        // Default province: shared by the window judgement and the card's price area (prices differ by province and grade,
        // so a record of "any province, any grade" cannot be used, or another province's price would show, e.g. 8.57 vs Guangdong's 8.63).
        val home = settings.defaultProvince.first().takeIf { it in OilPriceDbSyncer.PROVINCES } ?: OilPriceDbSyncer.PROVINCES[0]
        if (adjustWindowDate != null) {
            // W1 window adjustment judgement (follows the app's default province + 92# gasoline).
            // A library record's effective day = window day + 1 (the window takes effect at 24:00), so "window day + 1" is queried.
            val w1Eff = adjustWindowEffectiveDate ?: adjustWindowDate
            val w1Row = priceDao.getPrice(home, FuelGrades.GAS92, w1Eff)
            when {
                w1Row != null && !w1Row.isStranded -> {
                    windowStranded = false
                    adjustWindowPrice = NumberFormat.measure(w1Row.price)
                    // The change: the nearest non-stranded record of the same province and grade "before this period's effective day", subtracted
                    val prev = runCatching {
                        priceDao.getLatestNonStranded(
                            home, FuelGrades.GAS92,
                            LocalDate.parse(w1Eff).minusDays(1).toString(),
                        )
                    }.getOrNull()
                    if (prev != null) adjustWindowDelta = w1Row.price - prev.price
                }
                // True stranded: the window has a record marked isStranded; only then may "stranded · held" be said.
                w1Row != null -> {
                    windowStranded = true
                    // Holds the price of "the default province's 92# previous adjustment record" (e.g. the 10-15 window held the 09-25 ¥8.63),
                    // not the effective day 10-16 (showing the effective day would be ambiguous).
                    val kept = priceDao.getLatestNonStranded(home, FuelGrades.GAS92, w1Eff)
                    if (kept != null) {
                        strandedKeptDate = kept.effectiveDate.takeLast(5)
                        strandedKeptPrice = NumberFormat.measure(kept.price)
                    }
                }
                // Missing data: the window has no row at all (not topped up / cleaned / default province just switched). Taking the stranded branch
                // would assert "the commission confirmed holding" to the user and use the previous window's price to reinforce a wrong conclusion.
                else -> {
                    windowRecordMissing = true
                }
            }
        }

        // The version label was already computed in the light stage, no re-derivation here

        // —— The grid main block's annual change (used by the grid dialog) ——
        // Reuse the "adjustment details" page's pure-function path directly rather than writing another sum:
        // the details page filters by "default province + one grade + year"; the dialog uses the same basis (default province, 92#,
        // year = the main block's mainYear). Both share computePriceAdjustItems, so the numbers cannot diverge.
        // When the library read fails (tables not ready on a cold start) it degrades to 0; the dialog still opens, just showing zeros.
        var mainYearRise = 0.0
        var mainYearFall = 0.0
        var mainYearUpCount = 0
        var mainYearDownCount = 0
        var mainYearStrandedCount = 0
        runCatching {
            val rows = priceDao.getByProvinceGrade(home, FuelGrades.GAS92)
            val yearRows = rows.filter { it.effectiveDate.startsWith(mainYear) }
            val agg = computePriceAdjustItems(rows, yearRows)
            mainYearRise = agg.rise
            mainYearFall = agg.fall
            mainYearUpCount = agg.upCount
            mainYearDownCount = agg.downCount
            mainYearStrandedCount = yearRows.count { it.isStranded }
        }.onFailure {
            Log.w("KOiL", "main year adjust aggregate failed: ${it.javaClass.simpleName} ${it.message}")
        }

        _priceDbStatus.value = PriceDbStatus(
            latestDate = light.latest,
            latestSettledDate = light.latestSettled,
            total = light.total,
            provinceCount = provinceCount,
            gradeCount = gradeCount,
            adjustmentCount = adjustmentCount,
            collectedPeriods = collectedPeriods,
            earliestDate = earliestDate,
            mainYear = mainYear,
            mainPeriods = mainPeriods,
            mainWindowTotal = mainWindowTotal,
            mainFirstMonth = mainFirstMonth,
            mainLastMonth = mainLastMonth,
            mainYearRise = mainYearRise,
            mainYearFall = mainYearFall,
            mainYearUpCount = mainYearUpCount,
            mainYearDownCount = mainYearDownCount,
            mainYearStrandedCount = mainYearStrandedCount,
            syncHistory = parseSyncHistory(settings.priceDbHistory.first()),
            eiaConfigured = settings.eiaApiKey.first().isNotBlank() && settings.eiaEnabled.first(),
            initialized = light.total > 0,
            lastPriceChangeDate = light.latest.ifBlank { null },
            lastWindowChecked = light.lastWindowChecked.ifBlank { null },
            versionDate = light.versionDate,
            lastCheckedAt = light.lastCheckedAt,
            lastUpdatedAt = lastUpdatedAt.ifBlank { null },
            initializedAt = initAt,
            autoUpdateEnabled = autoEnabled,
            checkIntervalHours = (OilPriceDbSyncer.CHECK_INTERVAL_MS / (60 * 60 * 1000)).toInt(),
            lastOutcome = decodePriceDbOutcome(lastMsg),
            isStranded = light.isStranded,
            adjustWindowDate = adjustWindowDate,
            adjustWindowEffectiveDate = adjustWindowEffectiveDate,
            nextAdjustWindowDate = nextAdjustWindowDate,
            windowStranded = windowStranded,
            windowRecordMissing = windowRecordMissing,
            adjustWindowPrice = adjustWindowPrice,
            adjustWindowDelta = adjustWindowDelta,
            strandedKeptDate = strandedKeptDate,
            strandedKeptPrice = strandedKeptPrice,
            incompleteProvinceCount = incompleteProvinceCount,
            seedState = syncer.seedState,
            seedDone = syncer.seedDone,
            seedTotal = syncer.seedTotal,
            seedFailedCount = syncer.seedFailedCount,
            versionLabel = light.versionLabel,
            lastSyncSources = settings.priceDbLastSources.first(),
            // Gate flag: the light fields landed in the light stage, the heavy ones are complete only at this step
            lightLoaded = true,
            statsLoaded = true,
        )
    }

    /** Update now: a real network check (force=true, bypassing the switch and the 8h throttle) */
    fun checkPriceDbNow() {
        if (_priceDbUpdating.value) return
        _priceDbUpdating.value = true
        viewModelScope.launch {
            try {
                val result = syncer.checkAndUpdate(force = true)
                // Busy = a background Worker is running and this one was blocked by the mutex. The button's own spinner cannot cover that concurrency,
                // and with no hint before, the user thought the tap did nothing and tapped repeatedly. This is the only place Busy deserves to be seen.
                when {
                    result.outcome is PriceDbOutcome.Busy ->
                        _exportMessage.value = ExportNotice("pdb_busy")
                    // Success feedback for a manual trigger: row 3 folds the normal outcomes, so "N rows stored" has no outlet any more.
                    // A separate notice states the stored row count, alongside pdb_busy / pdb_update_failed,
                    // avoiding "tapped update now but cannot tell whether anything was stored".
                    result.success && result.newRecords > 0 ->
                        _exportMessage.value = ExportNotice("pdb_update_ok", listOf(result.newRecords))
                    // The check succeeded with nothing new (there really was no new data that day): say "nothing new" rather than "0 rows stored",
                    // the latter reads like a failure. Row 2's "last check" timestamp update is itself feedback.
                    result.success ->
                        _exportMessage.value = ExportNotice("pdb_update_none")
                    // A failed check does not always throw: both live sources failing comes back as success=false with no exception,
                    // and with no branch here the tap produced no feedback at all (offline users saw nothing happen).
                    else -> _exportMessage.value =
                        ExportNotice("pdb_update_failed", listOf(result.outcome.failureCode() ?: PriceDbFailure.UNKNOWN))
                }
                // A successful manual "update now" also fires the adjustment / window reminder (the same entry as the periodic Worker)
                syncer.notifyPriceChanges(context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _exportMessage.value = ExportNotice("pdb_update_failed", listOf(PriceDbFailure.EXCEPTION))
            } finally {
                _priceDbUpdating.value = false
                loadPriceDbStatus()
            }
        }
    }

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
        settings.homeMonthSpend,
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
            homeMonthSpend = args[17] as Boolean,
            loaded = true,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, SettingsUiState())

    fun setThemeMode(mode: AppSettings.ThemeMode) =
        viewModelScope.launch { settings.setThemeMode(mode) }

    fun setLanguage(lang: AppSettings.Language) =
        viewModelScope.launch { settings.setLanguage(lang) }

    fun setFloatingBottomBarStyle(style: String) =
        viewModelScope.launch { settings.setFloatingBottomBarStyle(style) }

    fun setPagerGestureMode(mode: String) =
        viewModelScope.launch { settings.setPagerGestureMode(mode) }

    fun setBlurEnabled(enabled: Boolean) =
        viewModelScope.launch { settings.setBlurEnabled(enabled) }

    fun setHomeMonthSpend(enabled: Boolean) =
        viewModelScope.launch { settings.setHomeMonthSpend(enabled) }

    fun setSwipeDismissEnabled(enabled: Boolean) =
        viewModelScope.launch { settings.setSwipeDismissEnabled(enabled) }

    fun setPredictiveBack(enabled: Boolean) =
        viewModelScope.launch { settings.setPredictiveBack(enabled) }

    fun setDefaultProvince(province: String) =
        viewModelScope.launch { settings.setDefaultProvince(province) }

    fun setDefaultOilGrade(grade: String) =
        viewModelScope.launch { settings.setDefaultOilGrade(grade) }

    fun setTankCapacity(capacity: Float) =
        viewModelScope.launch { settings.setTankCapacity(capacity) }

    fun setKeepLastGrade(keep: Boolean) =
        viewModelScope.launch { settings.setKeepLastGrade(keep) }

    fun setAbnormalThreshold(pct: Double) =
        viewModelScope.launch {
            // The threshold basis is unified in three places (the settings page decides): anomaly fuel economy 0..50
            settings.setAbnormalThreshold(pct.coerceIn(0.0, 50.0))
        }

    fun setPriceAlert(on: Boolean) =
        viewModelScope.launch { settings.setPriceAlert(on) }

    fun setNotifyEnabled(on: Boolean) =
        viewModelScope.launch { settings.setNotifyEnabled(on) }

    fun setLocationEnabled(on: Boolean) =
        viewModelScope.launch { settings.setLocationEnabled(on) }

    /** Locate and store the default province; returns true when the permission is granted and location succeeds, false without permission (the caller should request it) */
    fun locateAndSetProvince(onSuccess: (String) -> Unit = {}) {
        viewModelScope.launch {
            if (!locationHelper.hasPermission()) return@launch
            val province = locationHelper.getCurrentProvince()
            if (!province.isNullOrBlank()) {
                settings.setDefaultProvince(province)
                onSuccess(province)
            }
        }
    }

    fun hasLocationPermission(): Boolean = locationHelper.hasPermission()

    fun setPriceDbAutoUpdate(on: Boolean) =
        viewModelScope.launch { settings.setPriceDbAutoUpdate(on) }

    fun setDeviationThreshold(pct: Double) =
        viewModelScope.launch {
            // The threshold basis is unified in three places (the settings page decides): deviation threshold 1..50 (0 would alert on every refuel, with no useful meaning)
            val clamped = pct.coerceIn(1.0, 50.0)
            settings.setDeviationThreshold(clamped)
        }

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
