package com.llpop.koil.ui.screen.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.local.entity.KOiLPriceEntity
import com.llpop.koil.data.oil.PriceDbFailure
import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.data.oil.PriceDbOutcome
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.AppClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import com.llpop.koil.data.oil.CN_ZONE
import com.llpop.koil.data.oil.FuelGrades
import com.llpop.koil.data.oil.missingSettledWindowEffectiveDates
import com.llpop.koil.data.oil.windowYearFromEffective

/** One price-adjustment record (including the change against the previous one); stranded entries are filled in by the display layer (the window passed but the price did not change) */
data class PriceAdjustItem(
    val date: String,   // yyyy-MM-dd (effective day)
    val label: String,  // MM-dd for display
    val price: Double,
    val diff: Double?,  // against the previous adjustment; null = the library's first entry
    val isUp: Boolean?, // true = up / false = down / null = first entry or flat
    val isStranded: Boolean = false, // true = stranded (the window day passed, the price did not change)
    val keptFrom: String? = null,    // stranded entry: from which effective day it is held (MM-dd)
    // The two derived values the list's right column needs, computed in the ViewModel (so the UI does not parse dates row by row)
    val pctChange: Double? = null,   // percentage change against the previous one, 0.0195 = +1.95%; null for stranded / first
    val daysSincePrev: Int? = null,  // calendar days since the previous one; null for the first
)

/** Price-detail page state: province / grade / year selection + adjustment timeline + summary statistics */
data class PriceAdjustRecordUiState(
    val province: String = OilPriceDbSyncer.PROVINCES[0],
    val grade: String = FuelGrades.GAS92,
    val year: String = AppClock.today().year.toString(),
    val years: List<String> = emptyList(),   // the years the library has records for this province and grade (descending); after New Year one can switch back
    val provinces: List<String> = OilPriceDbSyncer.PROVINCES,
    // The library stores grade codes; display goes through FuelGrades.labelRes
    val grades: List<String> = FuelGrades.ALL,
    val items: List<PriceAdjustItem> = emptyList(),   // ascending (old → new), used by the trend chart
    val upCount: Int = 0,           // number of rises in the selected year
    val downCount: Int = 0,         // number of drops in the selected year
    val strandedCount: Int = 0,     // number of stranded windows in the selected year (the window calendar occurred but the library has no effective record)
    val riseTotal: Double = 0.0,    // total rise in the selected year (yuan/L)
    val fallTotal: Double = 0.0,    // total drop in the selected year (yuan/L)
    val netChange: Double = 0.0,    // net change = total rise − total drop
    val latestPrice: Double? = null,
    val latestDate: String? = null,
    val missingWindowCount: Int = 0,
    val statisticsComplete: Boolean = true,
)

/** Detail page parameters (province + grade + year + window calendar) */
data class PriceAdjustRecordParams(
    val province: String,
    val grade: String,
    val year: String,
    val calendarsByYear: Map<String, List<String>>,
)

