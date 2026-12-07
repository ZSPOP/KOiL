package com.llpop.koil.ui.screen.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.local.entity.KOiLPriceEntity
import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.data.oil.OilPriceNetwork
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

/** 一条调价记录（含相对上一条的涨跌）；搁浅条目为展示层补全（窗口已过但价格未变） */
data class PriceAdjustItem(
    val date: String,   // yyyy-MM-dd（生效日）
    val label: String,  // MM-dd 显示
    val price: Double,
    val diff: Double?,  // 相对上一条调价；null = 库内首条
    val isUp: Boolean?, // true=上调 / false=下调 / null=首条或持平
    val isStranded: Boolean = false, // true=搁浅（窗口日已过、价格未变）
    val keptFrom: String? = null,    // 搁浅条目：维持自哪个生效日（MM-dd）
    // 列表右列需要的两个派生值，在 ViewModel 里算好（避免 UI 层逐行解析日期）
    val pctChange: Double? = null,   // 相对上一条的百分比变化，0.0195 = +1.95%；搁浅/首条为 null
    val daysSincePrev: Int? = null,  // 距上一条的日历天数；首条为 null
)

/** 油价明细页状态：省份/油号/年份选择 + 调价时间线 + 汇总统计 */
data class OilPriceDetailUiState(
    val province: String = "广东",
    val grade: String = "92号汽油",
    val year: String = AppClock.today().year.toString(),
    val years: List<String> = emptyList(),   // 库内该省油号记录存在的年份（降序），跨年后可切回看往年
    val provinces: List<String> = OilPriceDbSyncer.PROVINCES,
    // 库内 grade 以完整标签存储（"92号汽油"），查询与显示一致
    val grades: List<String> = OilPriceNetwork.GRADE_LABELS.values.toList(),
    val items: List<PriceAdjustItem> = emptyList(),   // 升序（旧→新），走势图用
    val upCount: Int = 0,           // 所选年份上调次数
    val downCount: Int = 0,         // 所选年份下调次数
    val strandedCount: Int = 0,     // 所选年份搁浅次数（窗口日历已发生但库内无生效记录）
    val riseTotal: Double = 0.0,    // 所选年份累计上调金额（元/L）
    val fallTotal: Double = 0.0,    // 所选年份累计下调金额（元/L）
    val netChange: Double = 0.0,    // 净涨跌 = 累计上调 − 累计下调
    val latestPrice: Double? = null,
    val latestDate: String? = null,
)

/** 明细页参数（省份 + 油号 + 年份 + 窗口日历） */
data class OilPriceDetailParams(
    val province: String,
    val grade: String,
    val year: String,
    val dates: String,
)

class OilPriceDetailViewModel(
    private val priceDao: KOiLPriceDao,
    private val settings: AppSettings,
    private val syncer: OilPriceDbSyncer,
) : ViewModel() {

    private val provinceFlow = MutableStateFlow("广东")
    private val gradeFlow = MutableStateFlow("92号汽油")
    private val yearFlow = MutableStateFlow(AppClock.today().year.toString())

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState = combine(
        provinceFlow,
        gradeFlow,
        yearFlow,
        settings.priceDbAdjustDates,
    ) { p, g, y, d -> OilPriceDetailParams(p, g, y, d) }
        .flatMapLatest { params ->
            priceDao.observeByProvinceGrade(params.province, params.grade).map { records ->
                buildUiState(params, records)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), OilPriceDetailUiState())

    // ===== 下拉刷新：手动拉一次油价库 =====
    // 明细列表本身由 DAO Flow 实时驱动，下拉刷新要做的不是「重读列表」，而是「去源站
    // 检查一次有没有新调价」——与设置页「立即更新」同一入口（force=true 绕过开关与 8h 节流）。
    private val _refreshing = MutableStateFlow(false)
    val refreshing = _refreshing.asStateFlow()

    /** 刷新结果提示：UI 层用 formatNotice 翻成本地化文案后走 Snackbar */
    private val _refreshNotice = MutableStateFlow<ExportNotice?>(null)
    val refreshNotice = _refreshNotice.asStateFlow()

    /**
     * 下拉刷新＝真联网检测（force，绕开开关与 8h 节流）。
     * @param onDone 检测结束（成功/失败/取消）后的回调：本页要顺手把设置页那份库状态
     *   （上次检查时间、来源、流水）重读一遍，否则刷完了页头仍停在旧时间。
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
                    else -> null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _refreshNotice.value = ExportNotice("pdb_update_failed", listOf(e.message ?: ""))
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
        if (grade in OilPriceNetwork.GRADE_LABELS.values) gradeFlow.value = grade
    }

    /** 切换查看年份（默认当年，跨年后可切回看往年） */
    fun selectYear(year: String) {
        yearFlow.value = year
    }

    /** 上一省份（供顶部左右箭头点击切换；边界返回 false 不动作） */
    fun selectPrevProvince() {
        val idx = OilPriceDbSyncer.PROVINCES.indexOf(provinceFlow.value)
        if (idx > 0) provinceFlow.value = OilPriceDbSyncer.PROVINCES[idx - 1]
    }

    /** 下一省份（供顶部左右箭头点击切换；边界返回 false 不动作） */
    fun selectNextProvince() {
        val idx = OilPriceDbSyncer.PROVINCES.indexOf(provinceFlow.value)
        if (idx >= 0 && idx < OilPriceDbSyncer.PROVINCES.size - 1) {
            provinceFlow.value = OilPriceDbSyncer.PROVINCES[idx + 1]
        }
    }

    // 非 suspend：函数体只有过滤/排序/聚合，没有一处挂起调用。写成 suspend 会让调用方
    // 误以为它可能切线程，实际上在哪个线程跑就在哪个线程算完。
    private fun buildUiState(
        params: OilPriceDetailParams,
        records: List<KOiLPriceEntity>,
    ): OilPriceDetailUiState {
        // 年份过滤：默认显示所选年份的记录，跨年后当年从零开始、可切回看往年
        val yearRecords = records.filter { it.effectiveDate.startsWith(params.year) }
        // 可选年份：库内该省油号记录实际存在的年份（降序）
        val years = records.map { it.effectiveDate.take(4) }.distinct().sortedDescending()
        // 涨跌/搁浅条目计算抽为纯函数 computePriceAdjustItems（无 Android 依赖，可单测），
        // O(n) 单调指针实现不变
        val agg = computePriceAdjustItems(records, yearRecords)
        val items = agg.items
        val rise = agg.rise
        val fall = agg.fall
        val upCount = agg.upCount
        val downCount = agg.downCount

        // 搁浅次数 = 所选年份库内 isStranded 记录数（搁浅入库后直接统计，无需窗口差集/判定）
        val strandedCount = yearRecords.count { it.isStranded }

        return OilPriceDetailUiState(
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
        )
    }
}

