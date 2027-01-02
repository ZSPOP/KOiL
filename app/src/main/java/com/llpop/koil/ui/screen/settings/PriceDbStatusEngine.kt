package com.llpop.koil.ui.screen.settings

import android.app.Application
import android.util.Log
import com.llpop.koil.data.oil.FuelGrades
import com.llpop.koil.data.oil.OilPriceDateUtil
import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.data.oil.PriceDbFailure
import com.llpop.koil.data.oil.PriceDbOutcome
import com.llpop.koil.data.oil.decodePriceDbOutcome
import com.llpop.koil.data.oil.missingSettledWindowEffectiveDates
import com.llpop.koil.data.oil.occurredWindowDates
import com.llpop.koil.data.oil.resolveNextWindowDate
import com.llpop.koil.data.oil.storedWindowDates
import com.llpop.koil.data.oil.windowDateFromEffective
import com.llpop.koil.data.oil.windowYearFromEffective
import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.ui.screen.settings.SettingsViewModel.PriceDbStatus
import com.llpop.koil.util.AppClock
import com.llpop.koil.domain.logic.NumberFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * The price-library status of the settings page: the snapshot, the two-stage load and its re-entry guards.
 *
 * Split out of [SettingsViewModel] for size, not for reuse: it is the only owner of this state, nothing else
 * writes it. The guards travel with the state they guard — [statusLoadInFlight], [statusReloadPending] and
 * [statusFailCount] are meaningless apart from it, and keeping them here is also what keeps the old
 * "a field declared after init is null when init runs" hazard from coming back.
 */
