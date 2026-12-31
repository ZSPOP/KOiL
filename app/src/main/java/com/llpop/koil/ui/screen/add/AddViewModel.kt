package com.llpop.koil.ui.screen.add

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.local.RecordStore
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.oil.CrudeOilEstimator
import com.llpop.koil.data.oil.ForecastRefreshPolicy
import com.llpop.koil.data.oil.KOiLUsdCnyRateRepository
import com.llpop.koil.data.location.LocationHelper
import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.util.AppClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.llpop.koil.data.oil.Provinces
import com.llpop.koil.data.oil.FuelGrades

/** Entry page UI state */
data class AddUiState(
    val date: String = "",
    val oilGrade: String = "92",
    val mileage: String = "",
    val oilAmount: String = "",
    val payableAmount: String = "",
    val actualAmount: String = "",
    val currentPrice: Double? = null,
    val lastRecord: KOiLRecordEntity? = null,
    val province: String = Provinces.ALL[0],   // record province (decided by location / default province; used for the table unit price / adjustment window / deviation precheck / storage)
    val viewProvince: String = Provinces.ALL[0],  // view province (the 4-grid only; the province button switches only this, affecting nothing else)
    val versionLabel: String = "V——",       // price-database version label (V + latest adjustment window day)
    val priceMap: Map<String, Double> = emptyMap(),
    /** The four grades' change (yuan / litre, positive up, negative down) for the same province and source as [priceMap]. No entry when that grade's latest record is a stranded window — a stranded price has no change */
    val viewDeltas: Map<String, Double> = emptyMap(),
    /**
     * "Which adjustment this price comes from", the same basis as [viewDeltas] (MM-DD = the effective day of that grade's current record).
     * The home page's main cell bottom row reads "11-27 adjusted  down ¥0.35" — it says "this adjustment vs the previous one",
     * and no longer puts the previous record's date on the home page (that date is half a month away and easily read as stale data).
     */
    val viewDeltaPriceDates: Map<String, String> = emptyMap(),
    /**
     * The grade whose latest record is a stranded window. A stranded price has no change ([viewDeltas] has no entry), but the main cell's bottom row
     * still has to say "12-11 adjusted  stranded · no change" — otherwise the whole row empties as soon as a stranded window appears,
     * and the price's provenance looks lost.
     */
    val viewStranded: Set<String> = emptySet(),
    val precheck: PrecheckResult = PrecheckResult(),
    val isAdding: Boolean = false,
    val addSuccess: Boolean = false,
    val showProvincePicker: Boolean = false,
    val latestPriceDate: String? = null,
    val nextAdjustDate: String? = null,
    val daysUntilAdjust: Int = -1,
    val adjustUrgent: Boolean = false,
    val forecastAmount: Double? = null,          // the forecast change, yuan / tonne (positive up, negative down, always from the EIA / Tencent local estimate)
    val forecastSource: String? = null,          // estimate source: "EIA" (window magnitude estimate) / "Tencent" (single-day direction reference)
    val forecastDataDate: String? = null,        // EIA data as-of date (T+1 lag, the last segment missing on the window day), null for Tencent
    val forecastReleaseDate: String? = null,     // EIA's own release date of this data batch (about 3 days after dataDate), null when there is no incremental data
    val forecastSampleDays: Int? = null,         // trading days already counted in this window by EIA (10 days on the official basis), null for Tencent
    val forecastCollectingDays: Int? = null,     // nothing comparable exists at all (no usable history) → the card says the data is still accumulating and shows the day count; no single-day fallback is shown
    val forecastFxMissing: Boolean = false,      // the forecast is unavailable because the FX rate could not be fetched (no cache and all sources failed) → the empty state shows "fetching FX" instead of "to be checked"
    val forecastFxStale: Boolean = false,        // the FX snapshot used by this forecast is over 90 days old → a soft hint next to the error line
    val forecastStale: Boolean = false,          // the magnitude on screen is the last successful one: this refresh returned nothing, so it was kept instead of blanking the card
    val forecastStaleAt: Long = 0L,             // when that kept magnitude was obtained (ms); 0 = unknown, so the stale line is omitted rather than printing a wrong time
    val forecastWindowEmpty: Boolean = false,    // this round has no published EIA trading day yet (T+1), so the number is the live single-day source: same quantity, different reason
    val forecastDegraded: Boolean = false,      // EIA was asked for but the answer came from the single-day reference: the number changed meaning, not just value
    val perLiterEquivalent: Double? = null,      // equivalent yuan / litre (converted at the current grade's density)
    val showPriceAdjust: Boolean = false,        // the price-adjustment window reminder block (controlled by the settings page switch)
    /** Full-tank flag: the tank is full at the end of this refuel (the nozzle clicked off), independent of the volume; fuel economy settles by full-tank intervals */
    val isFullTank: Boolean = true,
    val tankCapacity: Float = 65f,
    val priceTrend: Map<String, Double> = emptyMap(), // grade -> change percentage (positive up, negative down, for the adjustment window suggestion)
    val locateMessage: String? = null,                 // one-shot location hint: the province code just switched to, resolved to a display name by the UI and cleared after showing
    /** Home page "this month / last month fuel cost" two columns: settings page switch, on by default */
    val showMonthSpend: Boolean = true,
    /** This month's total paid (yuan, up to and including spendDate) */
    val monthSpend: Double = 0.0,
    /** Last month's total paid (yuan, the whole calendar month) */
    val prevMonthSpend: Double = 0.0,
    /** The reference day of this month's range (yyyy-MM-dd): the title "as of M/D" and last month's year-month both derive from it, following todayFlow across midnight */
    val spendDate: String = "",
)

