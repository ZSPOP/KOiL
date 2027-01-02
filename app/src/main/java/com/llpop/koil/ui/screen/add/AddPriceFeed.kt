package com.llpop.koil.ui.screen.add

import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.oil.FuelGrades
import com.llpop.koil.data.oil.OilPriceDateUtil
import com.llpop.koil.data.oil.PriceLookup
import com.llpop.koil.data.oil.resolveNextWindowDate
import com.llpop.koil.data.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** The entry page "this month / last month fuel cost" subscription result: show is the settings switch, the rest are total paid (yuan) */
private data class MonthSpendView(
    val show: Boolean,
    val cur: Double,
    val prev: Double,
)

/**
 * Everything the entry page subscribes to on the price library: the 4-grid of the view province, the current grade's
 * unit price, the trend behind the 4-grid, the adjustment window / version label, and the month-spend columns.
 *
 * Split out of [AddViewModel] because these are long-lived subscriptions that only ever read the library and write the
 * card fields; the view model keeps the form itself. They travel together rather than as four classes because they
 * share the same two inputs (the state's province / grade and today's date) and the same "re-subscribe on change"
 * shape, and splitting them further would mean four copies of the same plumbing.
 */
internal class AddPriceFeed(
    private val priceDao: KOiLPriceDao,
    private val recordDao: KOiLRecordDao,
    private val settings: AppSettings,
    private val state: MutableStateFlow<AddUiState>,
    private val todayFlow: StateFlow<String>,
    private val forecast: AddForecastController,
    /** Called after the current unit price changes, so the payable display can follow it */
    private val onPriceChanged: () -> Unit,
    private val scope: CoroutineScope,
) {

    private val dateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    /**
     * The entry page "this month / last month fuel cost" two-column data.
     *
     * Basis (finalized): only the paid actualAmount; this month is "the 1st to today" (today included),
     * last month is the whole calendar month (the 1st to the last day); payable is ignored and no month-over-month percentage is computed.
     * Ranges compare as yyyy-MM-dd strings, left-closed right-open, going through the reoilDate index without reading the whole table.
     * SUM returns NULL for an empty range, normalized to 0.0 here — "no refuel this month" is itself valid information, showing ¥0.00.
     */
    fun observeMonthSpend() {
        scope.launch {
            combine(
                settings.addMonthSpend,
                todayFlow,
            ) { show, today -> show to today }
                .distinctUntilChanged()
                .flatMapLatest { (show, todayStr) ->
                    if (!show) {
                        // With the switch off, do not query: that whole entry-page block is not composed, only the switch state is synced here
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
                    state.update {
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

    /** The two price subscriptions the entry page needs on open: the 4-grid and the current grade's unit price */
    fun startPriceObservers() {
        observeViewProvincePrices()
        observeCurrentPrice()
    }

    /** 4-grid reactive: observes the view province's four grades' latest prices, refreshing automatically on library writes (top-up / adjustment update) */
    private fun observeViewProvincePrices() {
        scope.launch {
            combine(
                state.map { it.viewProvince }.distinctUntilChanged(),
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
                    // The four grades' change must be computed together with viewProvince: the entry page 2x2's price source is this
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
                    state.update {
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
    fun loadViewProvinceTrend() {
        scope.launch {
            val province = state.value.viewProvince
            val map = state.value.priceMap
            val today = todayFlow.value
            val trend = mutableMapOf<String, Double>()
            for (key in FuelGrades.ALL) {
                val p = map[key]
                if (p != null) {
                    val prev = priceDao.getPrevious(province, key, today)
                    if (prev != null && prev.price > 0) {
                        trend[key] = (p - prev.price) / prev.price * 100
                    }
                }
            }
            state.update { it.copy(priceTrend = trend) }
        }
    }

    /** Current grade price reactive: refreshes automatically when province / grade changes or on a library write (record province) */
    private fun observeCurrentPrice() {
        scope.launch {
            combine(
                state.map { it.province }.distinctUntilChanged(),
                state.map { it.oilGrade }.distinctUntilChanged(),
                todayFlow,
            ) { p, g, today -> Triple(p, g, today) }
                .distinctUntilChanged()
                .flatMapLatest { (p, g, today) ->
                    // The current unit price shares PriceLookup's one basis with payable and the deviation check
                    // (effective as of today, > 0 and finite, an unknown grade falls back to 92#)
                    PriceLookup.observeReferencePrice(priceDao, p, g, today)
                }
                .collect { price ->
                    state.update { it.copy(currentPrice = price) }
                    onPriceChanged()
                }
        }
    }

    /** Loads adjustment window info + database version label + forecast magnitude.
     *  Two-stage update — window day / version label (purely local, shown at once, with no network wait);
     *  forecast magnitude (the EIA estimate including the network request) is independent and asynchronous, filled in when done, not blocking the window block's cold-start render. */
    fun loadAdjustInfo() {
        // Stage one: window day + version label (purely local, shown in a second)
        scope.launch {
            // The forecast magnitude shows the previous snapshot right after (a DataStore read, millisecond level), no need to wait for stage two's network
            forecast.applySnapshot()
            val province = state.value.province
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
                // The prev archive may hold an effective day written by an older build: accept it only when it is a genuine
                // authoritative window day, otherwise fall through to the calendar's last past window.
                val prevArchive = OilPriceDateUtil.normalize(settings.priceDbPrevNextAdjustment.first())
                    ?.takeIf { it in adjustDates }
                val calendarPast = adjustDates.filter { it < todayStr }.lastOrNull()
                // Same precedence as the status engine and diagnostic collector: the calendar's most recent past window wins when it is
                // newer than the stored prev archive (stale rolling chain), so the version label never pins to an old round.
                val recentWindow: String? = when {
                    calendarPast != null && (prevArchive == null || calendarPast > prevArchive) -> calendarPast
                    prevArchive != null -> prevArchive
                    calendarPast != null -> calendarPast
                    else -> next?.minusDays(14)?.toString() ?: p.effectiveDate
                }
                val versionLabel = recentWindow?.replace("-", "")?.let { "V$it" } ?: "V——"
                state.value = state.value.copy(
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
                state.value = state.value.copy(
                    versionLabel = "V——",
                    latestPriceDate = null,
                    nextAdjustDate = null,
                    daysUntilAdjust = -1,
                    adjustUrgent = false,
                )
            }
        }
        // Stage two: forecast magnitude (always the EIA / Tencent local crude estimate; includes a network request, filled asynchronously)
        scope.launch { forecast.refresh() }
    }
}
