package com.llpop.koil.ui.screen.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import com.llpop.koil.R
import com.llpop.koil.data.local.RecordStore
import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.location.LocationHelper
import com.llpop.koil.data.oil.OilPriceDateUtil
import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.data.oil.PriceDbOutcome
import com.llpop.koil.data.oil.decodePriceDbOutcome
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.util.AppClock
import com.llpop.koil.util.ExportHelper
import com.llpop.koil.util.TimeFormats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter

data class SettingsUiState(
    val themeMode: AppSettings.ThemeMode = AppSettings.ThemeMode.SYSTEM,
    val language: AppSettings.Language = AppSettings.Language.SYSTEM,
    val defaultProvince: String = "广东",
    val defaultOilGrade: String = "92",
    val tankCapacity: Float = AppSettings.DEFAULT_TANK_CAPACITY,
    val keepLastGrade: Boolean = false,
    val abnormalThreshold: Double = AppSettings.DEFAULT_ABNORMAL_THRESHOLD,
    val priceAlert: Boolean = false,
    // 首页「本月油费 / 上月油费」双栏显隐（设置页「消息推送」组）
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
    // 导航栏（悬浮导航体系）
    val floatingBottomBarStyle: String = AppSettings.DEFAULT_FLOATING_BAR_STYLE,
    val pagerGestureMode: String = "cross_axis",
    // 外观
    val blurEnabled: Boolean = true,
    // 系统交互
    val predictiveBack: Boolean = true,
    val swipeDismissEnabled: Boolean = true,
    // 设置异步加载完成标志（DataStore 首值到达前不渲染开关，杜绝"关→开"闪烁）
    val loaded: Boolean = false,
)

/** CSV 导入预览（四分组） */
data class ImportPreview(
    val valid: List<ParsedRecord> = emptyList(),
    val duplicates: List<ParsedRecord> = emptyList(),
    val mileageConflicts: List<ParsedRecord> = emptyList(),
    val errors: List<ParsedRecord> = emptyList(),
)

/** 本地化导出/结果通知：key 对应 strings.xml，args 为占位符参数（UI 层 stringResource 翻译） */
data class ExportNotice(
    val key: String? = null,
    val args: List<Any> = emptyList(),
)

/** 解析后的单条记录（错误/冲突以 key 表示，由 UI 层翻译） */
data class ParsedRecord(
    val date: String = "",
    val mileage: Double = 0.0,
    val oilAmount: Double = 0.0,
    val actualAmount: Double = 0.0,
    val payableAmount: Double = 0.0,
    val oilGrade: String? = null,
    val oilPrice: Double? = null,
    val province: String? = null,
    /** 满箱标记：旧 CSV 无该列按 true（历史口径=全部视为加满） */
    val isFullTank: Boolean = true,
    val errorKey: String? = null,
    val conflictKey: String? = null,
    val conflictArg: Int = 0,
)

