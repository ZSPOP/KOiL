package com.llpop.koil.ui.screen

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.domain.logic.DerivedCalculator
import com.llpop.koil.domain.logic.RecordWithDerived
import com.llpop.koil.domain.logic.buildPrevRecordMap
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
 * 单月油费明细的状态。
 *
 * [records] 新→旧，与数据页原来按月分组时的顺序一致；
 * [prevMap] 含「本月第一条 → 上月最后一条」这一条跨月边界，
 * 否则每月第一张卡会退化成「首次记录」、丢掉日期链/里程区间/环比。
 */
data class MonthDetailUiState(
    val monthKey: String = "",
    val records: List<RecordWithDerived> = emptyList(),
    val prevMap: Map<Long, RecordWithDerived> = emptyMap(),
    val recentAvgMap: Map<Long, Pair<Double, Int>> = emptyMap(),
    val totalAmount: Double = 0.0,
    val totalOil: Double = 0.0,
    val totalPayable: Double = 0.0,
    /** 首帧还没算完：不画空态，避免「暂无记录」闪一下再出列表 */
    val loading: Boolean = true,
)

/**
 * 月度油费页。
 *
 * 数据来源是整表 Flow 再按 [monthKey] 切片，而不是只查该月：油耗/里程区间/环比都由
 * [DerivedCalculator] 沿「满箱锚点」整条链算出，只取单月会丢掉锚点、数字与数据页对不上。
 * 个人加油记录量级很小（千级），与数据页共用同一口径比省这一次查询更重要。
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
                // 与数据页同一处 debounce：批量导入/快速增删时只重算一次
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
            // 升序列表里同月记录一定连续，取首尾即可
            var from = -1
            var to = -1
            for (i in derived.indices) {
                if (derived[i].record.reoilDate.take(7) == monthKey) {
                    if (from < 0) from = i
                    to = i
                } else if (from >= 0) {
                    break
                }
            }
            if (from < 0) {
                return@withContext MonthDetailUiState(monthKey = monthKey, loading = false)
            }
            val slice = derived.subList(from, to + 1)
            // 本月第一条的「上一条」要落到上月最后一条，其余与数据页同一份口径
            val recordsDesc = slice.reversed()
            val prevMap = buildPrevRecordMap(
                recordsDesc = recordsDesc,
                previousBeforeFirst = if (from > 0) derived[from - 1] else null,
            )
            // 每条「含自身、往旧最多 5 条」的有效油耗均值；不足 2 条不展示（与数据页同口径）
            val recentAvgMap = HashMap<Long, Pair<Double, Int>>()
            for (i in from..to) {
                val values = ArrayList<Double>(5)
                var j = i
                while (j >= 0 && values.size < 5) {
                    derived[j].oilConsumption?.let { values.add(it) }
                    j--
                }
                if (values.size >= 2) {
                    recentAvgMap[derived[i].record.id] = values.average() to values.size
                }
            }
            MonthDetailUiState(
                monthKey = monthKey,
                records = recordsDesc,
                prevMap = prevMap,
                recentAvgMap = recentAvgMap,
                totalAmount = slice.sumOf { it.record.actualAmount },
                totalOil = slice.sumOf { it.record.oilAmount },
                totalPayable = slice.sumOf { it.record.payableAmount },
                loading = false,
            )
        }
        _uiState.value = computed
    }
}