class PriceAdjustRecordViewModel(
    private val priceDao: KOiLPriceDao,
    private val settings: AppSettings,
    private val syncer: OilPriceDbSyncer,
) : ViewModel() {

    private val provinceFlow = MutableStateFlow(OilPriceDbSyncer.PROVINCES[0])
    private val gradeFlow = MutableStateFlow(FuelGrades.GAS92)
    private val yearFlow = MutableStateFlow(AppClock.today().year.toString())

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState = combine(
        provinceFlow,
        gradeFlow,
        yearFlow,
        settings.priceDbWindowCalendars,
    ) { p, g, y, calendars -> PriceAdjustRecordParams(p, g, y, calendars) }
        .flatMapLatest { params ->
            priceDao.observeByProvinceGrade(params.province, params.grade).map { records ->
                val years = records.mapNotNull { windowYearFromEffective(it.effectiveDate) }
                    .distinct()
                    .sortedDescending()
                // Fall back for display only to the latest policy year present in the library. Right after New Year the
                // natural year is still empty, so the page must not open on an empty current-year list while the only
                // history is last year; it only falls back when the stored records actually contain a different year (an
                // empty library keeps today). Never write the fallback back into yearFlow: once pinned to last year, the
                // arrival of the new year's first records would never switch the page back automatically.
                val effectiveYear = when {
                    params.year in years -> params.year
                    years.isNotEmpty() -> years.first()
                    else -> params.year
                }
                buildUiState(params.copy(year = effectiveYear), records)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PriceAdjustRecordUiState())

    // ===== Pull to refresh: fetch the price library once manually =====
    // The detail list itself is driven live by the DAO Flow, so pull to refresh is not "re-read the list" but "go check
    // the source for a new adjustment" — the same entry as the settings page's "update now" (force = true bypasses the switch and the 8h throttle).
    private val _refreshing = MutableStateFlow(false)
    val refreshing = _refreshing.asStateFlow()

    /** Refresh result notice: the UI turns it into localized text with formatNotice and shows it in a Snackbar */
    private val _refreshNotice = MutableStateFlow<ExportNotice?>(null)
    val refreshNotice = _refreshNotice.asStateFlow()

    /**
     * Pull to refresh = a real network check (force, bypassing the switch and the 8h throttle).
     * @param onDone callback after the check ends (success / failure / cancel): this page must also re-read the library status
     *   from the settings page (last check time, source, flows), otherwise the header still shows the old time after refreshing.
     */
    fun refresh(onDone: () -> Unit = {}) {
        if (_refreshing.value) return
        _refreshing.value = true
        viewModelScope.launch {
            try {
                val result = syncer.checkAndUpdate(force = true)
                _refreshNotice.value = when {
                    result.outcome is PriceDbOutcome.Busy -> ExportNotice("pdb_busy")
                    result.success && result.newRecords > 0 ->
                        ExportNotice("pdb_update_ok", listOf(result.newRecords))
                    result.success -> ExportNotice("pdb_update_none")
                    // A failed check does not always throw, so this must not stay silent: an empty notice made a network failure
                    // look exactly like "no new data"
                    else -> ExportNotice("pdb_update_failed", listOf(result.outcome.failureCode() ?: PriceDbFailure.UNKNOWN))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _refreshNotice.value = ExportNotice("pdb_update_failed", listOf(PriceDbFailure.EXCEPTION))
            } finally {
                _refreshing.value = false
                onDone()
            }
        }
    }

    fun consumeRefreshNotice() {
        _refreshNotice.value = null
    }

    fun selectProvince(province: String) {
        if (province in OilPriceDbSyncer.PROVINCES) provinceFlow.value = province
    }

    fun selectGrade(grade: String) {
        if (FuelGrades.isValid(grade)) gradeFlow.value = grade
    }

    /** Switch the viewed year (current year by default; after New Year one can look back at previous years) */
    fun selectYear(year: String) {
        yearFlow.value = year
    }

    /** Previous province (for the top arrow taps; returns false at the boundary and does nothing) */
    fun selectPrevProvince() {
        val idx = OilPriceDbSyncer.PROVINCES.indexOf(provinceFlow.value)
        if (idx > 0) provinceFlow.value = OilPriceDbSyncer.PROVINCES[idx - 1]
    }

    /** Next province (for the top arrow taps; returns false at the boundary and does nothing) */
    fun selectNextProvince() {
        val idx = OilPriceDbSyncer.PROVINCES.indexOf(provinceFlow.value)
        if (idx >= 0 && idx < OilPriceDbSyncer.PROVINCES.size - 1) {
            provinceFlow.value = OilPriceDbSyncer.PROVINCES[idx + 1]
        }
    }

    // Not suspend: the body only filters / sorts / aggregates, with no suspending call. Declaring suspend would make callers
    // think it may switch threads, while in fact it finishes on whatever thread it runs on.
    private fun buildUiState(
        params: PriceAdjustRecordParams,
        records: List<KOiLPriceEntity>,
    ): PriceAdjustRecordUiState {
        // A window on 12-31 takes effect on 01-01 but belongs to the policy year that produced it.
        val yearRecords = records.filter { windowYearFromEffective(it.effectiveDate) == params.year }
        // Selectable years: the policy years represented by stored windows (descending).
        val years = records.mapNotNull { windowYearFromEffective(it.effectiveDate) }
            .distinct()
            .sortedDescending()
        // Rise / drop and stranded entry computation is extracted into the pure function computePriceAdjustItems (no Android dependency, unit-testable),
        // the O(n) monotonic-pointer implementation unchanged
        val agg = computePriceAdjustItems(records, yearRecords)
        val items = agg.items
        val rise = agg.rise
        val fall = agg.fall
        val upCount = agg.upCount
        val downCount = agg.downCount

        // Stranded count = the number of isStranded records in the selected year (counted straight after storage, no window difference / detection needed)
        val strandedCount = yearRecords.count { it.isStranded }
        val calendarWindows = params.calendarsByYear[params.year]
            ?.filter { it.startsWith(params.year) }
            .orEmpty()
        val missingWindowCount = if (calendarWindows.isEmpty()) {
            0
        } else {
            missingSettledWindowEffectiveDates(
                windowDates = calendarWindows,
                storedEffectiveDates = yearRecords.map { it.effectiveDate },
                today = AppClock.todayIn(CN_ZONE),
            ).size
        }
        val hasUnclassifiedOpeningAdjustment = items.any { !it.isStranded && it.diff == null }

        return PriceAdjustRecordUiState(
            province = params.province,
            grade = params.grade,
            year = params.year,
            years = years,
            items = items,
            upCount = upCount,
            downCount = downCount,
            strandedCount = strandedCount,
            riseTotal = rise,
            fallTotal = fall,
            netChange = rise - fall,
            latestPrice = items.lastOrNull()?.price,
            latestDate = items.lastOrNull()?.date,
            missingWindowCount = missingWindowCount,
            statisticsComplete = missingWindowCount == 0 && !hasUnclassifiedOpeningAdjustment,
        )
    }
}

/** Aggregated rise / drop statistics (items + cumulative rise / drop and counts, for the UI) */
internal data class PriceAdjustAggregates(
    val items: List<PriceAdjustItem>,
    val rise: Double,
    val fall: Double,
    val upCount: Int,
    val downCount: Int,
)

/**
 * Rise / drop and stranded entry computation (a pure function with no Android dependency, covered by regression tests for the cross-year first entry and same-day record semantics).
 * [records] is ascending by effective day (DAO ORDER BY), [yearRecords] ascending is its subsequence →
 * a monotonic pointer is kept while iterating to take "the last entry whose effective day < the current one", O(n) overall
 * (re-scanning the whole table with takeWhile per row would degrade to n² comparisons, noticeable at a few hundred rows).
 */
internal fun computePriceAdjustItems(
    records: List<KOiLPriceEntity>,
    yearRecords: List<KOiLPriceEntity>,
): PriceAdjustAggregates {
    var rise = 0.0
    var fall = 0.0
    var upCount = 0
    var downCount = 0
    val items = mutableListOf<PriceAdjustItem>()
    // The previous non-stranded record (the hold source date for a stranded entry's "held at the X price")
    var lastAdjustLabel: String? = null
    var prevIdx = -1
    yearRecords.forEach { r ->
        // prev uses the full record set's previous one, not the year-filtered one — the first adjustment of the year
        // does not lose its change against the previous year's end (with a year-filtered prev, i==0 would miss it)
        var j = prevIdx + 1
        while (j < records.size && records[j].effectiveDate < r.effectiveDate) j++
        prevIdx = j - 1
        val prevRecord = records.getOrNull(prevIdx)
        val prev = prevRecord?.price
        val diff = if (prev != null) r.price - prev else null
        // Statistics count only non-stranded adjustments (stranded diff=0 never enters; excluding it explicitly is clearer)
        if (diff != null && !r.isStranded) {
            if (diff > 0.001) { rise += diff; upCount++ }
            else if (diff < -0.001) { fall += -diff; downCount++ }
        }
        if (!r.isStranded) lastAdjustLabel = r.effectiveDate.takeLast(5)
        items.add(
            PriceAdjustItem(
                date = r.effectiveDate,
                // An adjustment record shows its effective day; stranded shows the window day (= effective day − 1, matching the database card's "adjustment day 10-15")
                label = if (r.isStranded) {
                    runCatching { LocalDate.parse(r.effectiveDate).minusDays(1).toString().takeLast(5) }
                        .getOrDefault(r.effectiveDate.takeLast(5))
                } else {
                    r.effectiveDate.takeLast(5)
                },
                price = r.price,
                // Stranded = held price (the same as the previous window) → shows 0 flat;
                // the first stranded entry (1-06, the library's first) has prev=null → null (no previous value to compare)
                diff = if (r.isStranded) (diff?.let { 0.0 }) else diff,
                isUp = if (r.isStranded) null else diff?.let { it > 0.001 },
                isStranded = r.isStranded,
                keptFrom = if (r.isStranded) lastAdjustLabel else null,
                // The change on a stranded row is expressed by the "stranded" text, not stacked with a percentage
                pctChange = if (!r.isStranded && diff != null && prev != null && prev > 0.0) {
                    diff / prev
                } else {
                    null
                },
                // Calendar days to the previous record (also shown on stranded rows, i.e. "how many days this price was held")
                daysSincePrev = prevRecord?.let { p ->
                    runCatching {
                        ChronoUnit.DAYS.between(
                            LocalDate.parse(p.effectiveDate),
                            LocalDate.parse(r.effectiveDate),
                        ).toInt()
                    }.getOrNull()
                },
            )
        )
    }
    return PriceAdjustAggregates(items, rise, fall, upCount, downCount)
}