internal class PriceDbStatusEngine(
    private val priceDao: KOiLPriceDao,
    private val syncer: OilPriceDbSyncer,
    private val settings: AppSettings,
    // Application, not Activity: this outlives any screen and is only used to fire the change notification
    private val context: Application,
    private val scope: CoroutineScope,
    /** Route-level snackbar channel, written by "update now" to report its outcome */
    private val notice: MutableStateFlow<ExportNotice>,
) {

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
     * [load] used to just return on hitting [statusLoadInFlight], dropping this refresh:
     * a check writing to the library triggers a row-count refresh (still running), and the refresh in finally right after the check
     * was exactly the one displaced, so the UI stayed on the pre-check snapshot (typical symptom: tapped update now / recheck, the sync flows are still empty).
     */
    private val statusReloadPending = java.util.concurrent.atomic.AtomicBoolean(false)

    private val _status = MutableStateFlow(PriceDbStatus())
    val status: StateFlow<PriceDbStatus> = _status.asStateFlow()

    private val _updating = MutableStateFlow(false)
    val updating: StateFlow<Boolean> = _updating.asStateFlow()

    /**
     * Refresh the gap statistics automatically when the library row count changes (a nationwide top-up / update
     * writes rows), fixing "after a reinstall the automatic top-up finishes but the settings page gap stays on
     * the old snapshot"; [load] only reads and never writes, so there is no loop risk.
     *
     * Declared after the two flows above for the same reason the old ViewModel declared them first: the
     * collection can emit synchronously, and a flow that is still null at that moment crashes outright.
     */
    init {
        scope.launch {
            priceDao.observeCount()
                .distinctUntilChanged()
                .collect { load() }
        }
        // The table is not the only thing this snapshot depends on. A check that stores no rows -- the ordinary
        // "nothing changed today" outcome -- leaves observeCount() silent, so "last checked", the last-outcome row and the
        // version badge kept showing the previous check's values while the page stayed open; only leaving and re-entering
        // the page (a new engine, a fresh read) showed the real time, and the home page's sync log disagreed with it in the
        // meantime. These three receipts are what a check writes when it writes nothing else, so they are watched too.
        //
        // drop(1): every DataStore flow emits its current value on subscription, so the combine fires once immediately --
        // that first emission is the state the just-started load is already reading, and re-loading on it would double the
        // heaviest query on the very path (page open) that this engine exists to keep cheap.
        scope.launch {
            combine(
                settings.priceDbLastCheckAt,
                settings.priceDbCache,
                settings.priceDbLastWindowChecked,
                settings.priceDbNextAdjustment,
            ) { _, _, _, _ -> Unit }
                .drop(1)
                .collect { load() }
        }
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

    fun runMaintenanceOnce() {
        if (!maintenanceStarted.compareAndSet(false, true)) return
        scope.launch {
            try {
                // On a cold start the DB file may not even be open yet: wait for the first frame's real values before sweeping
                status.first { it.lightLoaded }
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
    fun load() {
        if (!statusLoadInFlight.compareAndSet(false, true)) {
            // A refresh is already running: record it, then run once more immediately after it settles, never swallowing this request
            statusReloadPending.set(true)
            return
        }
        scope.launch {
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
                    scope.launch {
                        delay(500L * statusFailCount)
                        load()
                    }
                } else {
                    Log.w("KOiL", "price db status load keeps failing, render degraded defaults")
                    _status.update { it.copy(lightLoaded = true, statsLoaded = true) }
                }
            } finally {
                // Released on success / cancel / error alike, otherwise one error stops the status from ever refreshing again
                statusLoadInFlight.set(false)
                // A refresh was blocked meanwhile → run once more (once only, no self-feeding)
                if (statusReloadPending.compareAndSet(true, false)) load()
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
        val adjustWindowAuthoritative: Boolean,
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
        // Date normalization: tolerates the API returning "1998-10-29" / "2026/10/29" / "October 29" and other formats.
        // The rolling prev archive may hold an effective day written by an older build; only accept it when it is a genuine
        // authoritative window day, otherwise fall through to the calendar's last past window (self-heals stale DataStore values).
        val prevWindow = OilPriceDateUtil.normalize(settings.priceDbPrevNextAdjustment.first())
            ?.takeIf { it in windowDates }
        val nextWindow = OilPriceDateUtil.normalize(settings.priceDbNextAdjustment.first())
        var adjustWindowDate: String? = prevWindow
        var nextAdjustWindowDate: String? = nextWindow
        // Whether [adjustWindowDate] is backed by an announced window. The API prev archive and the authoritative calendar are
        // announcements; "next − 14 days" and "last checked" are estimated anchors with no announced window behind them. A missing
        // row on an estimated anchor must not be reported as "new adjustment not synced" -- across the New Year, when the calendar
        // holds only this year's windows and there is no prev archive, the next − 14 guess lands on a late-December date the library
        // never seeded, and that reads as a phantom missing window.
        var adjustWindowAuthoritative = prevWindow != null
        // When the API's next is stale / missing, take the authoritative window calendar's first window ≥ today; when both are available, the earlier one.
        // Both surfaces go through the same function now (the forecast card used to resolve it inline, and the two copies disagreed: this card fell back to
        // "last window + 14 days" here and counted down to a date no source had announced, while the card vanished on the very same screen).
        val todayDate = runCatching { LocalDate.parse(todayStr) }.getOrNull()
        if (todayDate != null) {
            nextAdjustWindowDate = resolveNextWindowDate(nextWindow, windowDates, todayDate)?.toString()
        }
        // W1 (the most recent passed adjustment window): the API's prev archive and the authoritative calendar's last entry < today are the
        // two candidates; the newer one wins, falling back to next − 14 days and finally the last checked day only when neither has a past window.
        // The calendar's most recent past window is the authoritative projection: if it is newer than the stored prev archive, the rolling
        // chain has not been advanced across that window, so the archive is stale and the calendar must win instead of pinning W1 to an old date.
        val calendarPast = windowDates.filter { it < todayStr }.maxOrNull()
        if (calendarPast != null && (prevWindow == null || calendarPast > prevWindow)) {
            adjustWindowDate = calendarPast
            adjustWindowAuthoritative = true
        } else if (adjustWindowDate == null) {
            if (calendarPast != null) {
                adjustWindowDate = calendarPast
                adjustWindowAuthoritative = true
            } else {
                adjustWindowDate = runCatching {
                    LocalDate.parse(nextAdjustWindowDate ?: "", DateTimeFormatter.ofPattern("yyyy-MM-dd"))
                }.getOrNull()?.minusDays(14)?.toString()
                    ?: OilPriceDateUtil.normalize(lastWindowChecked)
                adjustWindowAuthoritative = false
            }
        }
        // The effective day is computed once: the UI display ("effective from 11-13") and the library lookup (w1Eff) share the same basis
        val adjustWindowEffectiveDate: String? = adjustWindowDate?.let {
            runCatching { LocalDate.parse(it).plusDays(1).toString() }.getOrNull()
        }
        // Version label: V + latest adjustment window day (unaffected by stranded); with no archive it shows V——
        val versionLabel = adjustWindowDate?.replace("-", "")?.let { "V$it" } ?: "V——"

        _status.update {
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
            adjustWindowAuthoritative = adjustWindowAuthoritative,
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
        val todayDate = LocalDate.parse(light.todayStr)
        val currentYear = light.todayStr.take(4)
        val currentCalendarDates = light.windowDates.filter { it.startsWith(currentYear) }
        val windowCalendars = settings.priceDbWindowCalendars.first()
        // Collected periods + earliest effective day: both from the library's distinct effective days, used by the settings card's main block "N periods collected · start to now".
        // Do not reuse adjustmentCount — that is "the authoritative windows that occurred this year", a different basis from the start date,
        // and pairing it with a cross-year start date contradicts itself (e.g. "23 periods · since 1996-03").
        val collectedPeriods = presentDates.size
        val earliestDate = presentDates.minOrNull() ?: ""
        // The home statistic uses the same province and grade as the annual detail sheet. The global DISTINCT date set remains
        // only as an empty-database fallback and for cross-province coverage checks.
        val home = settings.defaultProvince.first().takeIf { it in OilPriceDbSyncer.PROVINCES }
            ?: OilPriceDbSyncer.PROVINCES[0]
        val homeRows = runCatching { priceDao.getByProvinceGrade(home, FuelGrades.GAS92) }
            .getOrDefault(emptyList())

        // —— The settings card main block's year basis ——
        // The main block reports the *current* calendar policy year: its question is "how many rounds this year", so after
        // New Year and before the first round lands it shows an empty current-year block instead of last year's completed
        // total. A 12-31 window opening on 01-01 still belongs to the previous year by [windowYearFromEffective], so this
        // choice does not move that record's statistics; last year's full total stays on the records page's year switcher.
        val mainYear = currentYear
        val homeYearDates = homeRows
            .filter { windowYearFromEffective(it.effectiveDate) == mainYear }
            .map { it.effectiveDate }
        val mainYearDates = if (homeYearDates.isNotEmpty()) {
            homeYearDates
        } else {
            presentDates.filter { windowYearFromEffective(it) == mainYear }
        }
        // The archived map stores the current-year calendar under the year of its first entry; the tail carried
        // across the New Year means one list can hold two years. Filter again by mainYear so a prior-year tail never
        // leaks this year's windows into the main-year count/span (e.g. 2026's card showing a 2027-12 last month).
        val yearCalendar = (windowCalendars[mainYear] ?: light.windowDates)
            .filter { it.startsWith(mainYear) }
        val occurredYearWindows = if (yearCalendar.isEmpty()) {
            emptyList()
        } else if (mainYear == currentYear) {
            occurredWindowDates(yearCalendar, todayDate)
        } else {
            yearCalendar
        }
        // The main number is the number of policy windows that have occurred in the selected window year.
        // Stored dates are only the degraded fallback when that year's authoritative calendar is unavailable.
        val mainPeriods = if (occurredYearWindows.isNotEmpty()) {
            occurredYearWindows.size
        } else {
            mainYearDates.distinct().size
        }
        // Denominator: the **whole year's** window count for that year (including future windows), not "occurred" — see PriceDbStatus.mainWindowTotal.
        // After New Year the old year's calendar is archived; when unavailable it degrades to 0 and the main block reports only "N periods collected".
        val mainWindowTotal = yearCalendar.size
        val mainWindowMonths = if (yearCalendar.isNotEmpty()) {
            occurredYearWindows.sorted()
        } else {
            mainYearDates.mapNotNull(::windowDateFromEffective).sorted()
        }
        val mainFirstMonth = mainWindowMonths.minOrNull()?.take(7) ?: ""
        val mainLastMonth = mainWindowMonths.maxOrNull()?.take(7) ?: ""
        // Adjustment count: prefer the number of window days that occurred this year in the "authoritative adjustment window calendar" (including stranded windows),
        // falling back to the library's distinct effective-day count only when the calendar is empty
        // (DISTINCT effectiveDate can be polluted by downgraded fake effective days and must not be the adjustment-count basis)
        // A window day before 24:00 does not count as occurred → strictly < today (today's window day not counted, avoiding "21 adjustments on the 29th")
        val adjustmentCount = if (currentCalendarDates.isNotEmpty()) {
            occurredWindowDates(currentCalendarDates, todayDate).size
        } else {
            presentDates.count { windowYearFromEffective(it) == currentYear }
        }

        // Completeness gap: the threshold = "windows already adjusted" (excluding stranded windows — a stranded window writes no record,
        // and counting it makes every province a few short and reports false alarms), tolerating a 2-window data-fetch gap (province sources occasionally miss a window)
        // Whether the window adjusted: window day + 1 has a record in the library (effective day = window day + 1 day)
        // The gap threshold likewise uses strictly < today (today's window day not counted)
        val storedCurrentWindows = storedWindowDates(presentDates, currentCalendarDates)
        val adjustedWindowCount = occurredWindowDates(currentCalendarDates, todayDate)
            .count { it in storedCurrentWindows }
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
                // An estimated anchor (next − 14 / last checked) has no announced window behind it: its absent row is not a confirmed missing adjustment,
                // so it must not raise the "new adjustment not synced" flag (the cross-New-Year phantom window).
                else -> {
                    if (light.adjustWindowAuthoritative) windowRecordMissing = true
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
        var mainYearStatisticsComplete = true
        runCatching {
            val rows = homeRows.ifEmpty { priceDao.getByProvinceGrade(home, FuelGrades.GAS92) }
            val yearRows = rows.filter { windowYearFromEffective(it.effectiveDate) == mainYear }
            val agg = computePriceAdjustItems(rows, yearRows)
            val calendarWindows = yearCalendar
            val missingWindows = if (calendarWindows.isEmpty()) {
                emptyList()
            } else {
                missingSettledWindowEffectiveDates(
                    windowDates = calendarWindows,
                    storedEffectiveDates = yearRows.map { it.effectiveDate },
                    today = LocalDate.parse(light.todayStr),
                )
            }
            mainYearRise = agg.rise
            mainYearFall = agg.fall
            mainYearUpCount = agg.upCount
            mainYearDownCount = agg.downCount
            mainYearStrandedCount = yearRows.count { it.isStranded }
            // No round landed in the main year yet: an empty summary ("net ¥0.00, 0 up, 0 down") would read as a settled
            // zero net change, so the yearly summary stays pending until the first round of the year exists.
            mainYearStatisticsComplete = mainPeriods > 0 &&
                missingWindows.isEmpty() &&
                agg.items.none { !it.isStranded && it.diff == null }
        }.onFailure {
            mainYearStatisticsComplete = false
            Log.w("KOiL", "main year adjust aggregate failed: ${it.javaClass.simpleName} ${it.message}")
        }

        _status.value = PriceDbStatus(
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
            mainYearStatisticsComplete = mainYearStatisticsComplete,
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
    fun checkNow() {
        if (_updating.value) return
        _updating.value = true
        scope.launch {
            try {
                val result = syncer.checkAndUpdate(force = true)
                // Busy = a background Worker is running and this one was blocked by the mutex. The button's own spinner cannot cover that concurrency,
                // and with no hint before, the user thought the tap did nothing and tapped repeatedly. This is the only place Busy deserves to be seen.
                when {
                    result.outcome is PriceDbOutcome.Busy ->
                        notice.value = ExportNotice("pdb_busy")
                    // Success feedback for a manual trigger: row 3 folds the normal outcomes, so "N rows stored" has no outlet any more.
                    // A separate notice states the stored row count, alongside pdb_busy / pdb_update_failed,
                    // avoiding "tapped update now but cannot tell whether anything was stored".
                    result.success && result.newRecords > 0 ->
                        notice.value = ExportNotice("pdb_update_ok", listOf(result.newRecords))
                    // The check succeeded with nothing new (there really was no new data that day): say "nothing new" rather than "0 rows stored",
                    // the latter reads like a failure. Row 2's "last check" timestamp update is itself feedback.
                    result.success ->
                        notice.value = ExportNotice("pdb_update_none")
                    // A failed check does not always throw: both live sources failing comes back as success=false with no exception,
                    // and with no branch here the tap produced no feedback at all (offline users saw nothing happen).
                    else -> notice.value =
                        ExportNotice("pdb_update_failed", listOf(result.outcome.failureCode() ?: PriceDbFailure.UNKNOWN))
                }
                // A successful manual "update now" also fires the adjustment / window reminder (the same entry as the periodic Worker)
                syncer.notifyPriceChanges(context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notice.value = ExportNotice("pdb_update_failed", listOf(PriceDbFailure.EXCEPTION))
            } finally {
                _updating.value = false
                load()
            }
        }
    }}
