package com.llpop.koil.ui.screen.overview

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.llpop.koil.data.local.DeleteOutcome
import com.llpop.koil.data.local.RecordStore
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.oil.FuelGrades
import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.domain.logic.ConsumptionStatus
import com.llpop.koil.domain.logic.DerivedCalculator
import com.llpop.koil.domain.logic.MileageChain
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.domain.logic.RecordValidator
import com.llpop.koil.domain.logic.RecordWithDerived
import com.llpop.koil.domain.logic.SummaryMath
import com.llpop.koil.domain.logic.TrendSampler
import android.util.Log
import com.llpop.koil.domain.logic.inChronologicalOrder
import com.llpop.koil.util.AppClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

// RecordWithDerived / ConsumptionStatus / computeDerived all go through
// domain.logic.DerivedCalculator (the overview page and the CSV export share one basis)
private const val MIN_DISTANCE = DerivedCalculator.MIN_DISTANCE
/** Trend point sampling cap — with a huge number of records, sample evenly so the whole set never reaches the UI */
private const val MAX_TREND_POINTS = 60
private val dateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

/** The 9 summary metrics (aligned with the web version's basis) */
data class SummaryStats(
    val totalCount: Int = 0,
    val totalOilAmount: Double = 0.0,
    val totalActual: Double = 0.0,
    val totalPayable: Double = 0.0,
    val totalDistance: Double = 0.0,
    val avgOilConsumption: Double? = null,
    val avgCostPerKm: Double? = null,
    val avgUnitPriceActual: Double? = null,
    val avgDistancePerReoil: Double? = null,
    val abnormalCount: Int = 0,
    /** avgOilConsumption / avgCostPerKm come from the "long-term average" fallback (no full-tank anchor: total oil / total distance) and must be shown with a flag */
    val longTermAvg: Boolean = false,
)

/** Trend point */
data class TrendPoint(
    val date: String,
    val oilConsumption: Double? = null,
    val costPerKm: Double? = null,
    val actualAmount: Double = 0.0,
    /** Short closed interval (< 100 km): a single number is highly likely to be distorted, so it is hidden from the trend (still counted in the ledger) */
    val lowConfidence: Boolean = false,
)

data class OverviewUiState(
    val records: List<RecordWithDerived> = emptyList(),
    val stats: SummaryStats = SummaryStats(),
    val prevStats: SummaryStats? = null,
    val trend: List<TrendPoint> = emptyList(),
    val abnormalRecords: List<RecordWithDerived> = emptyList(),
    val avgConsumption: Double = 0.0,
    val range: String = "all",
    /** Trend chart grade filter: "all" = all grades merged, otherwise 92/95/98/0 (affects the trend chart only) */
    val trendGrade: String = "all",
)

/**
 * All input state of the edit / back-entry dialog, its precheck result and save flags live in a separate second state stream, DialogUiState.
 * Not stuffed into OverviewUiState: otherwise every keystroke in the dialog → copy out a brand-new state instance →
 * its List/Set are Compose unstable types → "skip recomposition when values are unchanged" fails entirely → every visible
 * content reading those fields (visible record rows, the 4-grid, the trend chart) enters the whole-page recomposition check.
 * Dialog input changes only DialogUiState, the page-level state stays untouched, and recomposition shrinks to the dialog itself.
 */
data class DialogUiState(
    val editingRecord: KOiLRecordEntity? = null,
    val editDate: String = "",
    val editMileage: String = "",
    val editOilAmount: String = "",
    val editActualAmount: String = "",
    val showEditDialog: Boolean = false,
    val showBackfillDialog: Boolean = false,
    val backfillDate: String = "",
    val backfillMileage: String = "",
    val backfillOilAmount: String = "",
    val backfillActualAmount: String = "",
    val backfillGrade: String = "92",
    // Edit / back-entry deviation precheck (aligned with the home page entry: the reference price is taken by refuel date)
    val editDeviationPct: Double? = null,
    val editDeviationExceeded: Boolean = false,
    // The edit card's validation replicates the back-entry card (the only difference: the date is read-only and the record's own id is excluded)
    val editBeforeFirst: Boolean = false,
    val editSameDayExists: Boolean = false,
    val editMileageConflictType: String = "",
    val editMileageConflictDate: String = "",
    val editMileageConflictValue: Double = 0.0,
    val editOverPayable: Boolean = false,
    val editOverTank: Boolean = false,
    val editTankCapacity: Double = 0.0,
    // The mileage range of the edit date (read-only) (prev+1 ~ next-1, null means unbounded on that side)
    val editRangeMin: Double? = null,
    val editRangeMax: Double? = null,
    val editReady: Boolean = false,
    // Back-entry validation result (user-confirmed rules: date boundary / same-day duplicate / two-way mileage chain + home page basis)
    val backfillBeforeFirst: Boolean = false,
    val backfillSameDayExists: Boolean = false,
    // Mileage chain conflict: type = "prev" (must be greater) / "next" (must be smaller), carrying the neighbour date and mileage for the UI's three-language render
    val backfillMileageConflictType: String = "",
    val backfillMileageConflictDate: String = "",
    val backfillMileageConflictValue: Double = 0.0,
    // Home page basis: price deviation A+B / paid > payable / tank capacity
    val backfillDeviationPct: Double? = null,
    val backfillDeviationExceeded: Boolean = false,
    val backfillOverPayable: Boolean = false,
    val backfillOverTank: Boolean = false,
    // The mileage range accepted for that range after a date is chosen (prev+1 ~ next-1, null means unbounded on that side)
    val backfillRangeMin: Double? = null,
    val backfillRangeMax: Double? = null,
    // Tank capacity (the settings page's live value, for the overTank hint)
    val backfillTankCapacity: Double = 0.0,
    val backfillReady: Boolean = false,
    // Edit / back-entry reference unit price (taken by refuel date, following the grade) and the automatically computed payable amount
    val editReferencePrice: Double? = null,
    val editPayableAmount: String = "",
    val editGrade: String = "92",
    val editProvince: String = "",
    val backfillReferencePrice: Double? = null,
    val backfillPayableAmount: String = "",
    val backfillProvince: String = "",
    // Calendar refuel-date markers (all refuel dates of the current province, for calendar dots)
    val editRecordDates: Set<String> = emptySet(),
    val backfillRecordDates: Set<String> = emptySet(),
    // Back-entry / edit save re-entrancy guard (aligned with the home page's isAdding) + failure hint (never swallowing the exception silently)
    // Full-tank flag (the edit card's initial value from editingRecord.isFullTank, checked by default for back-entry; recomputes the whole chain live once changed)
    val editIsFullTank: Boolean = true,
    val backfillIsFullTank: Boolean = true,
    val isSavingBackfill: Boolean = false,
    val isSavingEdit: Boolean = false,
    val saveError: Boolean = false,
)