/** Live precheck result */
data class PrecheckResult(
    val isDuplicate: Boolean = false,
    val mileageDecreased: Boolean = false,
    val distanceKm: Double? = null,
    val priceDeviationPct: Double? = null,
    val priceDeviationExceeded: Boolean = false,
    val amountOverPayable: Boolean = false,
    val oilOverTank: Boolean = false,
    val isReady: Boolean = false,
    // Localized message: key maps to strings.xml, args are placeholder parameters (translated by stringResource in the UI layer)
    val messageKey: String = "default",
    val messageArgs: List<Any> = emptyList(),
)

private val GRADE_CODES = FuelGrades.ALL

@OptIn(kotlinx.coroutines.FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AddViewModel(
    private val recordDao: KOiLRecordDao,
    private val recordStore: RecordStore,
    private val priceDao: KOiLPriceDao,
    private val settings: AppSettings,
    private val locationHelper: LocationHelper,
    private val syncer: OilPriceDbSyncer,
    private val estimator: CrudeOilEstimator,
    private val fxRepository: KOiLUsdCnyRateRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AddUiState())
    val uiState: StateFlow<AddUiState> = _uiState.asStateFlow()

    /** Precheck debounce signal: the library is really queried only after 180 ms of input pause, so input jitter does not hammer the DB */
    private val precheckFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** The precheck rules themselves: stateless, handed the current form and today's date, returns the banner and the payable text */
    private val precheckEngine = AddPrecheckEngine(recordDao = recordDao, syncer = syncer)

    private val dateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    /** Day-rollover signal: price / trend queries must use the "today" truncation; capturing today at init as a constant is wrong */
    private val todayFlow = MutableStateFlow(AppClock.today().format(dateFormatter))

    /** Whether the user has manually switched the "view province": once switched, changes of the default province no longer override it, so the province being viewed is not bumped */
    private var viewProvincePinned = false

    /**
     * Whether the grade was picked by hand for the record currently being filled in: once picked, neither a new latest
     * record nor a change of the settings default overrides it, so a half-filled form keeps the grade it is being
     * filled for. Cleared after the record is stored, so the next one starts in "follow the last" mode again.
     */
    private var gradePinned = false

    /**
     * Slice of [scheduleDayRefresh]'s sleep: the date is re-read at most this often while the view model lives, so a device clock that jumps is noticed
     * within fifteen minutes instead of at the old clock's midnight. Pure local comparison, nothing is reloaded unless the day actually changed.
     */
    private val DAY_REFRESH_SLICE_MS = 15L * 60 * 1000

    // ===== Forecast card =====
    // The estimate, its persisted snapshot and the manual refresh live in the controller; the flows and the entry
    // point below are thin delegations so the screen keeps talking to one object.
    private val forecast = AddForecastController(
        priceDao = priceDao,
        settings = settings,
        estimator = estimator,
        fxRepository = fxRepository,
        state = _uiState,
        today = { todayFlow.value },
        scope = viewModelScope,
    )

    /** True while a manual refresh is fetching: the top bar's refresh action turns until the new magnitude lands */
    val forecastRefreshing: StateFlow<Boolean> = forecast.refreshing

    /**
     * Result of the last **manual** refresh, for the page's notice. Automatic triggers (day rollover, FX arriving, opening
     * the page) do not publish here: they are not something the user asked for, so they must not answer back.
     * A SharedFlow rather than a state field: two identical results in a row ("nothing new", twice) are two events.
     */
    internal val forecastNotice: SharedFlow<ForecastRefreshOutcome> = forecast.notice

    /**
     * Manual refresh entry (the home page's refresh action in the top bar).
     *
     * Lifts the 10-minute throttle **and** drops the EIA series cache: an explicit tap means "go and ask now", while both
     * of those guards exist only to keep automatic triggers from re-requesting data that cannot have changed.
     *
     * Publishes the outcome to [forecastNotice]: a tap that changes nothing and a tap that failed look identical on the
     * card, and the difference is exactly what the user needs to know.
     */
    fun refreshForecastNow() = forecast.refreshNow()

    /** The home page came back to the foreground (see [AddForecastController.onResumed]) */
    fun onHomeResumed() = forecast.onResumed()

    // ===== Price library subscriptions =====
    // The 4-grid, the current unit price, the trend, the adjustment window and the month spend are long-lived
    // subscriptions over the library; they live in the feed and only write back into this state.
    private val priceFeed = AddPriceFeed(
        priceDao = priceDao,
        recordDao = recordDao,
        settings = settings,
        state = _uiState,
        todayFlow = todayFlow,
        forecast = forecast,
        onPriceChanged = { updatePayable() },
        scope = viewModelScope,
    )

    init {
        val today = AppClock.today().format(dateFormatter)
        _uiState.update { it.copy(date = today) }
        scheduleDayRefresh()

        // Since FX rates became runtime-fetched (cache first + background refresh), the forecast may finish before the new rate:
        // a background refresh coming back must recompute once, otherwise the user sees a magnitude computed with the old rate until the next
        // 8-hour periodic refresh. Listen to `refreshed`, not to the snapshot StateFlow: the snapshot also republishes the disk cache
        // after a cold start, and that is not new data — recomputing on it made every launch compute the estimate twice.
        viewModelScope.launch {
            fxRepository.refreshed.collect {
                forecast.onFxRefreshed()
            }
        }

        // Home page "this month / last month fuel cost": re-subscribed across day rollover with todayFlow; record add / edit / delete is pushed by the DAO's SUM Flow on its own
        priceFeed.observeMonthSpend()

        // Resolve a cross-year upcoming window even when automatic price sync is throttled or disabled.
        viewModelScope.launch { syncer.refreshUpcomingWindow() }

        // Debounced precheck execution (runPrecheck only emits the signal)
        viewModelScope.launch {
            precheckFlow.debounce(180).collect { doRunPrecheck() }
        }

        // Initial config read in parallel: 4 settings items + 5 latest-record paths concurrently (avoiding 5 serial first / getLatest waits)
        viewModelScope.launch {
            coroutineScope {
                val provinceD = async { settings.defaultProvince.first() }
                val keepGradeD = async { settings.keepLastGrade.first() }
                val defaultGradeD = async { settings.defaultOilGrade.first() }
                val tankD = async { settings.tankCapacity.first() }
                val lastD = async { recordDao.getLatest() }
                val province = provinceD.await()
                val keepGrade = keepGradeD.await()
                val defaultGrade = defaultGradeD.await()
                val tank = tankD.await()
                val last = lastD.await()
                val grade = if (keepGrade && last?.oilGrade != null) last.oilGrade else defaultGrade
                _uiState.update {
                    it.withGrade(grade).copy(
                        province = province,
                        viewProvince = province,
                        lastRecord = last,
                        tankCapacity = tank,
                    )
                }
            }
            // Reactive subscription (resident; refreshes automatically after a top-up / adjustment update, avoiding a blank on a cold start)
            priceFeed.startPriceObservers()
            // The "last refuel" card is subscribed resident — any entry (this page / records page / detail page) adding, editing or deleting a record refreshes it at once
            viewModelScope.launch {
                recordDao.observeLatest().collect { last ->
                    val keep = settings.keepLastGrade.first()
                    val lastGrade = FuelGrades.normalize(last?.oilGrade)
                    if (!gradePinned && keep && lastGrade != null && _uiState.value.oilGrade != lastGrade) {
                        _uiState.value = _uiState.value.withGrade(lastGrade).copy(lastRecord = last)
                        runPrecheck()
                    } else {
                        _uiState.update { it.copy(lastRecord = last) }
                    }
                }
            }
            // The library row count changed (top-up finished / cleared) → refresh the price trend + adjustment window + version label
            viewModelScope.launch {
                priceDao.observeCount().distinctUntilChanged().collect { count ->
                    if (count > 0) {
                        priceFeed.loadViewProvinceTrend()
                        priceFeed.loadAdjustInfo()
                    }
                }
            }
            // Estimate period refresh — after a crude overnight change the home page does not keep an old estimate (8h granularity, aligned with the sync period; the first run happens immediately)
            viewModelScope.launch { forecast.runPeriodicRefreshLoop() }
            runPrecheck()
        }
        // Keep listening to the tank capacity setting (effective immediately after a settings page change)
        viewModelScope.launch {
            settings.tankCapacity.collect { tank ->
                _uiState.value = _uiState.value.copy(tankCapacity = tank)
                runPrecheck()
            }
        }
        // Keep listening to the "reuse the previous grade" switch + the default grade: effective on the entry page immediately after a settings page change
        viewModelScope.launch {
            combine(settings.keepLastGrade, settings.defaultOilGrade) { keep, def -> keep to def }
                .collect { (keep, def) ->
                    // A grade picked by hand outranks the settings default; changing it mid-entry would silently rewrite
                    // a choice the user already made
                    if (gradePinned) return@collect
                    val last = _uiState.value.lastRecord
                    val grade = if (keep && last?.oilGrade != null) last.oilGrade else def
                    if (_uiState.value.oilGrade != grade) {
                        _uiState.value = _uiState.value.withGrade(grade)
                        runPrecheck()
                    }
                }
        }
        // Default province changed (settings page edit / automatic location at start-up) → the entry page's record province follows;
        // the view province follows only if the user has not switched it manually, so the 4-grid province being viewed is not overridden
        viewModelScope.launch {
            settings.defaultProvince.distinctUntilChanged().collect { province ->
                val state = _uiState.value
                val view = if (viewProvincePinned) state.viewProvince else province
                if (state.province != province || state.viewProvince != view) {
                    _uiState.update { it.copy(province = province, viewProvince = view) }
                    priceFeed.loadAdjustInfo()
                    runPrecheck()
                }
            }
        }
        // Keep listening to the "price-adjustment window reminder" switch: the home page block shows / hides immediately after a settings page toggle
        viewModelScope.launch {
            settings.priceAlert.collect { on ->
                _uiState.value = _uiState.value.copy(showPriceAdjust = on)
            }
        }
        // Recompute the forecast as soon as the EIA source switch changes, bypassing the automatic refresh throttle.
        // The initial value is skipped because the periodic loop already performs the cold-start estimate.
        viewModelScope.launch {
            settings.eiaEnabled
                .distinctUntilChanged()
                .drop(1)
                .collect { forecast.onEiaSourceChanged() }
        }
        // The other way the EIA answer can start working: a key that was failing now connects. The switch never flips,
        // so the collector above stays silent and the card would sit on the Tencent fallback until the eight-hour cycle
        // even though the settings page just reported "connected". The signal is written by the settings page alone.
        viewModelScope.launch {
            var previous: Long? = null
            settings.eiaProbeSucceededAt.collect { at ->
                if (ForecastRefreshPolicy.shouldRefreshOnProbeSuccess(previous, at)) {
                    forecast.onEiaSourceChanged()
                }
                previous = at
            }
        }
        // Keep listening to the API adjustment window / forecast: after a settings page "update now" or an automatic sync write, the home page block refreshes automatically
        viewModelScope.launch {
            settings.priceDbNextAdjustment.distinctUntilChanged().collect { priceFeed.loadAdjustInfo() }
        }
        // Every completed price-library check, changed rows or not: "already up to date" is still a fresh look at the
        // adjustment window, and the forecast has to be recomputed with it. Without this a check that finds no new rows
        // leaves the estimate on whatever day it was last computed, which is exactly how the card kept showing 12-15
        // after the 12-18 batch had already been published.
        viewModelScope.launch {
            settings.priceDbLastCheckAt.distinctUntilChanged().collect { priceFeed.loadAdjustInfo() }
        }
        // The authoritative window calendar too: "re-validate" rewrites priceDbAdjustDates without touching priceDbNextAdjustment, and without this the
        // forecast card's head keeps the old day until something else happens to reload it (the calendar is the source the window day is resolved from).
        viewModelScope.launch {
            settings.priceDbAdjustDates.distinctUntilChanged().collect { priceFeed.loadAdjustInfo() }
        }
        // Keep listening to the deviation threshold setting
        viewModelScope.launch {
            settings.deviationThreshold.collect {
                runPrecheck()
            }
        }
    }

    /**
     * Day-rollover refresh: the entry page's date is fixed to "today", but the page may stay open across midnight.
     * After the next day's 0:00 the date, price Flow, adjustment window and precheck all refresh together, avoiding storing at yesterday's prices.
     *
     * Sleeps in slices instead of one stretch to the next midnight: the device clock can jump (manual date change, time-zone switch, NTP correction),
     * and a single delay computed from the old clock keeps counting real time, so the page stayed pinned to the old day for the whole stretch it
     * happened to be in. A slice is a pure local comparison — no IO, no network — and fifteen minutes of lag is already far below the harm of
     * showing yesterday's date and prices; a day that did not change does nothing at all (no recomposition, no reload).
     */
    private fun scheduleDayRefresh() {
        viewModelScope.launch {
            while (true) {
                val remaining = AppClock.today()
                    .plusDays(1)
                    .atStartOfDay(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli() - AppClock.millis()
                delay(remaining.coerceIn(1_000L, DAY_REFRESH_SLICE_MS))

                val newToday = AppClock.today().format(dateFormatter)
                if (newToday == todayFlow.value) continue
                todayFlow.value = newToday
                _uiState.update { it.copy(date = newToday) }
                priceFeed.loadAdjustInfo()
                runPrecheck()
            }
        }
    }

    /**
     * Set the grade and recompute "equivalent X yuan / litre" at the new density.
     * Every "grade auto-follow" path (init, follow the previous record, follow the settings default grade, manual switch) goes through here,
     * missing one leaves the equivalent value on the old grade's number until the next network refresh.
     */
    private fun AddUiState.withGrade(grade: String): AddUiState = copy(
        oilGrade = grade,
        perLiterEquivalent = forecastAmount?.let { amount -> perLiterPerTon(amount, grade) },
    )

    fun showProvincePicker() { _uiState.value = _uiState.value.copy(showProvincePicker = true) }
    fun dismissProvincePicker() { _uiState.value = _uiState.value.copy(showProvincePicker = false) }

    fun setOilGrade(grade: String) {
        gradePinned = true
        _uiState.update { it.withGrade(grade) }
        runPrecheck()
    }

    /** Province switch (the 4-grid's top right) → change the view province only (observeViewProvincePrices refreshes the 4-grid automatically, unaffected: record province / table unit price / adjustment window / precheck / storage) */
    fun setProvince(province: String) {
        viewProvincePinned = true
        _uiState.update { it.copy(viewProvince = province, showProvincePicker = false) }
    }

    /** Locate live and update the province: switch back to the real province (write the record province into settings + sync the 4-grid view province) */
    fun locateProvince() {
        if (!locationHelper.hasPermission()) return
        viewModelScope.launch(Dispatchers.IO) {
            // Plan A: any active location trigger turns the automatic location switch on (including the first grant), not depending on whether this run succeeds at once
            settings.setLocationEnabled(true)
            val province = locationHelper.getCurrentProvince()
            if (province != null) {
                // Active location means "return to the real province", releasing the manual view-province lock
                viewProvincePinned = false
                // locateMessage carries the province code ("GD", not "Guangdong"); the UI layer resolves it through
                // Provinces.labelRes before formatting, so the hint follows the app locale and never shows a raw code
                _uiState.update {
                    it.copy(
                        province = province,
                        viewProvince = province,
                        locateMessage = province,
                    )
                }
                settings.setDefaultProvince(province)
                priceFeed.loadAdjustInfo()
            }
        }
    }

    /** Clear the location success hint (called by the UI after showing the toast) */
    fun clearLocateMessage() {
        _uiState.value = _uiState.value.copy(locateMessage = null)
    }

    /** Clear the one-shot "added" state (called by the UI after consuming it, avoiding a repeated hint) */
    fun consumeAddSuccess() {
        if (_uiState.value.addSuccess) {
            _uiState.value = _uiState.value.copy(addSuccess = false)
        }
    }

    fun setMileage(mileage: String) {
        _uiState.value = _uiState.value.copy(mileage = mileage)
        runPrecheck()
    }

    fun setOilAmount(amount: String) {
        _uiState.value = _uiState.value.copy(oilAmount = amount)
        updatePayable()
        runPrecheck()
    }

    fun setActualAmount(amount: String) {
        _uiState.value = _uiState.value.copy(actualAmount = amount)
        runPrecheck()
    }

    /** Payable amount = volume × current price (computed automatically, read-only display; cleared when price / volume is invalid, never keeping an old value) */
    private fun updatePayable() {
        val state = _uiState.value
        val amount = state.oilAmount.toDoubleOrNull()
        val price = state.currentPrice
        val payable = if (amount != null && amount.isFinite() && amount > 0 &&
            price != null && price.isFinite() && price > 0
        ) {
            (amount * price).takeIf { it.isFinite() && it >= 0 }
        } else null
        _uiState.update {
            it.copy(payableAmount = payable?.let { v -> String.format(Locale.ROOT, "%.2f", v) } ?: "")
        }
    }

    /** Reuse the last refuel in one tap: grade / volume / paid (the current price refreshes automatically via observeCurrentPrice).
     *  The previous mileage is not reused — reusing an old value would trip the "decreasing mileage" block, so it is cleared for the user to type the new mileage. */
    fun applyLastRecord() {
        val last = _uiState.value.lastRecord ?: return
        val grade = last.oilGrade ?: "92"
        // One tap on "reuse the last one" is an explicit choice for this entry, so it locks the grade the same way a tap on the grade itself does
        gradePinned = true
        _uiState.update {
            it.withGrade(grade).copy(
                mileage = "",
                // Double.toString writes "45.0", leaving a pointless decimal point in the field, so integer / decimal adapts
                oilAmount = last.oilAmount.editText(),
                actualAmount = last.actualAmount.editText(),
            )
        }
        updatePayable()
        runPrecheck()
    }

    /** Fill the field with a number: integers without ".0" (the same basis as the edit card) */
    private fun Double.editText(): String =
        if (isFinite() && this % 1.0 == 0.0) toLong().toString() else toString()

    /** Live precheck entry: the debounce signal (actual execution in doRunPrecheck) */
    private fun runPrecheck() {
        precheckFlow.tryEmit(Unit)
    }

    /** Live precheck: the rules live in [AddPrecheckEngine]; this only feeds it the current form and writes the answer back */
    private suspend fun doRunPrecheck() {
        val outcome = precheckEngine.evaluate(_uiState.value, todayFlow.value)
        _uiState.update {
            it.copy(
                payableAmount = outcome.payableAmount,
                precheck = outcome.precheck,
            )
        }
    }

/** Add the record to Room */
/** Full-tank flag (the nozzle-click judgement belongs to the user; when unsure treat it as not full — better to merge an interval than close it early) */
    fun setFullTank(v: Boolean) { _uiState.value = _uiState.value.copy(isFullTank = v) }

    fun addRecord() {
        viewModelScope.launch {
            if (_uiState.value.isAdding) return@launch
            _uiState.value = _uiState.value.copy(isAdding = true)
            try {
                // The debounced precheck (180ms) holds a snapshot of the old input: if the user breaks a field and taps save immediately,
                // the old isReady lets it through → toDouble() throws and is swallowed as "add failed", or the old duplicate / deviation conclusion is stored.
                // Before saving, the full precheck runs once synchronously on "the current input", then decides whether to let it through.
                doRunPrecheck()
                val state = _uiState.value
                val mileage = state.mileage.toDoubleOrNull()
                val oilAmount = state.oilAmount.toDoubleOrNull()
                val actual = state.actualAmount.toDoubleOrNull()
                if (!state.precheck.isReady || state.date.isBlank() ||
                    mileage == null || oilAmount == null || actual == null
                ) {
                    _uiState.update { it.copy(isAdding = false) }
                    return@launch
                }
                val record = KOiLRecordEntity(
                    reoilDate = state.date,
                    mileage = mileage,
                    oilAmount = oilAmount,
                    // With no reference price and payable not typed, payable is booked as paid (aligned with the back-entry card), avoiding a 0 yuan row that breaks the overview
                    payableAmount = state.payableAmount.toDoubleOrNull() ?: actual,
                    actualAmount = actual,
                    oilPrice = state.currentPrice,
                    oilGrade = state.oilGrade,
                    province = state.province,
                    source = "entry_page",
                    isFullTank = state.isFullTank,
                )
                // Goes through RecordStore: re-entering after a delete writes an undo mark, otherwise the next push would delete it again
                recordStore.insert(record)
                // The success state and hint are cleared explicitly by the UI after consuming — setting true then immediately false in the same coroutine would merge into one emission
                // and the UI would never see the success state; and the runPrecheck() right after would flush the "added" banner back to "default".
                // The precheck is not re-run after the input area is cleared.
                // The record is stored, so the grade lock has served its purpose: the next entry starts by following the
                // latest record again, which is what "reuse the last grade" promises
                gradePinned = false
                _uiState.update {
                    it.copy(
                        isAdding = false,
                        addSuccess = true,
                        mileage = "",
                        oilAmount = "",
                        payableAmount = "",
                        actualAmount = "",
                        isFullTank = true,
                        precheck = PrecheckResult(messageKey = "added"),
                    )
                }
                // Refresh the last record (after success lastRecord must be the newest one, for "reuse the last one")
                val last = recordDao.getLatest()
                _uiState.update { it.copy(lastRecord = last) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                // Cancellation is not "storing failed": it must propagate, otherwise leaving the page is recorded as an add_failed
                throw e
            } catch (e: Exception) {
                // The user still sees only fixed text (no database internals exposed), but a trace must be left:
                // otherwise "the record will not store" can only be guessed on site as a validation rejection or a DB error.
                android.util.Log.w("KOiL", "add record failed: ${e.message}")
                _uiState.value = _uiState.value.copy(
                    isAdding = false,
                    // Fixed failure text, never exposing the database's internal exception text
                    precheck = PrecheckResult(messageKey = "add_failed"),
                )
            }
        }
    }
}

/**
 * Yuan / tonne → yuan / litre: 92/95/98 gasoline at 1316 litres / tonne, 0# diesel at 1205 litres / tonne, two decimals kept.
 * Extracted as a top-level function so the density basis has a single definition point and unit tests can cover it directly.
 */
internal fun perLiterPerTon(amountPerTon: Double, oilGrade: String): Double {
    val litersPerTon = if (oilGrade == "0") 1205.0 else 1316.0
    return NumberFormat.roundToHundredth(amountPerTon / litersPerTon)
}

/**
 * What one forecast recompute actually did, for the manual entry's notice.
 *
 * [Updated] is reserved for "the source's data date moved forward". A successful request that comes back with the same
 * date is [Unchanged], not [Updated]: nothing the user reads on the card has changed, and calling that an update would
 * promise news that is not there.
 *
 * [Degraded] and [LiveRefreshed] exist because a data date is not always available to compare. The single-day path is a
 * live intraday delta with no date, so the older "date moved or not" test could only ever call it unchanged: with EIA
 * switched on, a primary-source failure that fell back to Tencent was reported as "already up to date" while the card had
 * in fact switched quantity. [Degraded] names that fallback (the user has to know the number is now a single-day
 * direction), and [LiveRefreshed] is the same source answering on purpose — a live value is re-read, never "nothing newer".
 *
 * [WindowEmpty] is the same fallback for a different reason: EIA answered, but this round has no published trading day
 * yet, so the single-day source stands in until it does. It is not [Degraded] because blaming the source would be false —
 * the engine is fine, the round is simply younger than one publication cycle.
 *
 * [Collecting] is a state of its own rather than a kind of [Failed]: the request succeeded and the window simply has too
 * few trading days behind it to compare. Reporting that as a failure tells the user to retry something that only time can
 * fix, so the notice says how far along the accumulation is instead.
 */
internal sealed interface ForecastRefreshOutcome {
    data object Updated : ForecastRefreshOutcome
    data object Unchanged : ForecastRefreshOutcome
    data object Degraded : ForecastRefreshOutcome
    data object WindowEmpty : ForecastRefreshOutcome
    data object LiveRefreshed : ForecastRefreshOutcome
    data object Failed : ForecastRefreshOutcome
    data class Collecting(val tradingDays: Int) : ForecastRefreshOutcome
}
