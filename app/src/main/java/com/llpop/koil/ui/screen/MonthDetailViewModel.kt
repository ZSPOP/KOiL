@file:OptIn(kotlinx.coroutines.FlowPreview::class)


package com.llpop.koil.ui.screen

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.domain.logic.DerivedCalculator
import com.llpop.koil.domain.logic.RecordWithDerived
import com.llpop.koil.domain.logic.SummaryMath
import com.llpop.koil.domain.logic.buildPrevRecordMap
import com.llpop.koil.domain.logic.buildRecentAvgMap
import com.llpop.koil.domain.logic.monthSliceRange
import com.llpop.koil.domain.logic.inChronologicalOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The state of a single month's fuel-spend detail.
 *
 * [records] newest → oldest, the same order as the data page's former per-month grouping;
 * [prevMap] includes the cross-month boundary "this month's first record → last month's last record",
 * otherwise each month's first card degrades to "first record" and loses the date chain / distance range / month-over-month.
 */
data class MonthDetailUiState(
    val monthKey: String = "",
    val records: List<RecordWithDerived> = emptyList(),
    val prevMap: Map<Long, RecordWithDerived> = emptyMap(),
    val recentAvgMap: Map<Long, Pair<Double, Int>> = emptyMap(),
    val totalAmount: Double = 0.0,
    val totalOil: Double = 0.0,
    /** This month's total distance: accumulated from each record's [RecordWithDerived.distance] (the data page's basis) */
    val totalDistance: Double = 0.0,
    val totalPayable: Double = 0.0,
    /** The first frame is not computed yet: no empty state is drawn, so "no records" does not flash before the list appears */
    val loading: Boolean = true,
)

/**
 * The monthly fuel-spend page.
 *
 * The data source is the whole table's Flow sliced by [monthKey] rather than a per-month query: fuel economy / distance range / month-over-month are all
 * computed by [DerivedCalculator] down the whole "full-tank anchor" chain, and taking a single month would lose the anchor and mismatch the data page's numbers.
 * Individual fuelling records are small in scale (thousands), so sharing the data page's basis matters more than saving this one query.
 */
class MonthDetailViewModel(
    private val recordDao: KOiLRecordDao,
    private val settings: AppSettings,
    val monthKey: String,
) : ViewModel() {

    private val _uiState = MutableStateFlow(MonthDetailUiState(monthKey = monthKey))
    val uiState: StateFlow<MonthDetailUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            combine(
                // The same debounce as the data page: recompute once for batch imports / rapid edits
                recordDao.observeAll().debounce(120),
                settings.abnormalThreshold,
            ) { raw, pct -> raw to pct }
                .collect { (raw, pct) -> refresh(raw, pct) }
        }
    }

    private suspend fun refresh(raw: List<KOiLRecordEntity>, abnormalThresholdPct: Double) {
        val computed = withContext(Dispatchers.Default) {
            val sorted = raw.inChronologicalOrder()
            val derived = DerivedCalculator.compute(sorted, abnormalThresholdPct)
            val range = monthSliceRange(derived, monthKey)
                ?: return@withContext MonthDetailUiState(monthKey = monthKey, loading = false)
            val slice = derived.subList(range.first, range.last + 1)
            // This month's first record's "previous" must land on last month's last record; the rest share the data page's basis
            val recordsDesc = slice.reversed()
            val prevMap = buildPrevRecordMap(
                recordsDesc = recordsDesc,
                previousBeforeFirst = if (range.first > 0) derived[range.first - 1] else null,
            )
            val recentAvgMap = buildRecentAvgMap(derived, range)
            MonthDetailUiState(
                monthKey = monthKey,
                records = recordsDesc,
                prevMap = prevMap,
                recentAvgMap = recentAvgMap,
                totalAmount = slice.sumOf { it.record.actualAmount },
                totalOil = slice.sumOf { it.record.oilAmount },
                // Same basis as the overview: [SummaryMath.totalDistance] drops negative and non-finite segments, so a record
                // whose mileage was entered backwards cannot subtract from this month's total while the overview ignores it.
                totalDistance = SummaryMath.totalDistance(slice),
                totalPayable = slice.sumOf { it.record.payableAmount },
                loading = false,
            )
        }
        _uiState.value = computed
    }
}