/** 涨跌统计聚合结果（items + 涨/跌累计与次数，供 UI 展示） */
internal data class PriceAdjustAggregates(
    val items: List<PriceAdjustItem>,
    val rise: Double,
    val fall: Double,
    val upCount: Int,
    val downCount: Int,
)

/**
 * 涨跌/搁浅条目计算（纯函数，无 Android 依赖，供回归单测覆盖跨年首条与同日记录语义）。
 * [records] 按生效日升序（DAO ORDER BY），[yearRecords] 升序是其子序列 →
 * 遍历时维护单调指针取「生效日 < 当前的最后一条」，整体 O(n)
 *（每行 takeWhile 重扫全表会退化成 n² 次比较，百条级即可感知卡顿）。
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
    // 上一条非搁浅记录（搁浅条目「維持 X 價格」的维持源日期）
    var lastAdjustLabel: String? = null
    var prevIdx = -1
    yearRecords.forEach { r ->
        // prev 用「全量记录」的上一条而非年过滤后的上一条——年初第一条调价
        // 相对上年末的涨跌不会丢失（prev 若取年过滤结果，i==0 时会漏计年初调价）
        var j = prevIdx + 1
        while (j < records.size && records[j].effectiveDate < r.effectiveDate) j++
        prevIdx = j - 1
        val prevRecord = records.getOrNull(prevIdx)
        val prev = prevRecord?.price
        val diff = if (prev != null) r.price - prev else null
        // 涨跌统计只算非搁浅调价（搁浅 diff=0 天然不进，显式排除更清晰）
        if (diff != null && !r.isStranded) {
            if (diff > 0.001) { rise += diff; upCount++ }
            else if (diff < -0.001) { fall += -diff; downCount++ }
        }
        if (!r.isStranded) lastAdjustLabel = r.effectiveDate.takeLast(5)
        items.add(
            PriceAdjustItem(
                date = r.effectiveDate,
                // 调价记录显示生效日；搁浅显示窗口日（= 生效日−1，与数据库卡「調整日 10-15」一致）
                label = if (r.isStranded) {
                    runCatching { LocalDate.parse(r.effectiveDate).minusDays(1).toString().takeLast(5) }
                        .getOrDefault(r.effectiveDate.takeLast(5))
                } else {
                    r.effectiveDate.takeLast(5)
                },
                price = r.price,
                // 搁浅 = 维持价（与上一窗口同价）→ 显示 0 持平；
                // 首条搁浅（1-06，库内首条）prev=null → null（无前值可比较）
                diff = if (r.isStranded) (diff?.let { 0.0 }) else diff,
                isUp = if (r.isStranded) null else diff?.let { it > 0.001 },
                isStranded = r.isStranded,
                keptFrom = if (r.isStranded) lastAdjustLabel else null,
                // 搁浅行的涨跌由「搁浅」文案表达，不叠加百分比
                pctChange = if (!r.isStranded && diff != null && prev != null && prev > 0.0) {
                    diff / prev
                } else {
                    null
                },
                // 与上一条记录的日历天数（搁浅行同样显示，即「这个价格维持了多少天」）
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