/**
 * 待预览的 CSV 文件 Uri（进程级）。
 * 系统文件选择器返回时 Activity 可能被重建，ViewModel 也随之重建，
 * 解析结果（仅内存态）会丢；把 Uri 留在这里，重建后可按它重新解析，
 * 预览弹窗与列表就不会凭空消失。进程结束即失效，不落盘、不持久化用户文件引用。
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
    // 类型为 Application。ViewModel 比 Activity 长寿，持有 Activity Context 会泄漏；
    // 这里本来拿到的就是 application（Koin androidContext），只是声明成 Context 让 lint 无从判断。
    private val context: Application,
) : ViewModel() {

    /**
     * 同步流水（二级页「最近同步」）直接盯 DataStore，不再只当 [PriceDbStatus] 的一个字段。
     *
     * 之前它只在 [loadPriceDbHeavy] 里随快照读一次：检测跑完、流水也写进去了，但那次重读
     * 常被正在跑的一轮挡住，或本次没有新增行、行数 flow 不发射 —— 界面就永远停在
     * 「暫無同步記錄」。independent 订阅后，DataStore 写一次就上屏一次。
     *
     * 字段必须声明在 init 之前：DataStore 的 data 流首次收集可能同步吐值，
     * 声明晚于 init 会读到未初始化字段直接闪退（上一版正是这么崩的）。
     */
    private val _syncHistory = MutableStateFlow<List<SyncLogEntry>>(emptyList())
    val syncHistory: StateFlow<List<SyncLogEntry>> = _syncHistory.asStateFlow()

    init {
        // 库行数变化（后台补全国/立即更新写库）时自动刷新缺口统计，
        // 解决"重装后自动补灌完成但设置页缺口停留旧快照"的问题；
        // loadPriceDbStatus 只读不写库，无循环风险
        viewModelScope.launch {
            priceDao.observeCount()
                .distinctUntilChanged()
                .collect { loadPriceDbStatus() }
        }
        // 流水独立订阅：只写 _syncHistory（已在 init 之前初始化），不碰 _priceDbStatus，
        // 也就不会再出现上面那个初始化顺序问题
        viewModelScope.launch {
            settings.priceDbHistory.collect { raw -> _syncHistory.value = parseSyncHistory(raw) }
        }
    }

    private val _exportMessage = MutableStateFlow(ExportNotice())
    val exportMessage: StateFlow<ExportNotice> = _exportMessage.asStateFlow()



    // ===== 油价库状态 =====
    data class PriceDbStatus(
        val latestDate: String = "",
        val total: Int = 0,
        val provinceCount: Int = 0,
        val gradeCount: Int = 0,
        val adjustmentCount: Int = 0,
        /** 库内收录的调价期数（去重生效日数），与 [earliestDate] 同源 */
        val collectedPeriods: Int = 0,
        /** 库内最早生效日（yyyy-MM-dd）；空串 = 库为空。设置卡主块副标题「起始至今」用 */
        val earliestDate: String = "",
        /**
         * 设置卡主块的「年度口径」全部围绕 [mainYear] 这一年算，而不是固定日历上的今年：
         * 跨年后第一轮调价还没落库时，取数仍是上一年，避免主块显示成「0/0 期」像是数据坏了。
         */
        val mainYear: String = "",
        /** [mainYear] 年内实际收到价格的期数（去重生效日数） */
        val mainPeriods: Int = 0,
        /**
         * [mainYear] 年的**全年**窗口总数（含尚未到来的窗口），作为主块比例的**分母**。
         * 用全年而不是「已发生」：分母一年内固定，比例随收录推进本身就是进度；
         * 用「已发生」会让分母每天变长、比例长期卡在满格或差一两个，几乎不带信息。
         * 0 = 窗口日历里没有该年数据（跨年后旧年日历已作废），此时主块只显示「已收 N 期」。
         */
        val mainWindowTotal: Int = 0,
        /** [mainYear] 年内已收录期数覆盖的首 / 末月份（yyyy-MM），空串 = 该年无数据 */
        val mainFirstMonth: String = "",
        val mainLastMonth: String = "",
        /**
         * 宫格主块（[mainYear] 那一年）的年度涨跌汇总，点宫格弹出的居中弹窗用。
         * 口径严格照「調價詳情」页：默认省 + 92#，同一个纯函数 [computePriceAdjustItems]，
         * 因此弹窗里的净涨跌 / 上调 / 下调 / 搁浅次数与详情页逐位相同，不另立一套统计。
         */
        val mainYearRise: Double = 0.0,
        val mainYearFall: Double = 0.0,
        val mainYearUpCount: Int = 0,
        val mainYearDownCount: Int = 0,
        val mainYearStrandedCount: Int = 0,
        /** 卡面 92 / 95 当前生效价（已格式化为「8.04」）与相对上一期涨跌额（元/升，null = 不显示） */
        val quote92Price: String? = null,
        val quote92Delta: Double? = null,
        val quote95Price: String? = null,
        val quote95Delta: Double? = null,
        /** 最近几条同步流水（最新在前），「诊断与同步」页用 */
        val syncHistory: List<SyncLogEntry> = emptyList(),
        /** 原油源（EIA）是否已配置且启用——诊断页「来源」第三行用 */
        val eiaConfigured: Boolean = false,
        // 真实状态字段（对齐 Web OilPriceDbStatusResponse）
        val initialized: Boolean = false,
        val lastPriceChangeDate: String? = null,
        val lastWindowChecked: String? = null,
        val versionDate: String? = null,
        val lastCheckedAt: Long = 0,
        val lastUpdatedAt: String? = null,
        val initializedAt: Long = 0,
        val autoUpdateEnabled: Boolean = false,
        val checkIntervalHours: Int = 8,
        /** 上次核对结论（结构化）；读不懂或从未检测过为 null */
        val lastOutcome: PriceDbOutcome? = null,
        val isStranded: Boolean = false,
        // 调价窗口（方案 B：10 个工作日推算）
        val adjustWindowDate: String? = null,       // 最近调价窗口日（从最近实际调价日推 10 工作日）
        // 该窗口的生效日 = 窗口日 + 1（窗口「24 时」生效，与库内 effectiveDate 同口径）。
        // 只在这里推算一次：UI 展示与查库都取它，避免两处各算一遍、将来改规则漏一处。
        val adjustWindowEffectiveDate: String? = null,
        val nextAdjustWindowDate: String? = null,   // 下一个调价窗口日
        val windowStranded: Boolean = false,        // 最近窗口搁浅（发改委确认维持，库内有该窗口记录且 isStranded=true）
        val windowRecordMissing: Boolean = false,   // 库内根本没有该窗口记录（待补灌/待核验）——与搁浅严格区分
        val adjustWindowPrice: String? = null,      // 最近窗口有调价时的价格文本（元/升）
        val strandedKeptDate: String? = null,       // 搁浅时维持的上一条调价生效日（如 09-25）
        val strandedKeptPrice: String? = null,      // 搁浅时维持的价格（元/升）
        // 本次窗口相对上一期调价记录的涨跌额（元/升，正=涨）。
        // 与 adjustWindowPrice 同口径（默认省 + 92 号）；搁浅或无上期记录时为 null，UI 不显示。
        val adjustWindowDelta: Double? = null,
        val incompleteProvinceCount: Int = 0,       // 窗口日覆盖不足的省份数（完整性提示）
        // 补灌可观测状态——区分"正在补灌 N/31"与"已放弃，需手动重试"
        val seedState: OilPriceDbSyncer.SeedState = OilPriceDbSyncer.SeedState.IDLE,
        val seedDone: Int = 0,
        val seedTotal: Int = 0,
        val seedFailedCount: Int = 0,               // 本轮补灌失败省数（弱网首装"看似补完"的缺口）
        val versionLabel: String = "V——",           // 版本号（V+最新调价窗口日，不受搁浅影响）
        // 多源一致性（最近一次同步来源快照，如 "锚点:xxapi · 今日价:xxapi"）
        val lastSyncSources: String = "",
        // 首帧门控：lightLoaded = 轻字段（行数 / 最新日 / 窗口 / 版本号 / 上次检查）已落地；
        // statsLoaded = 重字段（省份油号覆盖度、窗口价与涨跌额、来源快照）也已补齐。
        // 设置页只在 statsLoaded 为真时才渲染这张卡，避免"先画空壳（V—— / 0 条）再逐项补数据"的闪烁。
        val lightLoaded: Boolean = false,
        val statsLoaded: Boolean = false,
    )
    private val _priceDbStatus = MutableStateFlow(PriceDbStatus())
    val priceDbStatus: StateFlow<PriceDbStatus> = _priceDbStatus.asStateFlow()

    /** 一条同步流水（诊断页「最近同步」）。outcome 为 null = 存量脏数据，按「无变化」兜底渲染 */
    /**
     * 一条同步流水。[source] 是这一轮「今日价」实际命中的上游代号（xxapi / ruseo / youjia），
     * 老记录只存了 ts+o，没有这个字段，读出来是 null，界面退回「數據源」这个泛称。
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
                    // 兼容旧版写坏的存量：那时 put(String) 把整条记录当字符串塞进数组，
                    // optJSONObject 直接拿 null。字符串元素再试解析一次，让老记录也能显示出来。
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

    // EIA API Key（原油估算主源配置，默认内置；用户可改，留空即禁用 EIA 估算）
    private val _eiaApiKey = MutableStateFlow("")
    val eiaApiKey: StateFlow<String> = _eiaApiKey.asStateFlow()

    // EIA 原油估算源启用开关（开=用 EIA；关=直接用腾讯，输入框显示供修改）
    private val _eiaEnabled = MutableStateFlow(true)
    val eiaEnabled: StateFlow<Boolean> = _eiaEnabled.asStateFlow()

    // EIA 配置加载完成标志（首值到达前不渲染 EIA 开关，杜绝"开→关/关→开"闪烁）
    private val _eiaLoaded = MutableStateFlow(false)
    val eiaLoaded: StateFlow<Boolean> = _eiaLoaded.asStateFlow()

    private val _importPreview = MutableStateFlow<ImportPreview?>(null)
    val importPreview: StateFlow<ImportPreview?> = _importPreview.asStateFlow()

    /** 读取 EIA 配置初始值（Key + 启用开关，默认内置 Key / 默认开） */
    fun loadEiaApiKey() {
        viewModelScope.launch {
            _eiaApiKey.value = settings.eiaApiKey.first()
            _eiaEnabled.value = settings.eiaEnabled.first()
            _eiaLoaded.value = true
        }
    }

    /** 保存 EIA API Key（留空 = 禁用 EIA 估算，仅腾讯降级） */
    fun setEiaApiKey(key: String) {
        _eiaApiKey.value = key
        viewModelScope.launch { settings.setEiaApiKey(key) }
    }

    /** 切换 EIA 原油估算源启用状态（开=EIA，关=腾讯） */
    fun setEiaEnabled(enabled: Boolean) {
        _eiaEnabled.value = enabled
        viewModelScope.launch { settings.setEiaEnabled(enabled) }
    }

    /**
     * 状态刷新防重入：补灌期间页面每 3 秒触发一次，单次查询若超过间隔会堆叠并发、进一步压 DB。
     * 上一轮没跑完就直接跳过本轮（下一轮会补上）。
     */
    private val statusLoadInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * 刷新被挡下时的"补跑"标记。
     * 原来 [loadPriceDbStatus] 撞到 [statusLoadInFlight] 就直接 return，把这次刷新丢掉：
     * 检测写库会先触发一次行数变化刷新（此时还在跑），检测结束后 finally 的那次刷新正好被这次
     * 顶掉 → 界面停在检测前的快照（典型症状：点了立即更新/重新校驗，同步流水还是空的）。
     */
    private val statusReloadPending = java.util.concurrent.atomic.AtomicBoolean(false)

    /** 状态刷新的连续失败次数：用于区分"冷启动 DB 未就绪"这类瞬态失败和真失败（见 loadPriceDbStatus）。 */
    private var statusFailCount = 0

    /**
     * 打开设置页时做一次的假生效日维护扫描（进程内一次）。
     *
     * 与状态刷新彻底解耦。此前它和状态刷新共用 [statusLoadInFlight]：谁先抢到谁跑、后到的直接
     * return，于是"打开设置页扫一次"的维护经常被整次跳过，同时又让首帧统计排在一次全表扫描之后。
     * 现在：独立开关、不进首帧路径——先等轻字段落地再动库，不与首轮 COUNT 抢 SQLite；
     * 真删了行时 Room 会让 observeCount() 重新发射，状态刷新由那条 flow 自然带出，这里不回调。
     */
    private val maintenanceStarted = java.util.concurrent.atomic.AtomicBoolean(false)

    fun runPriceDbMaintenanceOnce() {
        if (!maintenanceStarted.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                // 冷启动时 DB 文件可能连打开都还没完成：等首帧真实值落地再扫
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
     * 刷新油价库状态：先出轻字段（[loadPriceDbLight]），重字段（[loadPriceDbHeavy]）随后补齐。
     * 设置页只在 [PriceDbStatus.statsLoaded] 为真时才渲染这张卡，所以外面看不到"先画空壳再补数据"。
     */
    fun loadPriceDbStatus() {
        if (!statusLoadInFlight.compareAndSet(false, true)) {
            // 已经有一次刷新在跑：记下来，等它收尾后立刻补跑一次，别吞掉这次请求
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
                // 卡片整组挂在 statsLoaded 上，异常时不能立刻放门控——那会把
                // 「V—— / 0 条 / 全省未覆盖」的默认值当成结果画出来，正是本次要消除的空壳。
                // 冷启动 DB 未就绪属于瞬态：先保持闭门、短暂重试；连续失败才退化显示，
                // 保证极端情况下这张卡不会永久消失。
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
                // 无论成功/取消/异常都释放，否则一次异常会让状态永久不再刷新
                statusLoadInFlight.set(false)
                // 期间有被挡下的刷新请求 → 补跑一次（只补一次，不会自激）
                if (statusReloadPending.compareAndSet(true, false)) loadPriceDbStatus()
            }
        }
    }

    /** 轻字段快照：一次 COUNT、一次 MAX、几个 DataStore first()，冷启动首帧即可落地。 */
    private data class PriceDbLight(
        val total: Int,
        val latest: String,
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
     * 轻量阶段：只碰"行数 / 最新生效日 / 调价窗口日历 / 版本号"这几项。
     * 修复前这些值要等 31 省逐个 COUNT + 每窗口一次查库 + 全表维护扫描跑完才一起赋值，
     * 打开设置页时会先看到一段 V—— / 0 条的空壳。
     */
    private suspend fun loadPriceDbLight(): PriceDbLight {
        val total = priceDao.count()
        val latest = priceDao.maxDate() ?: ""
        val windowDates = settings.priceDbAdjustDates.first()
            .split(",").map { it.trim() }.filter { it.isNotBlank() }
        val todayStr = AppClock.today().format(DateTimeFormatter.ISO_LOCAL_DATE)
        val lastCheckTs = settings.priceDbLastCheckAt.first()
        val lastWindowChecked = settings.priceDbLastWindowChecked.first()

        // 对齐 Web getStatus：versionDate/isStranded 判定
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

        // 调价窗口（接口官方调价日历滚动存档）：W1=上次接口预告的 next（已过窗口），W2=当前接口预告
        // 日期规范化：兼容接口返回的 "2026-10-29" / "2026/10/29" / "10月29日" 等多种格式
        val prevWindow = OilPriceDateUtil.normalize(settings.priceDbPrevNextAdjustment.first())
        val nextWindow = OilPriceDateUtil.normalize(settings.priceDbNextAdjustment.first())
        var adjustWindowDate: String? = prevWindow
        var nextAdjustWindowDate: String? = nextWindow
        // 接口 next 过期/缺失时优先权威窗口日历（含节假日推算）取 ≥今天 第一个窗口；
        // 接口与日历都可用时取更早的窗口；权威日历为空才回退 +14 天顺延（极端兜底）。
        val todayDate = runCatching { LocalDate.parse(todayStr) }.getOrNull()
        val nextDate = nextAdjustWindowDate?.let {
            runCatching { LocalDate.parse(it, DateTimeFormatter.ofPattern("yyyy-MM-dd")) }.getOrNull()
        }
        val calendarNext = windowDates.firstOrNull { todayDate != null && it >= todayStr }
        if (nextDate == null || (todayDate != null && nextDate.isBefore(todayDate))) {
            nextAdjustWindowDate = calendarNext
                ?: nextDate?.plusDays(14)?.toString()
        } else if (calendarNext != null &&
            // 不用再判 nextDate != null：能进 else-if 说明首条件 nextDate == null 为 false，
            // 加回来编译器会报 Condition is always 'true'
            runCatching { LocalDate.parse(calendarNext) }.getOrNull()?.isBefore(nextDate) == true
        ) {
            nextAdjustWindowDate = calendarNext
        }
        // W1（最近已过调价窗口）优先级：① 接口 prev 存档（滚动窗口链）→ ②
        // 权威日历最后一个 <今天（含搁浅窗口日，不用 next − 14 天推算，节假日不错位）→
        // ③ next − 14 天推算（首次同步 prev 未形成时，10-29 → 10-15，真实窗口）→ ④ 最后兜底 lastWindowChecked
        //（仅当接口无任何窗口信息时；注意核对当天可能不是调价窗口日，故不能作为首选）
        if (adjustWindowDate == null) {
            adjustWindowDate = windowDates.filter { it < todayStr }.lastOrNull()
                ?: runCatching {
                    LocalDate.parse(nextAdjustWindowDate ?: "", DateTimeFormatter.ofPattern("yyyy-MM-dd"))
                }.getOrNull()?.minusDays(14)?.toString()
                ?: OilPriceDateUtil.normalize(lastWindowChecked)
        }
        // 生效日只算一次：UI 展示（「11-13 起生效」）与查库（w1Eff）共用同一口径
        val adjustWindowEffectiveDate: String? = adjustWindowDate?.let {
            runCatching { LocalDate.parse(it).plusDays(1).toString() }.getOrNull()
        }
        // 版本号：V + 最新调价窗口日（不受搁浅影响）；无存档显示 V——
        val versionLabel = adjustWindowDate?.replace("-", "")?.let { "V$it" } ?: "V——"

        _priceDbStatus.update {
            it.copy(
                lightLoaded = true,
                total = total,
                latestDate = latest,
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

    /** 重字段阶段：覆盖度 / 窗口价与涨跌额 / 来源快照，补齐后一次性发布（statsLoaded 门控渲染）。 */
    private suspend fun loadPriceDbHeavy(light: PriceDbLight) {
        // SQL 聚合统计（避免全表 getAll 内存统计在大数据量时卡顿）
        val provinceCount = priceDao.countProvinces()
        val gradeCount = priceDao.countGrades()
        // 一次取全库去重生效日：既给"调价次数"兜底用，也给"窗口是否已调价"判定用，
        // 取代原先「每个窗口一次 getByDate」的 N 次查询
        val presentDates = priceDao.distinctEffectiveDates()
        val presentDateSet = presentDates.toHashSet()
        // 收录期数 + 最早生效日：同源于库内去重生效日，供设置卡主块「收录调价 N 期 · 起始至今」用。
        // 不复用 adjustmentCount——那是「今年已发生的权威窗口数」，与起始日期不同口径，
        // 拿它配一个跨年起始日会自相矛盾（如「23 期 · 2024-03 至今」）。
        val collectedPeriods = presentDates.size
        val earliestDate = presentDates.minOrNull() ?: ""
        // —— 设置卡主块的年度口径 ——
        // 年份跟着数据走：取库内最新生效日所属的年份。跨年但新年还没有第一轮调价时，
        // 这里仍然是上一年，主块继续显示上一年完整年度，而不是空成「0/0 期」。
        // 库为空才回退到日历上的今天所属年份（此时主块本身就是空态）。
        val mainYear = presentDates.maxOrNull()?.take(4) ?: light.todayStr.take(4)
        val mainYearDates = presentDates.filter { it.startsWith(mainYear) }
        val mainPeriods = mainYearDates.size
        // 分母：该年**全年**窗口总数（含未来窗口），不是「已发生」——理由见 PriceDbStatus.mainWindowTotal。
        // 跨年后旧年日历已作废，取不到就退化为 0，主块只报「已收 N 期」不硬凑比例。
        val mainWindowTotal = light.windowDates.count { it.startsWith(mainYear) }
        val mainFirstMonth = mainYearDates.minOrNull()?.take(7) ?: ""
        val mainLastMonth = mainYearDates.maxOrNull()?.take(7) ?: ""
        // 调价次数：优先取"权威调价窗口日历"中今年已发生的窗口日数（含搁浅窗口），
        // 窗口日历为空时才回退库内去重生效日期数
        //（DISTINCT effectiveDate 会被降级假生效日污染，不可作为调价次数口径）
        // 窗口日 24 点前不算已发生 → 严格 < today（今天窗口日不计入，避免"29 号当天调价 21 次"）
        val adjustmentCount = if (light.windowDates.isNotEmpty()) {
            light.windowDates.count { it < light.todayStr }
        } else {
            presentDates.size
        }

        // 完整性缺口：阈值 = "已调价窗口数"（排除搁浅窗口——搁浅不写记录，
        // 计入会让所有省都差几个而误报），再容忍 2 个窗口的数据拉取缺口（各省数据源偶发缺窗口）
        // 窗口是否调价过：窗口日 +1 在库内有记录（生效日 = 窗口日 + 1 天）
        // 缺口阈值同样用严格 < today（今天窗口日不计入）
        val adjustedWindowCount = light.windowDates.count { w ->
            val eff = runCatching { LocalDate.parse(w).plusDays(1).toString() }.getOrNull()
            w < light.todayStr && eff != null && eff in presentDateSet
        }
        // 覆盖度：一次 GROUP BY 聚合拿全部省份的日期覆盖数，取代原先 31 省逐个 COUNT。
        // 日历未就绪时不能恒返回 0 —— "首装/弱网卡在取日历"恰恰是最需要提示的场景，
        // 此时阈值退化为 1，即「一条记录都没有的省份」：不依赖窗口日历也能看出全国没铺开。
        val provinceCoverage = runCatching { priceDao.provinceDateCounts() }
            .getOrDefault(emptyList())
            .associate { it.province to it.dateCount }
        // 日历就绪 → 阈值 = 已调价窗口数 − 2（容忍数据源偶发缺窗口），至少为 1；
        // 日历未就绪 → 阈值 1，即"零记录才算缺口"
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

        // 调价窗口：轻阶段已按接口存档 + 权威日历互相校正算好，这里直接取用，
        // 不再重复读 DataStore、也不再把同一次推演算两遍。
        val adjustWindowDate = light.adjustWindowDate
        val nextAdjustWindowDate = light.nextAdjustWindowDate
        var windowStranded = false
        var windowRecordMissing = false
        var adjustWindowPrice: String? = null
        var adjustWindowDelta: Double? = null
        var strandedKeptDate: String? = null
        var strandedKeptPrice: String? = null
        // 生效日只算一次：UI 展示（「11-13 起生效」）与查库（w1Eff）共用同一口径
        val adjustWindowEffectiveDate: String? = light.adjustWindowEffectiveDate
        // 默认省：窗口判定与卡面价格区共用（不同省份/油号价格各不相同，
        // 不能用"任意省任一油号"的记录，否则会显示其他省的价格，如 8.57 vs 广东 8.63）。
        val home = settings.defaultProvince.first().takeIf { it in OilPriceDbSyncer.PROVINCES } ?: "广东"
        if (adjustWindowDate != null) {
            // W1 窗口调价判定（跟随 App 默认省 + 92号汽油）。
            // 库内记录生效日 = 窗口日 + 1（窗口 24 时生效），故查「窗口日+1」。
            val w1Eff = adjustWindowEffectiveDate ?: adjustWindowDate
            val w1Row = priceDao.getPrice(home, "92号汽油", w1Eff)
            when {
                w1Row != null && !w1Row.isStranded -> {
                    windowStranded = false
                    adjustWindowPrice = NumberFormat.measure(w1Row.price)
                    // 涨跌额：同省同油号「本期生效日之前」最近一条非搁浅记录，相减即得
                    val prev = runCatching {
                        priceDao.getLatestNonStranded(
                            home, "92号汽油",
                            LocalDate.parse(w1Eff).minusDays(1).toString(),
                        )
                    }.getOrNull()
                    if (prev != null) adjustWindowDelta = w1Row.price - prev.price
                }
                // 真搁浅：该窗口有记录且标了 isStranded，才允许说"搁浅·维持"。
                w1Row != null -> {
                    windowStranded = true
                    // 维持「默认省 92# 上一条调价记录」的价格（如 10-15 窗口维持 09-25 的 ¥8.63），
                    // 而非生效日 10-16（显示生效日会导致歧义）。
                    val kept = priceDao.getLatestNonStranded(home, "92号汽油", w1Eff)
                    if (kept != null) {
                        strandedKeptDate = kept.effectiveDate.takeLast(5)
                        strandedKeptPrice = NumberFormat.measure(kept.price)
                    }
                }
                // 缺数据：该窗口一行都没有（未补灌/被清理/刚切默认省）。与搁浅走同一分支的话，
                // 会向用户断言"发改委确认维持"，并拿上一窗口价格进一步强化错误结论。
                else -> {
                    windowRecordMissing = true
                }
            }
        }

        // 版本号已在轻阶段算好，这里不再重复推演

        // —— 卡面价格区（92 / 95 双档）——
        // 口径是「当前生效价」：本窗口确实调价 → 用该窗口价并给出涨跌；
        // 本窗口搁浅 → 用维持的上一条价（不显示涨跌，搁浅没有"涨跌"可言）；
        // 库里没有本窗口记录 → 退到最近一条价（缺数据由状态线单独提示）。
        val quoteEff = adjustWindowEffectiveDate ?: adjustWindowDate
        val quote92 = resolveGradeQuote(home, "92号汽油", quoteEff)
        val quote95 = resolveGradeQuote(home, "95号汽油", quoteEff)

        // —— 宫格主块的年度涨跌（点宫格弹窗用）——
        // 直接复用「調價詳情」页那条纯函数路径，而不是另写一遍 sum：
        // 详情页是「默认省 + 单个油号 + 年份」筛选后统计，弹窗是同一个口径（默认省 92#，
        // 年份取主块的 mainYear）。两处共用 computePriceAdjustItems，数字不会各算各的。
        // 取库失败（冷启动表未就绪）时退化成 0，弹窗仍能开，只是显示全零。
        var mainYearRise = 0.0
        var mainYearFall = 0.0
        var mainYearUpCount = 0
        var mainYearDownCount = 0
        var mainYearStrandedCount = 0
        runCatching {
            val rows = priceDao.getByProvinceGrade(home, "92号汽油")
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
            quote92Price = quote92.price,
            quote92Delta = quote92.delta,
            quote95Price = quote95.price,
            quote95Delta = quote95.delta,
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
            // 门控标记：轻字段在 light 阶段已落地，重字段到这一步才算齐全
            lightLoaded = true,
            statsLoaded = true,
        )
    }

    /** 卡面单价：当前生效价 + 相对上一条非搁浅记录的涨跌额（元/升） */
    private data class GradeQuote(val price: String?, val delta: Double?)

    /**
     * 取某个油号的「当前生效价」：
     * 1) 本窗口有调价记录（非搁浅）→ 该价，并与上一条非搁浅记录相减得出涨跌；
     * 2) 本窗口是搁浅记录 → 取维持的上一条价（搁浅没有涨跌，delta 给 null，避免编一个数）；
     * 3) 本窗口一条记录都没有 → 退到最近一条记录（缺数据由状态线单独提示，不在这里断言）。
     */
    private suspend fun resolveGradeQuote(
        home: String,
        grade: String,
        windowEffectiveDate: String?,
    ): GradeQuote {
        val eff = windowEffectiveDate?.let {
            runCatching { LocalDate.parse(it) }.getOrNull()
        } ?: return GradeQuote(null, null)
        val row = runCatching { priceDao.getPrice(home, grade, eff.toString()) }.getOrNull()
        if (row != null && !row.isStranded) {
            val prev = runCatching {
                priceDao.getLatestNonStranded(home, grade, eff.minusDays(1).toString())
            }.getOrNull()
            return GradeQuote(NumberFormat.measure(row.price), prev?.let { row.price - it.price })
        }
        val kept = runCatching {
            priceDao.getLatestNonStranded(home, grade, eff.toString())
        }.getOrNull()
        return GradeQuote(kept?.let { NumberFormat.measure(it.price) }, null)
    }

    /** 立即更新：真联网检查（force=true，绕过开关与 8h 节流） */
    fun checkPriceDbNow() {
        if (_priceDbUpdating.value) return
        _priceDbUpdating.value = true
        viewModelScope.launch {
            try {
                val result = syncer.checkAndUpdate(force = true)
                // Busy = 后台 Worker 正在跑、这次被互斥挡下。按钮自己的转圈挡不住这种并发，
                // 之前什么都不提示，用户会以为点了没反应、反复点。这是 Busy 唯一该被看见的地方。
                when {
                    result.outcome is PriceDbOutcome.Busy ->
                        _exportMessage.value = ExportNotice("pdb_busy")
                    // 手动触发的成功反馈：行 3 对正常类 outcome 折叠后，「入库 N 条」不再有出口。
                    // 用独立通知把入库条数说出来，与 pdb_busy / pdb_update_failed 并列，
                    // 避免"点了立即更新却不知道到底入库没有"。失败仍由 catch 分支提示。
                    result.success && result.newRecords > 0 ->
                        _exportMessage.value = ExportNotice("pdb_update_ok", listOf(result.newRecords))
                    // 核验成功但没有新增（当天本就无新数据）：说「无新增」而不是「入库 0 笔」，
                    // 后者读起来像失败。行 2 的「最近检查」时间戳更新本身也是反馈。
                    result.success ->
                        _exportMessage.value = ExportNotice("pdb_update_none")
                }
                // 手动「立即更新」成功后也触发调价/窗口提醒（与周期 Worker 共用同一入口）
                syncer.notifyPriceChanges(context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _exportMessage.value = ExportNotice("pdb_update_failed", listOf(e.message ?: ""))
            } finally {
                _priceDbUpdating.value = false
                loadPriceDbStatus()
            }
        }
    }

    /** 导出油价历史库为 CSV */
    fun exportOilPriceHistory() {
        viewModelScope.launch {
            // 全量油价库可达万级行：查询、拼 CSV 与写文件统一放 IO，避免导出时冻结界面
            withContext(Dispatchers.IO) {
                try {
                    val all = priceDao.getAll()
                    if (all.isEmpty()) {
                        _exportMessage.value = ExportNotice("price_db_empty")
                        return@withContext
                    }
                    val header = "省份,油号,生效日期,价格(元/升),来源"
                    val lines = mutableListOf(header)
                    for (p in all) {
                        lines.add(
                            listOf(
                                p.province,
                                p.grade,
                                p.effectiveDate,
                                NumberFormat.measure(p.price),
                                p.source ?: "内置",
                            ).joinToString(",") { csvEscape(it) }
                        )
                    }
                    val timestamp = TimeFormats.fileStamp()
                    val fileName = "KOiL-oil-price-history-$timestamp.csv"
                    // 输出到用户可浏览的公共位置（Download/KOiL/，不写入私有 files 目录）
                    val saved = ExportHelper.saveToDownloads(context, fileName, "\uFEFF" + lines.joinToString("\n"))
                    if (saved == null) {
                        _exportMessage.value = ExportNotice(
                            "export_failed", listOf(context.getString(R.string.koil_ov_save_failed))
                        )
                        return@withContext
                    }
                    _exportMessage.value = ExportNotice("price_exported", listOf(all.size, saved))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _exportMessage.value = ExportNotice("export_failed", listOf(e.message ?: ""))
                }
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
            // 阈值口径三处统一（以设置页为准）：异常油耗 0..50
            settings.setAbnormalThreshold(pct.coerceIn(0.0, 50.0))
        }

    fun setPriceAlert(on: Boolean) =
        viewModelScope.launch { settings.setPriceAlert(on) }

    fun setNotifyEnabled(on: Boolean) =
        viewModelScope.launch { settings.setNotifyEnabled(on) }

    fun setLocationEnabled(on: Boolean) =
        viewModelScope.launch { settings.setLocationEnabled(on) }

    /** 定位并写入默认省份；有权限且定位成功返回 true，无权限返回 false（调用方应请求权限） */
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
            // 阈值口径三处统一（以设置页为准）：偏差阈值 1..50（0 会让每次加油都报警，无实用语义）
            val clamped = pct.coerceIn(1.0, 50.0)
            settings.setDeviationThreshold(clamped)
        }

    // CSV / 备份 的导出导入整体搬到 SettingsCsvTransfer：这里只留调用入口
    private val transfers = SettingsCsvTransfer(
        settings = settings,
        recordDao = recordDao,
        recordStore = recordStore,
        context = context,
        scope = viewModelScope,
        exportMessage = _exportMessage,
        importPreview = _importPreview,
    )

    init {
        // Activity 重建（例如从系统文件选择器返回）后重新解析上次选中的文件，恢复导入预览。
        // 必须排在 transfers 之后：预览恢复要经过 transfers，而 transfers 的构造本身
        // 在声明处（本 init 之上）完成——挪回前面的 init 会在 transfers 未构造时空引用。
        PendingCsvImport.uri?.let { it.toUri() }?.let { transfers.previewCsv(it) }
    }

    fun clearExportMessage() { _exportMessage.value = ExportNotice() }

    fun exportCsv() = transfers.exportCsv()

    fun previewCsv(uri: Uri) = transfers.previewCsv(uri)

    fun confirmImport() = transfers.confirmImport()

    fun dismissImportPreview() = transfers.dismissImportPreview()

    fun importBackup(uri: Uri) = transfers.importBackup(uri)

    fun exportBackup() = transfers.exportBackup()

}