@OptIn(kotlinx.coroutines.FlowPreview::class)
class OverviewViewModel(
    private val recordDao: KOiLRecordDao,
    private val recordStore: RecordStore,
    private val settings: AppSettings,
    private val syncer: OilPriceDbSyncer,
    private val priceDao: KOiLPriceDao,
) : ViewModel() {

    private val _uiState = MutableStateFlow(OverviewUiState())
    val uiState: StateFlow<OverviewUiState> = _uiState.asStateFlow()

    // The dialog's separate state stream (see the DialogUiState comment)
    private val _dialogState = MutableStateFlow(DialogUiState())
    val dialogState: StateFlow<DialogUiState> = _dialogState.asStateFlow()

    private var allDerived: List<RecordWithDerived> = emptyList()
    private var lastRawRecords: List<KOiLRecordEntity> = emptyList()
    private var abnormalThresholdPct: Double = AppSettings.DEFAULT_ABNORMAL_THRESHOLD

    /** Debounce signal for the edit / back-entry precheck: the database (reference price + deviation) is queried only after 180 ms of input pause, so input jitter does not hammer the DB */
    private val editPrecheckFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val backfillPrecheckFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * Delete failure event (carrying the record id for diagnosis; the UI only cares that "a delete failed once").
     *
     * Deletion is a core write, and the UI closes the dialog before calling here, so after a failure there is not even a retry entry,
     * so it cannot be silent; meanwhile the exception in [deleteRecord] would reach a viewModelScope without a CoroutineExceptionHandler
     * (an outright crash), so it cannot be let out either. Catch the exception + emit one event, the page shows a Snackbar,
     * the same approach as saveEdit / saveBackfill's saveError.
     */
    private val deleteFailFlow = MutableSharedFlow<Long>(extraBufferCapacity = 1)
    val deleteFail: SharedFlow<Long> = deleteFailFlow.asSharedFlow()

    /**
     * "The record was deleted but the cloud sync delete mark was not written" event.
     *
     * Kept apart from [deleteFail]: a delete failure = the record is still there and can be retried; in this one the record is already deleted,
     * only the cloud does not know, and the next sync may merge this row back locally. The hint text must differ,
     * otherwise the user either thinks it was not deleted and deletes again, or thinks it is gone for good.
     */
    private val deleteSyncMarkFailFlow = MutableSharedFlow<Long>(extraBufferCapacity = 1)
    val deleteSyncMarkFail: SharedFlow<Long> = deleteSyncMarkFailFlow.asSharedFlow()

    /**
     * The conflated trigger signal for the overview recomputation (CONFLATED = only the newest one is kept).
     * 3 filters + average + sortedByDescending must not run on the main thread:
     * with tens of thousands of records that is a real frame drop (not "maybe later", but every range switch / record add).
     * Callers only trySend; a single consuming coroutine computes on Default and merges the state back on the main thread,
     * naturally serial, so two interleaved recomputations cannot write state out of order.
     */
    private val recomputeSignal = Channel<Unit>(Channel.CONFLATED)

    init {
        viewModelScope.launch {
            while (true) {
                recomputeSignal.receive()
                doRecompute()
            }
        }
        viewModelScope.launch {
            editPrecheckFlow.debounce(180).collect { doRunEditPrecheck() }
        }
        viewModelScope.launch {
            backfillPrecheckFlow.debounce(180).collect { doRunBackfillPrecheck() }
        }
        viewModelScope.launch {
            // debounce merges consecutive writes (bulk import / rapid add and delete), recomputing once after a 120 ms pause;
            // sorting + derived computation (O(n)) switch to Dispatchers.Default, not blocking the main thread; the state update still returns to the main thread
            recordDao.observeAll().debounce(120).collect { raw ->
                val pair = withContext(Dispatchers.Default) {
                    val sorted = raw.inChronologicalOrder()
                    sorted to DerivedCalculator.compute(sorted, abnormalThresholdPct)
                }
                lastRawRecords = pair.first
                allDerived = pair.second
                recompute()
            }
        }
        // Listen for anomalous fuel-economy threshold changes, so the overview page recomputes immediately after a settings page change
        viewModelScope.launch {
            settings.abnormalThreshold.collect { pct ->
                abnormalThresholdPct = pct
                if (lastRawRecords.isNotEmpty()) {
                    allDerived = withContext(Dispatchers.Default) {
                        DerivedCalculator.compute(lastRawRecords, pct)
                    }
                    recompute()
                }
            }
        }
        // Restore the previous range selection at start-up (the range is persisted and kept across restarts)
        viewModelScope.launch {
            val saved = settings.summaryRange.first()
            if (saved in listOf("all", "3m", "6m", "year")) {
                _uiState.value = _uiState.value.copy(range = saved)
                recompute()
            }
        }
    }

    fun setRange(range: String) {
        _uiState.value = _uiState.value.copy(range = range)
        // Range selection persistence (still the previous choice after a restart)
        viewModelScope.launch { settings.setSummaryRange(range) }
        recompute()
    }

    /** Switch the trend chart grade (affects only the trend curve, not persisted to disk) */
    fun setTrendGrade(grade: String) {
        _uiState.value = _uiState.value.copy(trendGrade = grade)
        recompute()
    }

    /** Trigger one recomputation (non-blocking, multiple calls merge into one automatically) */
    private fun recompute() {
        recomputeSignal.trySend(Unit)
    }

    /** The real recomputation: filter the range → summary → trend → anomaly list, all on Default, writing state on the main thread only at the last step */
    private suspend fun doRecompute() {
        val derivedRecords = allDerived
        val uiSnapshot = _uiState.value
        val range = uiSnapshot.range
        val trendGrade = uiSnapshot.trendGrade
        val (start, prevStart, prevEnd) = rangeBounds(range)
        // String comparison: reoilDate is fixed yyyy-MM-dd zero-padded, so lexicographic order equals time order (instead of LocalDate.parse per row,
        // measured 2000 rows 7.25ms → 1.17ms, 6.2x faster; and it removes object allocation and parse exceptions on the main thread).
        val startStr = start.toString()
        val prevStartStr = prevStart.toString()
        val prevEndStr = prevEnd.toString()

        val computed = withContext(Dispatchers.Default) {
            // The "all" range reuses the original list directly (reversed() creates a new one and does not pollute allDerived), saving one full filter + copy
            val filtered = if (range == "all") derivedRecords
            else derivedRecords.filter { it.record.reoilDate >= startStr }
            // For "all" the previous period is an empty range (1970-01-01 ~ 1970-01-01), so it is empty without filtering
            val prevFiltered = if (range == "all") emptyList()
            else derivedRecords.filter {
                it.record.reoilDate >= prevStartStr && it.record.reoilDate < prevEndStr
            }
            val stats = computeSummary(filtered)
            val prevStats = if (prevFiltered.isNotEmpty()) computeSummary(prevFiltered) else null
            // The trend chart filters by grade (all / 92 / 95 / 98 / 0); the six metrics / anomaly card / history list still use all records
            val trend = computeTrend(if (trendGrade == "all") filtered else filtered.filter { it.record.oilGrade == trendGrade })
            // The display average excludes short trips (a single number is highly likely distorted, consistent with the anomaly basis); the ledger is unaffected (goes through computeSummary)
            val avgCons = filtered.filter { !it.shortInterval }.mapNotNull { it.oilConsumption }.average().let { if (it.isNaN()) 0.0 else it }
            val abnormal = filtered.filter {
                it.consumptionStatus == ConsumptionStatus.HIGH || it.consumptionStatus == ConsumptionStatus.LOW
            }.sortedByDescending { kotlin.math.abs(it.deviationPct) }
            ComputedView(
                records = filtered.reversed(),
                stats = stats,
                prevStats = prevStats,
                trend = trend,
                abnormal = abnormal,
                avgConsumption = avgCons,
            )
        }
        // Land on the latest state (meanwhile the user may have switched unrelated fields such as the dialog, so no whole overwrite with a stale snapshot)
        _uiState.update {
            it.copy(
                records = computed.records,
                stats = computed.stats,
                prevStats = computed.prevStats,
                trend = computed.trend,
                abnormalRecords = computed.abnormal,
                avgConsumption = computed.avgConsumption,
            )
        }
    }

    private data class ComputedView(
        val records: List<RecordWithDerived>,
        val stats: SummaryStats,
        val prevStats: SummaryStats?,
        val trend: List<TrendPoint>,
        val abnormal: List<RecordWithDerived>,
        val avgConsumption: Double,
    )

    /** Returns (start of the current range, start of the previous period, end of the previous period) */
    private fun rangeBounds(range: String): Triple<LocalDate, LocalDate, LocalDate> {
        val now = AppClock.today()
        return when (range) {
            "year" -> {
                val start = LocalDate.of(now.year, 1, 1)
                val prevStart = LocalDate.of(now.year - 1, 1, 1)
                Triple(start, prevStart, start)
            }
            "6m" -> {
                val start = now.minusMonths(6)
                val prevEnd = start
                val prevStart = start.minusMonths(6)
                Triple(start, prevStart, prevEnd)
            }
            "3m" -> {
                val start = now.minusMonths(3)
                val prevEnd = start
                val prevStart = start.minusMonths(3)
                Triple(start, prevStart, prevEnd)
            }
            else -> Triple(LocalDate.of(1970, 1, 1), LocalDate.of(1970, 1, 1), LocalDate.of(1970, 1, 1))
        }
    }

    // ===== Edit =====
    fun startEdit(record: KOiLRecordEntity) {
        val province = record.province ?: ""
        _dialogState.value = _dialogState.value.copy(
            editingRecord = record,
            editDate = record.reoilDate,
            // Double.toString produces "12345.0"/"40.0", leaving a pointless decimal point in the edit field,
            // and appending input easily turns it into "12345.05". Integers show as integers, decimals keep their value.
            editMileage = record.mileage.editText(),
            editOilAmount = record.oilAmount.editText(),
            editActualAmount = record.actualAmount.editText(),
            // Payable is computed automatically from the reference price; not computed yet when it opens → empty (shows "to be computed"), refreshed as soon as precheck finishes
            editPayableAmount = "",
            editGrade = record.oilGrade ?: "92",
            editProvince = province,
            editIsFullTank = record.isFullTank,
            editRecordDates = reoilDatesFor(province),
            // Reset the edit card's validation state on open (aligned with the back-entry card)
            editBeforeFirst = false,
            editSameDayExists = false,
            editMileageConflictType = "",
            editMileageConflictDate = "",
            editMileageConflictValue = 0.0,
            editDeviationPct = null,
            editDeviationExceeded = false,
            editOverPayable = false,
            editOverTank = false,
            editTankCapacity = 0.0,
            editReferencePrice = null,
            editRangeMin = null,
            editRangeMax = null,
            editReady = false,
            isSavingEdit = false,
            saveError = false,
            showEditDialog = true,
        )
        // Run the precheck on open: the reference price (grade unit price) is brought out automatically and payable is computed automatically, avoiding ¥--
        runEditPrecheck()
    }

    fun setEditDate(v: String) { _dialogState.value = _dialogState.value.copy(editDate = v); runEditPrecheck() }
    fun setEditMileage(v: String) { _dialogState.value = _dialogState.value.copy(editMileage = v); runEditPrecheck() }
    fun setEditOilAmount(v: String) {
        _dialogState.value = _dialogState.value.copy(editOilAmount = v)
        // Payable computed automatically (aligned with the back-entry card / the home page's updatePayable: volume × reference unit price)
        updateEditPayable()
        runEditPrecheck()
    }
    fun setEditActualAmount(v: String) { _dialogState.value = _dialogState.value.copy(editActualAmount = v); runEditPrecheck() }
    fun setEditGrade(v: String) { _dialogState.value = _dialogState.value.copy(editGrade = v); updateEditPayable(); runEditPrecheck() }
    fun setEditProvince(v: String) {
        _dialogState.value = _dialogState.value.copy(editProvince = v, editRecordDates = reoilDatesFor(v))
        runEditPrecheck()
    }
    /** Edit the full-tank flag: all derived fields recompute live, no cache to clear */
    fun setEditFullTank(v: Boolean) { _dialogState.value = _dialogState.value.copy(editIsFullTank = v) }
    /** The edit card's payable computed automatically (aligned with the back-entry card's updateBackfillPayable), refreshed instantly when volume / grade / reference price change; cleared to "to be computed" when not computable */
    private fun updateEditPayable() {
        val s = _dialogState.value
        val amount = s.editOilAmount.toDoubleOrNull()
        val price = s.editReferencePrice
        val payable = if (amount != null && amount.isFinite() && amount > 0 &&
            price != null && price.isFinite() && price > 0
        ) {
            (amount * price).takeIf { it.isFinite() && it >= 0 }
                ?.let { String.format(Locale.ROOT, "%.2f", it) }
        } else null
        _dialogState.update { it.copy(editPayableAmount = payable ?: "") }
    }

    /** The edit deviation precheck entry (the debounce signal, actual execution in doRunEditPrecheck) */
    private fun runEditPrecheck() {
        editPrecheckFlow.tryEmit(Unit)
    }

    /** Edit validation (replicating the back-entry card: date boundary / same-day duplicate / two-way mileage chain + deviation A+B / paid > payable / tank capacity; the only differences: the date is read-only and the record's own id is excluded) */
    private suspend fun doRunEditPrecheck() {
        val s = _dialogState.value
        val r = s.editingRecord ?: return
        val grade = s.editGrade
        val date = s.editDate
        val mileage = s.editMileage.toDoubleOrNull()
        val amount = s.editOilAmount.toDoubleOrNull()
        val actual = s.editActualAmount.toDoubleOrNull()
        val province = s.editProvince.ifBlank { settings.defaultProvince.first() }
        // Reference unit price (the latest price ≤ the refuel date)
        val label = FuelGrades.normalize(grade) ?: FuelGrades.GAS92
        val refPrice = if (date.isNotBlank()) priceDao.getLatestPrice(province, label, date)?.price else null
        // Tank capacity (home page basis)
        val tankCapacity = settings.tankCapacity.first().toDouble()

        var beforeFirst = false
        var sameDayExists = false
        var mileageConflictType = ""
        var mileageConflictDate = ""
        var mileageConflictValue = 0.0
        var devPct: Double? = null
        var devExceeded = false
        var overPayable = false
        var overTank = false
        var effectivePayable: Double? = null
        var rangeMin: Double? = null
        var rangeMax: Double? = null

        if (date.isNotBlank()) {
            // 1) Not earlier than the first row (skipped when the edit target is the earliest record itself: it has no "previous row",
            //    and after excluding itself the second row cannot serve as the previous row, otherwise editing the earliest record is always beforeFirst)
            val earliest = recordDao.getEarliest()
            beforeFirst = MileageChain.isBeforeFirst(date, mileage, earliest, editingId = r.id)
            // 2) Same-day same-mileage duplicate (excluding itself)
            val sameDay = recordDao.getSameDayRecordsExcluding(date, r.id)
            if (mileage != null) {
                sameDayExists = sameDay.any { it.mileage == mileage }
            }
            // 3) Mileage chain: same-day records participate in id order, not just the cross-day prev/next.
            //    The edit target's id is fixed → the previous neighbour = the largest of the same-day ids that are smaller, the next neighbour = the smallest of those that are larger.
            val chain = MileageChain.forEdit(
                sameDayById = sameDay,
                editingId = r.id,
                beforeDate = recordDao.getBeforeDate(date),
                afterDate = recordDao.getAfterDate(date),
            )
            val prev = chain.prev
            val next = chain.next
            if (mileage != null && mileage > 0) {
                val conflict = MileageChain.conflict(mileage, chain)
                if (conflict != null) {
                    mileageConflictType = conflict.type
                    mileageConflictDate = conflict.date
                    mileageConflictValue = conflict.value
                }
            }
            // 4) The mileage range accepted for that date (prev+1 ~ next-1, null on the unbounded side)
            rangeMin = prev?.let { it.mileage + 1 }
            rangeMax = next?.let { it.mileage - 1 }
            if (rangeMin != null && rangeMax != null && rangeMin > rangeMax) {
                rangeMin = null
                rangeMax = null
            }
        }

        // 4) Price deviation (home page basis A+B: A the reference-price deviation first, B paid vs payable without a reference price, threshold = settings page)
        if (date.isNotBlank() && amount != null && amount.isFinite() && amount > 0 &&
            actual != null && actual.isFinite() && actual > 0
        ) {
            val result = syncer.checkDeviation(province, grade, date, amount, actual)
            val threshold = result.thresholdPercent
            // Payable may only be recomputed as "current reference price × volume"; the possibly lagging payableInput in the dialog must not be used,
            // otherwise after a grade / province switch, paid > the new payable would still be let through by the old payable.
            val referencePrice = result.referencePrice
                ?.takeIf { it.isFinite() && it > 0 }
                ?: refPrice?.takeIf { it.isFinite() && it > 0 }
            effectivePayable = referencePrice
                ?.let { amount * it }
                ?.takeIf { it.isFinite() && it >= 0 }
            if (result.referencePrice != null && result.referencePrice > 0) {
                devPct = result.deviationPercent
                devExceeded = result.hasDeviation
            } else {
                val pct = if (effectivePayable != null && effectivePayable > 0)
                    kotlin.math.abs(actual - effectivePayable) / effectivePayable * 100 else 0.0
                devPct = pct
                devExceeded = pct > threshold
            }
            // 5) paid > payable always blocks (= allowed)
            if (effectivePayable != null && effectivePayable > 0 && actual > effectivePayable) {
                overPayable = true
            }
        }
        // 6) Tank capacity (volume > tank capacity)
        if (amount != null && amount > tankCapacity && tankCapacity > 0) {
            overTank = true
        }

        val fieldsValid = mileage != null && amount != null && actual != null &&
            RecordValidator.isValidRecord(
                date,
                mileage,
                amount,
                effectivePayable ?: actual,
                actual,
            )
        val ready = fieldsValid &&
            !beforeFirst && !sameDayExists &&
            mileageConflictType.isEmpty() &&
            !devExceeded && !overPayable && !overTank

        // Merged with update, writing only the precheck result fields (avoiding a whole write-back with the `s.copy(...)` captured at the start,
        // which would overwrite what the user kept typing during the precheck with a stale snapshot, "swallowing" the input).
        _dialogState.update {
            it.copy(
                editReferencePrice = refPrice,
                editDeviationPct = devPct,
                editDeviationExceeded = devExceeded,
                editBeforeFirst = beforeFirst,
                editSameDayExists = sameDayExists,
                editMileageConflictType = mileageConflictType,
                editMileageConflictDate = mileageConflictDate,
                editMileageConflictValue = mileageConflictValue,
                editOverPayable = overPayable,
                editOverTank = overTank,
                editTankCapacity = tankCapacity,
                editRangeMin = rangeMin,
                editRangeMax = rangeMax,
                editReady = ready,
                saveError = false,
            )
        }
        // Refresh the automatic payable as soon as the reference price is ready (so the opened dialog does not stay at "to be computed")
        updateEditPayable()
    }

    fun saveEdit() {
        val s = _dialogState.value
        val r = s.editingRecord ?: return
        // Aligned with the back-entry card — saving is allowed only when the whole precheck passes (date boundary / same-day duplicate / mileage chain / deviation A+B / paid > payable / tank capacity)
        // isSavingEdit re-entrancy guard (a fast double tap does not run concurrent updates) + failure hint (never swallowing the exception silently)
        if (s.editDate.isBlank() || !s.editReady || s.isSavingEdit) return
        viewModelScope.launch {
            val cur = _dialogState.value
            if (cur.isSavingEdit) return@launch
            _dialogState.value = cur.copy(isSavingEdit = true, saveError = false)
            try {
                // Re-run the precheck synchronously before saving: editReady comes from the 180 ms debounced result and is a stale input snapshot.
                // Not re-running would write the old / invalid value back to the database when "a broken input is saved immediately".
                doRunEditPrecheck()
                val fresh = _dialogState.value
                val mileage = fresh.editMileage.toDoubleOrNull()
                val oilAmount = fresh.editOilAmount.toDoubleOrNull()
                val actual = fresh.editActualAmount.toDoubleOrNull()
                if (!fresh.editReady || fresh.editDate.isBlank() ||
                    mileage == null || oilAmount == null || actual == null
                ) {
                    _dialogState.update { it.copy(isSavingEdit = false, saveError = true) }
                    return@launch
                }
                val province = fresh.editProvince.ifBlank { settings.defaultProvince.first() }
                recordStore.update(
                    r.copy(
                        reoilDate = fresh.editDate,
                        mileage = mileage,
                        oilAmount = oilAmount,
                        // Fall back to this refuel's paid when payable is not computable (aligned with the back-entry card), never keeping the old payable
                        payableAmount = fresh.editPayableAmount.toDoubleOrNull() ?: actual,
                        actualAmount = actual,
                        oilGrade = fresh.editGrade,
                        oilPrice = fresh.editReferencePrice ?: r.oilPrice,
                        province = province,
                        isFullTank = fresh.editIsFullTank,
                    )
                )
                _dialogState.value = _dialogState.value.copy(
                    showEditDialog = false, editingRecord = null,
                    isSavingEdit = false, saveError = false,
                )
            } catch (_: Exception) {
                _dialogState.value = _dialogState.value.copy(isSavingEdit = false, saveError = true)
            }
        }
    }

    fun cancelEdit() {
        _dialogState.value = _dialogState.value.copy(
            showEditDialog = false, editingRecord = null,
            isSavingEdit = false, saveError = false,
        )
    }

    /** All refuel dates of that province (for calendar dots) */
    private fun reoilDatesFor(province: String): Set<String> =
        lastRawRecords.filter { it.province == province }.map { it.reoilDate }.toSet()

    // ===== Back-entry dialog (source=backfill_modal) =====
    fun openBackfill() {
        viewModelScope.launch {
            val home = settings.defaultProvince.first()
            val defaultGrade = settings.defaultOilGrade.first()
                .takeIf { FuelGrades.isValid(it) } ?: FuelGrades.GAS92
            _dialogState.value = _dialogState.value.copy(
                showBackfillDialog = true,
                backfillDate = AppClock.today().format(dateFormatter),
                backfillMileage = "",
                backfillOilAmount = "",
                backfillActualAmount = "",
                backfillPayableAmount = "",
                backfillGrade = defaultGrade,
                backfillProvince = home,
                backfillIsFullTank = true,
                backfillRecordDates = reoilDatesFor(home),
                // Reset the whole validation state on open: otherwise the previous back-entry's ready / reference price lingers into the new dialog,
                // and before the 180 ms precheck finishes the button shows "savable" and payable is computed at the old price.
                backfillBeforeFirst = false,
                backfillSameDayExists = false,
                backfillMileageConflictType = "",
                backfillMileageConflictDate = "",
                backfillMileageConflictValue = 0.0,
                backfillDeviationPct = null,
                backfillDeviationExceeded = false,
                backfillOverPayable = false,
                backfillOverTank = false,
                backfillRangeMin = null,
                backfillRangeMax = null,
                backfillTankCapacity = 0.0,
                backfillReferencePrice = null,
                backfillReady = false,
                isSavingBackfill = false,
                saveError = false,
            )
            // Run the precheck on open: the reference price (grade unit price) is brought out automatically, avoiding ¥--
            runBackfillPrecheck()
        }
    }
    fun setBackfillDate(v: String) { _dialogState.value = _dialogState.value.copy(backfillDate = v); runBackfillPrecheck() }
    fun setBackfillMileage(v: String) { _dialogState.value = _dialogState.value.copy(backfillMileage = v); runBackfillPrecheck() }
    fun setBackfillOilAmount(v: String) {
        _dialogState.value = _dialogState.value.copy(backfillOilAmount = v)
        // Payable computed automatically (aligned with the home page's updatePayable: volume × reference unit price)
        updateBackfillPayable()
        runBackfillPrecheck()
    }
    fun setBackfillActualAmount(v: String) { _dialogState.value = _dialogState.value.copy(backfillActualAmount = v); runBackfillPrecheck() }
    fun setBackfillGrade(v: String) { _dialogState.value = _dialogState.value.copy(backfillGrade = v); runBackfillPrecheck() }
    /** Back-entry full-tank flag (checked by default; only a nozzle click-off means full, independent of the volume) */
    fun setBackfillFullTank(v: Boolean) { _dialogState.value = _dialogState.value.copy(backfillIsFullTank = v) }
    fun setBackfillProvince(v: String) {
        _dialogState.value = _dialogState.value.copy(backfillProvince = v, backfillRecordDates = reoilDatesFor(v))
        runBackfillPrecheck()
    }
    /** The back-entry payable computed automatically (aligned with the home page's updatePayable), refreshed instantly when volume or the reference price changes; cleared to "to be computed" when not computable */
    private fun updateBackfillPayable() {
        val s = _dialogState.value
        val amount = s.backfillOilAmount.toDoubleOrNull()
        val price = s.backfillReferencePrice
        val payable = if (amount != null && amount.isFinite() && amount > 0 &&
            price != null && price.isFinite() && price > 0
        ) {
            (amount * price).takeIf { it.isFinite() && it >= 0 }
                ?.let { String.format(Locale.ROOT, "%.2f", it) }
        } else null
        _dialogState.update { it.copy(backfillPayableAmount = payable ?: "") }
    }
    fun cancelBackfill() {
        _dialogState.value = _dialogState.value.copy(
            showBackfillDialog = false,
            isSavingBackfill = false, saveError = false,
        )
    }

    /** The back-entry deviation precheck entry (the debounce signal, actual execution in doRunBackfillPrecheck) */
    private fun runBackfillPrecheck() {
        backfillPrecheckFlow.tryEmit(Unit)
    }

    /** Back-entry deviation precheck (user-confirmed rules: date boundary / same-day duplicate / two-way mileage chain + home page basis A+B deviation / paid > payable / tank capacity) */
    private suspend fun doRunBackfillPrecheck() {
        val s = _dialogState.value
        val grade = s.backfillGrade
        val date = s.backfillDate
        val mileage = s.backfillMileage.toDoubleOrNull()
        val amount = s.backfillOilAmount.toDoubleOrNull()
        val actual = s.backfillActualAmount.toDoubleOrNull()
        val province = s.backfillProvince.ifBlank { settings.defaultProvince.first() }
        // Reference unit price (the latest price ≤ the refuel date)
        val label = FuelGrades.normalize(grade) ?: FuelGrades.GAS92
        val refPrice = if (date.isNotBlank()) priceDao.getLatestPrice(province, label, date)?.price else null
        // Tank capacity (home page basis)
        val tankCapacity = settings.tankCapacity.first().toDouble()

        var beforeFirst = false
        var sameDayExists = false
        var mileageConflictType = ""
        var mileageConflictDate = ""
        var mileageConflictValue = 0.0
        var devPct: Double? = null
        var devExceeded = false
        var overPayable = false
        var overTank = false
        var effectivePayable: Double? = null
        var rangeMin: Double? = null
        var rangeMax: Double? = null

        if (date.isNotBlank()) {
            // 1) Not earlier than the first row (date < firstDate, or same day with a smaller mileage)
            val earliest = recordDao.getEarliest()
            beforeFirst = MileageChain.isBeforeFirst(date, mileage, earliest)
            // 2) Same-day same-mileage duplicate
            val sameDay = recordDao.getSameDayRecords(date)
            if (mileage != null) {
                sameDayExists = sameDay.any { it.mileage == mileage }
            }
            // 3) Mileage chain: a back-entered new record's id is necessarily greater than every existing record, so the same-day chain tail is the last same-day row;
            //    with other same-day records, the new mileage must be greater than the same-day maximum, otherwise a negative-mileage segment is derived.
            val chain = MileageChain.forBackfill(
                sameDayById = sameDay,
                beforeDate = recordDao.getBeforeDate(date),
                afterDate = recordDao.getAfterDate(date),
            )
            val prev = chain.prev
            val next = chain.next
            if (mileage != null && mileage > 0) {
                val conflict = MileageChain.conflict(mileage, chain)
                if (conflict != null) {
                    mileageConflictType = conflict.type
                    mileageConflictDate = conflict.date
                    mileageConflictValue = conflict.value
                }
            }
            // 4) The mileage range accepted for that range after a date is chosen (prev+1 ~ next-1, null on the unbounded side)
            rangeMin = prev?.let { it.mileage + 1 }
            rangeMax = next?.let { it.mileage - 1 }
            if (rangeMin != null && rangeMax != null && rangeMin > rangeMax) {
                // Range anomaly (the previous row is greater than the next) → no range hint; only a mileage chain conflict blocks
                rangeMin = null
                rangeMax = null
            }
        }

        // 4) Price deviation (home page basis A+B: A the reference-price deviation first, B paid vs payable without a reference price, threshold = settings page)
        if (date.isNotBlank() && amount != null && amount.isFinite() && amount > 0 &&
            actual != null && actual.isFinite() && actual > 0
        ) {
            val result = syncer.checkDeviation(province, grade, date, amount, actual)
            val threshold = result.thresholdPercent
            // Payable may only be recomputed as "current reference price × volume"; the possibly lagging payableInput in the dialog must not be used,
            // otherwise after a grade / province switch, paid > the new payable would still be let through by the old payable.
            val referencePrice = result.referencePrice
                ?.takeIf { it.isFinite() && it > 0 }
                ?: refPrice?.takeIf { it.isFinite() && it > 0 }
            effectivePayable = referencePrice
                ?.let { amount * it }
                ?.takeIf { it.isFinite() && it >= 0 }
            if (result.referencePrice != null && result.referencePrice > 0) {
                devPct = result.deviationPercent
                devExceeded = result.hasDeviation
            } else {
                val pct = if (effectivePayable != null && effectivePayable > 0)
                    kotlin.math.abs(actual - effectivePayable) / effectivePayable * 100 else 0.0
                devPct = pct
                devExceeded = pct > threshold
            }
            // 5) paid > payable always blocks (= allowed)
            if (effectivePayable != null && effectivePayable > 0 && actual > effectivePayable) {
                overPayable = true
            }
        }
        // 6) Tank capacity (volume > tank capacity)
        if (amount != null && amount > tankCapacity && tankCapacity > 0) {
            overTank = true
        }

        val fieldsValid = mileage != null && amount != null && actual != null &&
            RecordValidator.isValidRecord(
                date,
                mileage,
                amount,
                effectivePayable ?: actual,
                actual,
            )
        val ready = fieldsValid &&
            !beforeFirst && !sameDayExists &&
            mileageConflictType.isEmpty() &&
            !devExceeded && !overPayable && !overTank

        // Same as the edit card — no whole write-back of a stale snapshot, avoiding overwriting new input during the precheck
        _dialogState.update {
            it.copy(
                backfillReferencePrice = refPrice,
                backfillBeforeFirst = beforeFirst,
                backfillSameDayExists = sameDayExists,
                backfillMileageConflictType = mileageConflictType,
                backfillMileageConflictDate = mileageConflictDate,
                backfillMileageConflictValue = mileageConflictValue,
                backfillDeviationPct = devPct,
                backfillDeviationExceeded = devExceeded,
                backfillOverPayable = overPayable,
                backfillOverTank = overTank,
                backfillRangeMin = rangeMin,
                backfillRangeMax = rangeMax,
                backfillTankCapacity = tankCapacity,
                backfillReady = ready,
                saveError = false,
            )
        }
        // Refresh the automatic payable as soon as the reference price is ready (so the opened dialog does not stay at "to be computed")
        updateBackfillPayable()
    }

    fun saveBackfill() {
        val s = _dialogState.value
        // User-confirmed rules — saving is allowed only when the whole precheck passes (date boundary / same-day duplicate / mileage chain / deviation A+B / paid > payable / tank capacity)
        // isSavingBackfill re-entrancy guard (a fast double tap does not run concurrent inserts and crash on the unique constraint) + try-catch failure hint
        if (s.backfillDate.isBlank() || !s.backfillReady || s.isSavingBackfill) return
        viewModelScope.launch {
            val cur = _dialogState.value
            if (cur.isSavingBackfill) return@launch
            _dialogState.value = cur.copy(isSavingBackfill = true, saveError = false)
            try {
                // Re-run the precheck synchronously before saving: backfillReady is the 180 ms debounced stale snapshot,
                // and a freshly opened dialog may still carry the previous ready (see the openBackfill reset).
                doRunBackfillPrecheck()
                val fresh = _dialogState.value
                val curMileage = fresh.backfillMileage.toDoubleOrNull()
                val curOil = fresh.backfillOilAmount.toDoubleOrNull()
                val curActual = fresh.backfillActualAmount.toDoubleOrNull()
                // A parse failure / failed validation must reset the re-entrancy guard, otherwise the save button stays greyed out forever
                if (!fresh.backfillReady || fresh.backfillDate.isBlank() ||
                    curMileage == null || curOil == null || curActual == null
                ) {
                    _dialogState.update { it.copy(isSavingBackfill = false, saveError = true) }
                    return@launch
                }
                val payable = fresh.backfillPayableAmount.toDoubleOrNull() ?: curActual
                val province = fresh.backfillProvince.ifBlank { settings.defaultProvince.first() }
                recordStore.insert(
                    KOiLRecordEntity(
                        reoilDate = fresh.backfillDate,
                        mileage = curMileage,
                        oilAmount = curOil,
                        payableAmount = payable,
                        actualAmount = curActual,
                        oilPrice = fresh.backfillReferencePrice ?: (if (curOil > 0) curActual / curOil else null),
                        oilGrade = fresh.backfillGrade,
                        province = province,
                        source = "backfill_modal",
                        isFullTank = fresh.backfillIsFullTank,
                    )
                )
                _dialogState.value = _dialogState.value.copy(
                    showBackfillDialog = false,
                    isSavingBackfill = false,
                    saveError = false,
                )
            } catch (_: Exception) {
                _dialogState.value = _dialogState.value.copy(isSavingBackfill = false, saveError = true)
            }
        }
    }

    /** Delete the record; failures are caught and emitted as [deleteFail], a missing tombstone write as [deleteSyncMarkFail] (the two hints differ) */
    fun deleteRecord(id: Long) {
        viewModelScope.launch {
            val record = recordDao.getById(id) ?: return@launch
            // The tombstone and "clear the undo mark" both live in RecordStore.delete: the two must be one action
            runCatching { recordStore.delete(record) }
                .onSuccess { outcome ->
                    if (outcome == DeleteOutcome.SyncMarkFailed) {
                        Log.w("KOiL", "delete tombstone missing, record removed locally: id=$id")
                        deleteSyncMarkFailFlow.tryEmit(id)
                    }
                }
                .onFailure {
                    // RecordStore propagates CancellationException (e.g. onCleared cancelling the scope),
                    // that is "cancelled" not "delete failed": recording it as a failure would misdirect the diagnosis and no hint should reach the UI
                    if (it is CancellationException) return@launch
                    Log.w("KOiL", "delete record failed: ${it.javaClass.simpleName} ${it.message}")
                    deleteFailFlow.tryEmit(id)
                }
        }
    }

    // ===== Computation =====
    // Derived fields (distance / fuel economy / cost per km / economy status) are all computed by domain.logic.DerivedCalculator.compute

    private fun computeSummary(derived: List<RecordWithDerived>): SummaryStats {
        val totalCount = derived.size
        val totalOilAmount = derived.sumOf { it.record.oilAmount }
        val totalActual = derived.sumOf { it.record.actualAmount }
        val totalPayable = derived.sumOf { it.record.payableAmount }
        // "Cumulative distance" must include every valid mileage segment (short trips were really driven);
        // fuel economy / cost per km are weighted by full-tank closed intervals: Σoil/Σdistance, Σpaid/Σdistance (including short intervals —
        // the oil and distance of every closed interval count, so the ledger strictly equals total oil / total distance, unbiased; a single short trip is marked low-confidence by the UI).
        val totalDistance = SummaryMath.totalDistance(derived)
        val closed = derived.filter { it.spanDistance != null }
        val closedDistance = closed.sumOf { it.spanDistance ?: 0.0 }
        val closedOil = closed.sumOf { it.spanOil ?: 0.0 }
        val closedActual = closed.sumOf { it.spanActual ?: 0.0 }
        // Fallback: with no full-tank anchor at all in the library, degrade to the "long-term average" = total fuel / first-to-last distance (the endpoint
        // level difference is at most about one tank, and the longer the distance the more accurate), which must be shown with the longTermAvg flag, never posing as an interval average.
        var longTermAvg = false
        var avgOilConsumption: Double? = null
        var avgCostPerKm: Double? = null
        if (closedDistance > 0) {
            avgOilConsumption = closedOil / closedDistance * 100
            avgCostPerKm = closedActual / closedDistance
        } else if (derived.size >= 2) {
            val mileageSpan = derived.last().record.mileage - derived.first().record.mileage
            if (mileageSpan > 0) {
                avgOilConsumption = totalOilAmount / mileageSpan * 100
                avgCostPerKm = totalActual / mileageSpan
                longTermAvg = true
            }
        }
        val avgUnitPriceActual = if (totalOilAmount > 0) totalActual / totalOilAmount else null
        val avgDistancePerReoil = SummaryMath.avgDistancePerReoil(derived)
        val abnormalCount = derived.count { it.consumptionStatus == ConsumptionStatus.HIGH || it.consumptionStatus == ConsumptionStatus.LOW }
        return SummaryStats(
            longTermAvg = longTermAvg,            totalCount = totalCount,
            totalOilAmount = NumberFormat.roundToHundredth(totalOilAmount),
            totalActual = NumberFormat.roundToHundredth(totalActual),
            totalPayable = NumberFormat.roundToHundredth(totalPayable),
            totalDistance = NumberFormat.roundToHundredth(totalDistance),
            avgOilConsumption = avgOilConsumption?.let(NumberFormat::roundToHundredth),
            avgCostPerKm = avgCostPerKm?.let(NumberFormat::roundToHundredth),
            avgUnitPriceActual = avgUnitPriceActual?.let(NumberFormat::roundToHundredth),
            avgDistancePerReoil = avgDistancePerReoil?.let(NumberFormat::roundToHundredth),
            abnormalCount = abnormalCount,
        )
    }

    private fun computeTrend(derived: List<RecordWithDerived>): List<TrendPoint> {
        // The sampling logic is extracted into TrendSampler (a pure function, unit-tested for "61/100 rows keep the last one")
        val sampled = TrendSampler.sample(derived, MAX_TREND_POINTS)
        return sampled.map {
            TrendPoint(
                date = it.record.reoilDate.takeLast(5),
                oilConsumption = it.oilConsumption,
                costPerKm = it.costPerKm,
                actualAmount = it.record.actualAmount,
                lowConfidence = it.shortInterval,
            )
        }
    }

    /** Fill the field with a number: integers without ".0", decimals keep their value */
    private fun Double.editText(): String =
        if (isFinite() && this % 1.0 == 0.0) toLong().toString() else toString()
}
