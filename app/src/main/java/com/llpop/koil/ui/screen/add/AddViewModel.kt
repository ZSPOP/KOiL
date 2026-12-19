package com.llpop.koil.ui.screen.add

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.local.RecordStore
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.oil.CrudeOilEstimator
import com.llpop.koil.data.oil.ForecastSnapshot
import com.llpop.koil.data.oil.KOiLUsdCnyRateRepository
import com.llpop.koil.data.oil.OilPriceDateUtil
import com.llpop.koil.data.location.LocationHelper
import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.data.oil.PriceLookup
import com.llpop.koil.data.oil.resolveNextWindowDate
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.domain.logic.RecordValidator
import com.llpop.koil.util.AppClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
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
    val forecastCollectingDays: Int? = null,     // the window has no trading day at all yet (EIA publishes T+1) → the card says the data is still accumulating and shows 0 days; no single-day fallback is shown
    val forecastFxMissing: Boolean = false,      // the forecast is unavailable because the FX rate could not be fetched (no cache and all sources failed) → the empty state shows "fetching FX" instead of "to be checked"
    val forecastFxStale: Boolean = false,        // the FX snapshot used by this forecast is over 90 days old → a soft hint next to the error line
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

/** The home page "this month / last month fuel cost" subscription result: show is the settings switch, the rest are total paid (yuan) */
private data class MonthSpendView(
    val show: Boolean,
    val cur: Double,
    val prev: Double,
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

    /** Estimate period refresh interval (8h, aligned with the price sync throttle) */
    private val OIL_ESTIMATE_REFRESH_MS = 8L * 60 * 60 * 1000

    /** Minimum refresh interval for the forecast magnitude: writes of the adjustment window frequently trigger loadPriceAdjustInfo, avoid hitting the EIA API every time */
    private val FORECAST_MIN_INTERVAL_MS = 10L * 60 * 1000

    /**
     * Slice of [scheduleDayRefresh]'s sleep: the date is re-read at most this often while the view model lives, so a device clock that jumps is noticed
     * within fifteen minutes instead of at the old clock's midnight. Pure local comparison, nothing is reloaded unless the day actually changed.
     */
    private val DAY_REFRESH_SLICE_MS = 15L * 60 * 1000

    /** Time of the last successful estimate (0 = never succeeded); failures are not recorded so the next trigger can retry at once */
    private var lastForecastAt = 0L

    private val _forecastRefreshing = MutableStateFlow(false)

    /** True while a manual refresh is fetching: the top bar's refresh action turns until the new magnitude lands */
    val forecastRefreshing: StateFlow<Boolean> = _forecastRefreshing.asStateFlow()

    private val _forecastNotice = MutableSharedFlow<ForecastRefreshOutcome>(extraBufferCapacity = 1)

    /**
     * Result of the last **manual** refresh, for the page's notice. Automatic triggers (day rollover, FX arriving, opening
     * the page) do not publish here: they are not something the user asked for, so they must not answer back.
     * A SharedFlow rather than a state field: two identical results in a row ("nothing new", twice) are two events.
     */
    internal val forecastNotice: SharedFlow<ForecastRefreshOutcome> = _forecastNotice.asSharedFlow()

    /**
     * Manual refresh entry (the home page's refresh action in the top bar).
     *
     * Lifts the 10-minute throttle **and** drops the EIA series cache: an explicit tap means "go and ask now", while both
     * of those guards exist only to keep automatic triggers from re-requesting data that cannot have changed.
     *
     * Publishes the outcome to [forecastNotice]: a tap that changes nothing and a tap that failed look identical on the
     * card, and the difference is exactly what the user needs to know.
     */
    fun refreshForecastNow() {
        if (_forecastRefreshing.value) return
        lastForecastAt = 0L
        estimator.invalidateEiaCache()
        _forecastRefreshing.value = true
        viewModelScope.launch {
            try {
                _forecastNotice.tryEmit(refreshForecast())
            } finally {
                _forecastRefreshing.value = false
            }
        }
    }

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
                lastForecastAt = 0L // lift the 10-minute throttle so a rate change reaches the forecast immediately
                refreshForecast()
            }
        }

        // Home page "this month / last month fuel cost": re-subscribed across day rollover with todayFlow; record add / edit / delete is pushed by the DAO's SUM Flow on its own
        observeMonthSpend()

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
            observeViewProvincePrices()
            observeCurrentPrice()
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
                        loadViewProvinceTrend()
                        loadPriceAdjustInfo()
                    }
                }
            }
            // Estimate period refresh — after a crude overnight change the home page does not keep an old estimate (8h granularity, aligned with the sync period; the first refresh is triggered by the top-up)
            viewModelScope.launch {
                while (true) {
                    delay(OIL_ESTIMATE_REFRESH_MS)
                    refreshForecast()
                }
            }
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
                    loadPriceAdjustInfo()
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
        // Keep listening to the API adjustment window / forecast: after a settings page "update now" or an automatic sync write, the home page block refreshes automatically
        viewModelScope.launch {
            settings.priceDbNextAdjustment.distinctUntilChanged().collect { loadPriceAdjustInfo() }
        }
        // The authoritative window calendar too: "re-validate" rewrites priceDbAdjustDates without touching priceDbNextAdjustment, and without this the
        // forecast card's head keeps the old day until something else happens to reload it (the calendar is the source the window day is resolved from).
        viewModelScope.launch {
            settings.priceDbAdjustDates.distinctUntilChanged().collect { loadPriceAdjustInfo() }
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
                loadPriceAdjustInfo()
                runPrecheck()
            }
        }
    }

    /**
     * The home page "this month / last month fuel cost" two-column data.
     *
     * Basis (finalized): only the paid actualAmount; this month is "the 1st to today" (today included),
     * last month is the whole calendar month (the 1st to the last day); payable is ignored and no month-over-month percentage is computed.
     * Ranges compare as yyyy-MM-dd strings, left-closed right-open, going through the reoilDate index without reading the whole table.
     * SUM returns NULL for an empty range, normalized to 0.0 here — "no refuel this month" is itself valid information, showing ¥0.00.
     */
    private fun observeMonthSpend() {
        viewModelScope.launch {
            combine(
                settings.homeMonthSpend,
                todayFlow,
            ) { show, today -> show to today }
                .distinctUntilChanged()
                .flatMapLatest { (show, todayStr) ->
                    if (!show) {
                        // With the switch off, do not query: that whole home block is not composed, only the switch state is synced here
                        flowOf(MonthSpendView(show = false, cur = 0.0, prev = 0.0))
                    } else {
                        val today = LocalDate.parse(todayStr)
                        val monthStart = today.withDayOfMonth(1)
                        combine(
                            recordDao.observeActualSum(monthStart.toString(), today.plusDays(1).toString()),
                            recordDao.observeActualSum(monthStart.minusMonths(1).toString(), monthStart.toString()),
                        ) { cur, prev -> MonthSpendView(show = true, cur = cur ?: 0.0, prev = prev ?: 0.0) }
                    }
                }
                .collect { view ->
                    _uiState.update {
                        it.copy(
                            showMonthSpend = view.show,
                            monthSpend = view.cur,
                            prevMonthSpend = view.prev,
                            spendDate = todayFlow.value,
                        )
                    }
                }
        }
    }

    /** 4-grid reactive: observes the view province's four grades' latest prices, refreshing automatically on library writes (top-up / adjustment update) */
    private fun observeViewProvincePrices() {
        viewModelScope.launch {
            combine(
                _uiState.map { it.viewProvince }.distinctUntilChanged(),
                todayFlow,
            ) { province, today -> province to today }
                .distinctUntilChanged()
                .flatMapLatest { (p, today) ->
                    // The latest price "effective as of today" (the next day's price does not show before the window day's 24:00); todayFlow re-subscribes across midnight
                    combine(
                        priceDao.observeNewestUpTo(p, FuelGrades.GAS92, today),
                        priceDao.observeNewestUpTo(p, FuelGrades.GAS95, today),
                        priceDao.observeNewestUpTo(p, FuelGrades.GAS98, today),
                        priceDao.observeNewestUpTo(p, FuelGrades.DIESEL0, today),
                    ) { a, b, c, d -> listOfNotNull(a, b, c, d) }
                }
                .collect { prices ->
                    val map = prices.filter { it.price > 0 }.associate { entry ->
                        val key = FuelGrades.normalize(entry.grade) ?: FuelGrades.DIESEL0
                        key to entry.price
                    }
                    // The four grades' change must be computed together with viewProvince: the home page 2×2's price source is this
                    // priceMap (re-subscribed when the province switches); if the badge kept using the "default province"'s library price difference, it would not move after switching.
                    // Basis matches "currently effective price": the latest record is not stranded → subtract the previous non-stranded record;
                    // the latest record is stranded → the change itself is empty (stranded has no change), but the date must still stay:
                    // the main cell's bottom row says "12-11 adjusted  stranded · no change", which relies exactly on this date + stranded flag.
                    val gradeOf: (com.llpop.koil.data.local.entity.KOiLPriceEntity) -> String? = { entry ->
                        FuelGrades.normalize(entry.grade)
                    }
                    // Always switch to the "window day" rather than the record's effective day: effective day = window day + 1,
                    // and the main cell's bottom row must say which window this round of adjustment was carried out in (12-10 adjusted),
                    // while the effective day reads one day later, looking as if it has not happened yet.
                    val windowDayOf: (String) -> String = { eff ->
                        runCatching {
                            LocalDate.parse(eff).minusDays(1).toString().takeLast(5)
                        }.getOrDefault(eff.takeLast(5))
                    }
                    val deltas = prices
                        .filter { it.price > 0 && !it.isStranded }
                        .mapNotNull { entry ->
                            val grade = gradeOf(entry) ?: return@mapNotNull null
                            val prevDate = runCatching {
                                LocalDate.parse(entry.effectiveDate).minusDays(1).toString()
                            }.getOrNull() ?: return@mapNotNull null
                            val prev = priceDao.getLatestNonStranded(entry.province, entry.grade, prevDate)
                                ?: return@mapNotNull null
                            grade to ((entry.price - prev.price) to windowDayOf(entry.effectiveDate))
                        }
                    // The date and stranded flag cover all grades (including stranded windows), shared by the two branches of the main cell's bottom row
                    val priceDates = prices
                        .filter { it.price > 0 }
                        .mapNotNull { entry -> gradeOf(entry)?.let { it to windowDayOf(entry.effectiveDate) } }
                        .toMap()
                    val strandedGrades = prices
                        .filter { it.price > 0 && it.isStranded }
                        .mapNotNull { entry -> gradeOf(entry) }
                        .toSet()
                    _uiState.update {
                        it.copy(
                            priceMap = map,
                            viewDeltas = deltas.associate { e -> e.first to e.second.first },
                            viewDeltaPriceDates = priceDates,
                            viewStranded = strandedGrades,
                        )
                    }
                    // Recompute the 4-grid trend immediately after the view province / price changes, instead of relying only on row-count changes
                    loadViewProvinceTrend()
                }
        }
    }

    /** 4-grid price trend: latest price vs the previous adjustment day (triggered by price changes / a top-up finishing) */
    private fun loadViewProvinceTrend() {
        viewModelScope.launch {
            val province = _uiState.value.viewProvince
            val map = _uiState.value.priceMap
            val today = todayFlow.value
            val trend = mutableMapOf<String, Double>()
            for (key in GRADE_CODES) {
                val p = map[key]
                if (p != null) {
                    val prev = priceDao.getPrevious(province, key, today)
                    if (prev != null && prev.price > 0) {
                        trend[key] = (p - prev.price) / prev.price * 100
                    }
                }
            }
            _uiState.update { it.copy(priceTrend = trend) }
        }
    }

    /** Current grade price reactive: refreshes automatically when province / grade changes or on a library write (record province) */
    private fun observeCurrentPrice() {
        viewModelScope.launch {
            combine(
                _uiState.map { it.province }.distinctUntilChanged(),
                _uiState.map { it.oilGrade }.distinctUntilChanged(),
                todayFlow,
            ) { p, g, today -> Triple(p, g, today) }
                .distinctUntilChanged()
                .flatMapLatest { (p, g, today) ->
                    // The current unit price shares PriceLookup's one basis with payable and the deviation check
                    // (effective as of today, > 0 and finite, an unknown grade falls back to 92#)
                    PriceLookup.observeReferencePrice(priceDao, p, g, today)
                }
                .collect { price ->
                    _uiState.update { it.copy(currentPrice = price) }
                    updatePayable()
                }
        }
    }

    /** Loads adjustment window info + database version label + forecast magnitude.
     *  Two-stage update — window day / version label (purely local, shown at once, with no network wait);
     *  forecast magnitude (the EIA estimate including the network request) is independent and asynchronous, filled in when done, not blocking the window block's cold-start render. */
    private fun loadPriceAdjustInfo() {
        // Stage one: window day + version label (purely local, shown in a second)
        viewModelScope.launch {
            // The forecast magnitude shows the previous snapshot right after (a DataStore read, millisecond level), no need to wait for stage two's network
            applyForecastSnapshot()
            val province = _uiState.value.province
            val todayStr = todayFlow.value
            val p = priceDao.getLatestPrice(province, FuelGrades.GAS92, todayStr)
            if (p != null) {
                // The API's next_adjustment archive (not synced → null → fall back to the locally derived window calendar,
                // the same source as the database card's "next window"; when both are missing → show no derived fake window)
                val cfgNextRaw = settings.priceDbNextAdjustment.first()
                val adjustDates = settings.priceDbAdjustDates.first()
                    .split(",").map { it.trim() }.filter { it.isNotBlank() }
                val cfgNext = OilPriceDateUtil.normalize(cfgNextRaw)
                // The same rule the database card's countdown uses ([resolveNextWindowDate]), for the same reason: one implementation, so the two cannot
                // disagree again. The API archive and the authoritative calendar both take ≥ today, choosing the earlier window; when the API archive is
                // stale it is not discarded outright but handed to the calendar, avoiding long holidays such as Spring Festival shifting to a non-window day.
                // With neither giving a window ≥ today the result is null: the card keeps its body and its head reads "pending" rather than inventing a day.
                val today = LocalDate.parse(todayStr, dateFormatter)
                val next: LocalDate? = resolveNextWindowDate(cfgNext, adjustDates, today)
                var nextAdjustDate: String? = null
                var days = -1
                var urgent = false
                if (next != null) {
                    // next already came from the resolver, which never returns a day before today (the old "+14 days" advance loop went away with it)
                    val effectiveNext: LocalDate = next
                    nextAdjustDate = effectiveNext.format(dateFormatter)
                    days = java.time.temporal.ChronoUnit.DAYS.between(today, effectiveNext).toInt()
                    urgent = days in 0..3
                }
                // Database version label: V + the most recent adjustment window day (the same basis as the settings page's price-library title).
                // Take the API's prev archive (the rolling window chain) → the authoritative calendar's last entry < today (including stranded window days) →
                // then the next − 14 derivation → finally the database's latest adjustment day as fallback (a top-up gives one, so V—— is not shown)
                val prevWindow = OilPriceDateUtil.normalize(settings.priceDbPrevNextAdjustment.first())
                val recentWindow: String? = prevWindow
                    ?: adjustDates.filter { it < todayStr }.lastOrNull()
                    ?: next?.minusDays(14)?.toString()
                    ?: p.effectiveDate
                val versionLabel = recentWindow?.replace("-", "")?.let { "V$it" } ?: "V——"
                _uiState.value = _uiState.value.copy(
                    versionLabel = versionLabel,
                    latestPriceDate = p.effectiveDate,
                    nextAdjustDate = nextAdjustDate,
                    daysUntilAdjust = days,
                    adjustUrgent = urgent,
                )
            } else {
                // The target province has no price row (not topped up / cleaned / province just switched): it must be cleared explicitly,
                // otherwise the previous province's version label and "next adjustment in 3 days" stay on the page,
                // and the user sees information unrelated to their province.
                // The forecast magnitude is EIA / Tencent's nationwide estimate, unrelated to the province, so it is out of the cleanup scope.
                _uiState.value = _uiState.value.copy(
                    versionLabel = "V——",
                    latestPriceDate = null,
                    nextAdjustDate = null,
                    daysUntilAdjust = -1,
                    adjustUrgent = false,
                )
            }
        }
        // Stage two: forecast magnitude (always the EIA / Tencent local crude estimate; includes a network request, filled asynchronously)
        viewModelScope.launch { refreshForecast() }
    }

    /**
     * Cold-start placeholder: write the last successful forecast snapshot into the UI first, and [refreshForecast] overwrites it with the new value in the background.
     * Only snapshots within [FORECAST_SNAPSHOT_MAX_AGE_MS] are accepted; an existing value is not overwritten (so a freshly computed result is not flushed away).
     * The per-litre equivalent is converted on the spot at the current grade, so the snapshot only stores "yuan / tonne" and a grade switch cannot miscompute.
     */
    private suspend fun applyForecastSnapshot() {
        // Fast path: with a value already there, do not read disk
        if (_uiState.value.forecastAmount != null) return
        val (raw, at) = settings.forecastSnapshotOnce()
        val snap = ForecastSnapshot.decode(raw, at) ?: return
        _uiState.update {
            // The emptiness check is repeated inside update: the network may already have come back and written a result while reading disk,
            // so it skips atomically here, avoiding flushing a freshly computed value with an old snapshot
            if (it.forecastAmount != null) {
                it
            } else {
                it.copy(
                    forecastAmount = snap.amountPerTon,
                    forecastSource = snap.sourceLabel,
                    forecastDataDate = snap.dataDate,
                    forecastReleaseDate = snap.sourceReleaseDate,
                    forecastSampleDays = snap.sampleDays,
                    // The snapshot carries a real magnitude, so the "collecting data" state must not survive beside it
                    forecastCollectingDays = null,
                    perLiterEquivalent = perLiterPerTon(snap.amountPerTon, it.oilGrade),
                    // FX freshness is not persisted: display first assumes "not stale" and the background refresh updates it from the real snapshot
                    forecastFxMissing = false,
                    forecastFxStale = false,
                )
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

    /**
     * Refresh the forecast magnitude (EIA window magnitude estimate / Tencent single-day direction reference) + equivalent yuan / litre.
     * The equivalent converts at the current grade's density — 92/95/98 gasoline 0.76 → 1316 litres / tonne; 0# diesel 0.83 → 1205 litres / tonne;
     * the source is written to forecastSource, and the UI labels "estimate" / "single-day reference" by source.
     */
    private suspend fun refreshForecast(): ForecastRefreshOutcome {
        val p = priceDao.getLatestPrice(_uiState.value.province, FuelGrades.GAS92, todayFlow.value)
            ?: return ForecastRefreshOutcome.Failed
        // Throttle: priceDbNextAdjustment / library rows / day rollover all trigger this method; only one real network request within 10 minutes;
        // the data itself refreshes on an 8h period, so there is no need to hit the EIA API repeatedly for it.
        // Only a successfully obtained estimate occupies the window: one network failure should not swallow the retry chance too.
        val now = AppClock.millis()
        if (lastForecastAt != 0L && now - lastForecastAt < FORECAST_MIN_INTERVAL_MS) {
            return ForecastRefreshOutcome.Unchanged
        }
        val outcome = runCatching { estimator.estimateDetailed() }
            .getOrNull() ?: CrudeOilEstimator.EstimateOutcome.Unavailable
        val success = outcome as? CrudeOilEstimator.EstimateOutcome.Success
        val estimate = success?.estimate
        if (estimate != null) lastForecastAt = now
        val forecastAmount = estimate?.amountPerTon
        val perLiterEquivalent = forecastAmount?.let { perLiterPerTon(it, _uiState.value.oilGrade) }
        if (estimate != null) {
            // Persist: the next cold start uses this snapshot as a placeholder and overwrites it when the network returns (same basis, just keeping the last result)
            settings.setForecastSnapshot(ForecastSnapshot.encode(estimate))
        }
        // The stale judgement uses "the snapshot this forecast actually relied on" (returned by estimateDetailed with Success),
        // not re-reading currentSnapshot afterwards: a cache hit in rateFor triggers a background refresh, and if that refresh completes before the re-read,
        // the re-read would misjudge the old value as new data
        val previousDataDate = _uiState.value.forecastDataDate
        _uiState.value = _uiState.value.copy(
            forecastAmount = forecastAmount,
            forecastSource = estimate?.sourceLabel,
            forecastDataDate = estimate?.dataDate,
            forecastReleaseDate = estimate?.sourceReleaseDate,
            forecastSampleDays = estimate?.sampleDays,
            perLiterEquivalent = perLiterEquivalent,
            forecastFxMissing = outcome is CrudeOilEstimator.EstimateOutcome.FxUnavailable,
            // Only "nothing comparable at all" reaches Accumulating now (an empty window rolls back onto the previous round);
            // the card states that reason rather than falling back to a daily tick
            forecastCollectingDays = (outcome as? CrudeOilEstimator.EstimateOutcome.Accumulating)?.tradingDays,
            forecastFxStale = success?.let { fxRepository.isStale(it.fxSnapshot) } == true,
        )
        // "Updated" means the source actually moved forward: only a data date different from the one already on screen
        // counts as news. Anything else is the honest counterpart of the library's "nothing new" - the request may well
        // have succeeded and simply found no fresher data.
        // Checked before the null guard: Accumulating carries no estimate by design, so falling through would report a
        // failure for the ordinary case of "the window is still filling up".
        if (outcome is CrudeOilEstimator.EstimateOutcome.Accumulating) {
            return ForecastRefreshOutcome.Collecting(outcome.tradingDays)
        }
        val newDate = estimate?.dataDate
        return when {
            estimate == null -> ForecastRefreshOutcome.Failed
            !newDate.isNullOrEmpty() && newDate != previousDataDate -> ForecastRefreshOutcome.Updated
            else -> ForecastRefreshOutcome.Unchanged
        }
    }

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
                loadPriceAdjustInfo()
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

    /** Live precheck: duplicate / decreasing mileage / trip distance / price deviation / amount validation / date validation / readiness */
    private suspend fun doRunPrecheck() {
            val state = _uiState.value
            val mileage = state.mileage.toDoubleOrNull()
            val amount = state.oilAmount.toDoubleOrNull()
            val actual = state.actualAmount.toDoubleOrNull()

            var isDuplicate = false
            var mileageDecreased = false
            var distanceKm: Double? = null
            var priceDeviationPct: Double? = null
            var priceDeviationExceeded = false
            var amountOverPayable = false
            var oilOverTank = false
            var effectivePayable: Double? = null
            var messageKey = "default"
            // The day's historical reference price (the same basis as the deviation check). It is also needed for payable when paid is empty:
            // otherwise payable first shows the current price and recomputes by the reference price once paid is filled, making the same number jump.
            val lookupDate = state.date.ifBlank { todayFlow.value }
            val dbReferencePrice = runCatching {
                syncer.referencePrice(state.province, state.oilGrade, lookupDate)
            }.getOrNull()
            var messageArgs: List<Any> = emptyList()

            // The date is fixed to today (the entry page is not editable): same day + same mileage duplicates are blocked
            if (state.date.isNotBlank() && mileage != null) {
                val count = recordDao.countSameDayMileage(state.date, mileage)
                isDuplicate = count > 0
            }

            // Mileage check: this mileage must be > the previous one (equal or lower are both blocked)
            val last = state.lastRecord
            if (last != null && mileage != null) {
                if (mileage <= last.mileage) {
                    mileageDecreased = true
                } else {
                    distanceKm = mileage - last.mileage
                }
            }

            // Deviation check (A first + B as fallback, threshold = the settings page's price deviation):
            // A: with the day's historical reference price → paid unit price vs today's reference price, above the threshold blocks
            // B: without a reference price → fall back to paid vs payable (|paid − payable| ÷ payable), above the threshold blocks
            // Hard rule: paid > payable always blocks, paid = payable is allowed
            if (amount != null && amount.isFinite() && amount > 0 &&
                actual != null && actual.isFinite() && actual > 0
            ) {
                val result = syncer.checkDeviation(state.province, state.oilGrade, lookupDate, amount, actual)
                val threshold = result.thresholdPercent
                // Payable may only derive from "reference price × volume": the stale payable in state must not be trusted,
                // otherwise after switching grade / province the precheck judges with the old payable and may let through paid > new payable.
                val referencePrice = result.referencePrice
                    ?.takeIf { it.isFinite() && it > 0 }
                    ?: dbReferencePrice
                    ?: state.currentPrice?.takeIf { it.isFinite() && it > 0 }
                effectivePayable = referencePrice
                    ?.let { amount * it }
                    ?.takeIf { it.isFinite() && it >= 0 }
                if (result.referencePrice != null && result.referencePrice > 0) {
                    // A: with a reference price, the reference-price deviation is used directly
                    priceDeviationPct = result.deviationPercent
                    priceDeviationExceeded = result.hasDeviation
                } else {
                    // B: without one, fall back to paid vs payable
                    val pct = if (effectivePayable != null && effectivePayable > 0)
                        kotlin.math.abs(actual - effectivePayable) / effectivePayable * 100 else 0.0
                    priceDeviationPct = pct
                    priceDeviationExceeded = pct > threshold
                }
            }

            // paid > payable always blocks (= allowed)
            if (actual != null && effectivePayable != null && effectivePayable > 0 &&
                actual > effectivePayable
            ) {
                amountOverPayable = true
            }

            // Tank capacity check: volume > capacity → error
            if (amount != null && amount > state.tankCapacity && state.tankCapacity > 0) {
                oilOverTank = true
            }

            val fieldsValid = mileage != null && amount != null && actual != null &&
                RecordValidator.isValidRecord(
                    state.date,
                    mileage,
                    amount,
                    effectivePayable ?: actual,
                    actual,
                )

            val isReady = fieldsValid &&
                !isDuplicate && !mileageDecreased &&
                !amountOverPayable && !oilOverTank &&
                !priceDeviationExceeded

            when {
                isDuplicate -> messageKey = "duplicate"
                mileageDecreased -> {
                    messageKey = "mileage_decreased"
                    messageArgs = listOf(last?.mileage?.toInt() ?: 0)
                }
                amountOverPayable -> messageKey = "over_payable"
                oilOverTank -> {
                    messageKey = "over_tank"
                    messageArgs = listOf(state.tankCapacity.toInt())
                }
                priceDeviationExceeded -> {
                    messageKey = "deviation"
                    messageArgs = listOf(priceDeviationPct ?: 0.0)
                }
                isReady -> {
                    // Discount amount = payable − paid (paid ≥ payable means no discount, recorded as 0)
                    // No need to test actual != null: isReady = fieldsValid && …, and fieldsValid already contains
                    // actual != null, so within this branch actual is smart-cast to a non-null Double
                    val discount = if (effectivePayable != null && actual < effectivePayable) {
                        effectivePayable - actual
                    } else {
                        0.0
                    }
                    messageKey = "ready"
                    messageArgs = listOf(distanceKm ?: 0.0, discount)
                }
                else -> messageKey = "default"
            }

            // Payable derives from "volume × reference price", regardless of whether paid is filled:
            // previously effectivePayable was computed only in the deviation branch above when paid had a value,
            // and with paid empty it fell through to be cleared to an empty string — showing "to be computed" even after the volume was entered,
            // until paid was filled. A fallback independent of paid is added here.
            if (effectivePayable == null) {
                // The same basis as the validation branch above: prefer the day's historical reference price, use the current price only without one
                val fallbackPrice = dbReferencePrice ?: state.currentPrice?.takeIf { it.isFinite() && it > 0 }
                if (amount != null && amount.isFinite() && amount > 0 && fallbackPrice != null) {
                    effectivePayable = amount * fallbackPrice
                }
            }

            // The payable display is synced to the reference-price basis this precheck really used; cleared when price / volume is invalid
            val payableText = effectivePayable
                ?.takeIf { it.isFinite() && it >= 0 }
                ?.let { String.format(Locale.ROOT, "%.2f", it) }
                ?: ""

            _uiState.update {
                it.copy(
                    payableAmount = payableText,
                    precheck = PrecheckResult(
                        isDuplicate = isDuplicate,
                        mileageDecreased = mileageDecreased,
                        distanceKm = distanceKm,
                        priceDeviationPct = priceDeviationPct,
                        priceDeviationExceeded = priceDeviationExceeded,
                        amountOverPayable = amountOverPayable,
                        oilOverTank = oilOverTank,
                        isReady = isReady,
                        messageKey = messageKey,
                        messageArgs = messageArgs,
                    )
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
 * [Collecting] is a state of its own rather than a kind of [Failed]: the request succeeded and the window simply has too
 * few trading days behind it to compare. Reporting that as a failure tells the user to retry something that only time can
 * fix, so the notice says how far along the accumulation is instead.
 */
internal sealed interface ForecastRefreshOutcome {
    data object Updated : ForecastRefreshOutcome
    data object Unchanged : ForecastRefreshOutcome
    data object Failed : ForecastRefreshOutcome
    data class Collecting(val tradingDays: Int) : ForecastRefreshOutcome
}
