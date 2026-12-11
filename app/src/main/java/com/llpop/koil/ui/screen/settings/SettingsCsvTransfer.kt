package com.llpop.koil.ui.screen.settings

import android.app.Application
import android.net.Uri
import android.util.Log
import com.llpop.koil.R
import com.llpop.koil.data.local.RecordStore
import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.local.entity.KOiLPriceEntity
import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.oil.OilPriceNetwork
import com.llpop.koil.data.oil.Provinces
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.data.sync.BackupCodec
import com.llpop.koil.domain.logic.ConsumptionStatus
import com.llpop.koil.domain.logic.DerivedCalculator
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.domain.logic.RecordValidator
import com.llpop.koil.domain.logic.inChronologicalOrder
import com.llpop.koil.util.ExportHelper
import com.llpop.koil.util.TimeFormats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.time.LocalDate
import java.util.LinkedHashMap
import java.util.Locale
import java.util.TreeSet

/**
 * 设置页的 CSV / 备份 导出与导入。
 *
 * 原先这一整块（约 480 行）住在 [SettingsViewModel] 里，与主题、油价库、通知、定位等
 * 互不相干的职责挤在一个 1386 行的类里。这里只做**搬家**：逻辑、线程切换、消息键、
 * 校验口径一字未改，只把两个状态流与协程作用域改为从构造注入。
 *
 * 依赖只有四件事：记录表（读/写）、设置（阈值与备份设置块）、应用 Context（ContentResolver
 * 与资源）、以及回写 [ExportNotice] / [ImportPreview] 的通道。
 */
internal class SettingsCsvTransfer(
    private val settings: AppSettings,
    private val recordDao: KOiLRecordDao,
    /** 油价库：并入「完整备份」，恢复时按主键 REPLACE 写回。 */
    private val priceDao: KOiLPriceDao,
    private val recordStore: RecordStore,
    private val context: Application,
    private val scope: CoroutineScope,
    private val exportMessage: MutableStateFlow<ExportNotice>,
    private val importPreview: MutableStateFlow<ImportPreview?>,
) {
    /**
     * 导出加油记录为 CSV（§8.7 格式，20 列），写入 Download/KOiL/ 公共目录。
     * 导出后 [exportMessage] 显示文件路径或错误信息。
     */
    fun exportCsv() {
        scope.launch {
            // 全表读 + 全量派生 + 20 列字符串拼接 + MediaStore 写盘整段放到 IO。
            // 不在 viewModelScope 默认的 Main.immediate 上跑（实测派生 2000 条 12.6ms、万条 33.8ms，
            // 手机再乘 3~5 倍，叠加写盘即明显卡顿、万条量级踩 ANR 线）。
            // MutableStateFlow.value 本身线程安全，_exportMessage 直接赋值，无需切回主线程。
            withContext(Dispatchers.IO) {
                try {
                    val records = recordDao.getRange("1970-01-01", "2999-12-31")
                        .inChronologicalOrder()
                    if (records.isEmpty()) {
                        exportMessage.value = ExportNotice("no_records")
                        return@withContext
                    }

                    val header = CSV_RECORD_HEADER

                    val lines = mutableListOf(header)
                    // 与总览共用 DerivedCalculator，导出真实油耗状态（不写死"正常"），里程保留小数
                    val abnormalPct = settings.abnormalThreshold.first()
                    val derived = DerivedCalculator.compute(records, abnormalPct)
                    for ((index, d) in derived.withIndex()) {
                        val r = d.record
                        val prev = derived.getOrNull(index - 1)?.record
                        val distance = d.distance
                        val unitPayable = d.unitPricePayable?.let { NumberFormat.measure(it) } ?: "-"
                        val unitActual = d.unitPriceActual?.let { NumberFormat.measure(it) } ?: "-"
                        val consumption = d.oilConsumption?.let { NumberFormat.measure(it) } ?: "-"
                        val costPerKm = d.costPerKm?.let { NumberFormat.money(it) } ?: "-"
                        // 里程保留原始小数（原 %.0f 会把 89050.5 截成 89050，导入回环失真）
                        val mileageStr = r.mileage.fmtMileage()
                        val prevMileageStr = prev?.mileage?.fmtMileage() ?: "-"
                        val distanceStr = distance?.fmtMileage() ?: "-"
                        // 油耗状态（满箱区间口径，与总览页一致）：
                        // 首条(无上一条)→-；回拨/异常段→异常；短途闭合区间→短途参考；
                        // 未满且后续已有满箱→已并入那天的段结算；未满且仍在等→待结算；无锚点→无基准；
                        // 否则按阈值判定 正常/偏高/偏低
                        val status = when {
                            distance == null -> "-"
                            d.distanceAnomaly && d.oilConsumption == null -> "异常"
                            d.oilConsumption != null && d.shortInterval -> "短途参考"
                            d.oilConsumption != null && d.consumptionStatus == ConsumptionStatus.HIGH -> "偏高"
                            d.oilConsumption != null && d.consumptionStatus == ConsumptionStatus.LOW -> "偏低"
                            d.oilConsumption != null -> "正常"
                            d.consumptionStatus == ConsumptionStatus.PENDING -> when {
                                d.settledByDate != null -> "已并入${d.settledByDate.takeLast(5)}"
                                // 加满了但区间里程为 0：不是"没加满"，别混成同一句话
                                r.isFullTank -> "同点未结算"
                                else -> "待结算"
                            }
                            d.consumptionStatus == ConsumptionStatus.NO_BASE -> "无基准"
                            else -> "-"
                        }

                        lines.add(
                            listOf(
                                r.reoilDate,
                                prev?.reoilDate ?: "-",
                                "${r.oilGrade ?: "-"}号",
                                NumberFormat.measure(r.oilAmount),
                                r.oilPrice?.let { NumberFormat.measure(it) } ?: "-",
                                NumberFormat.money(r.payableAmount),
                                NumberFormat.money(r.actualAmount),
                                mileageStr,
                                prevMileageStr,
                                distanceStr,
                                prev?.let { NumberFormat.measure(it.oilAmount) } ?: "-",
                                prev?.let { NumberFormat.money(it.actualAmount) } ?: "-",
                                unitPayable,
                                unitActual,
                                d.oilDays?.toString() ?: "-",
                                consumption,
                                costPerKm,
                                status,
                                r.province ?: "-",
                                r.source ?: "-",
                                if (r.isFullTank) "是" else "否",
                            ).joinToString(",") { csvEscape(it) }
                        )
                    }

                    val timestamp = TimeFormats.fileStamp()
                    val fileName = "KOiL-records-$timestamp.csv"
                    // 输出到用户可浏览的公共位置（Download/KOiL/，不写入私有 files 目录）
                    val saved = ExportHelper.saveToDownloads(context, fileName, "\uFEFF" + lines.joinToString("\n"))
                    if (saved == null) {
                        exportMessage.value = ExportNotice("export_failed", listOf(context.getString(R.string.koil_ov_save_failed)))
                        return@withContext
                    }
                    exportMessage.value = ExportNotice("records_exported", listOf(records.size, saved))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    exportMessage.value = ExportNotice("export_failed", listOf(e.message ?: ""))
                }
            }
        }
    }


    /**
     * 预览 CSV 导入（§7.8）：解析文件，分为 valid/duplicate/mileage_conflict/errors 四组，不入库。
     * ①文件内自身重复/里程链也检测（库内 + 已接受文件行合并视图）；②TreeSet 二分（O(n log n)，避免 O(n²) 全量比较）；
     * ③复合键用 Double 精确比较（不用字符串拼接）；④解析/判定切 Dispatchers.Default，大文件不卡主线程。
     */
    fun previewCsv(uri: Uri) {
        PendingCsvImport.uri = uri.toString()
        scope.launch {
            try {
                val content = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { decodeTextSmart(it.readBytes()) }
                } ?: run {
                    PendingCsvImport.uri = null
                    exportMessage.value = ExportNotice("cannot_read")
                    return@launch
                }

                // 整文件状态机切记录：引号内的换行不切行。csvEscape 会给含 \n/\r 的字段加引号，
                // 若先 lines() 再逐行解析，一条记录会被切成两条残缺行（多出来的进 format_error）。
                val records = withContext(Dispatchers.Default) { splitCsvRecords(content) }
                if (records.size < 2) {
                    // 预览失败即清待导入 uri：否则进程重建后 SettingsViewModel.init 会再解析同一个文件
                    PendingCsvImport.uri = null
                    exportMessage.value = ExportNotice("file_empty")
                    return@launch
                }

                // 表头也走同一套字段解析（原来用 split(",")，带引号的表头会解析错误）
                val headers = records[0].map { it.trim().removeBOM() }
                val dateIdx = findColumn(headers, listOf("加油日期", "日期", "reoilDate", "date"))
                val mileageIdx = findColumn(headers, listOf("本次里程", "里程", "里程表", "mileage"))
                val oilAmountIdx = findColumn(headers, listOf("加油量", "油量", "oilAmount", "fuel"))
                val actualIdx = findColumn(headers, listOf("实付金额", "实付", "actualAmount", "actual"))
                val payableIdx = findColumn(headers, listOf("应付金额", "应付", "payableAmount", "payable"))
                val gradeIdx = findColumn(headers, listOf("油号", "油品", "oilGrade", "grade"))
                val priceIdx = findColumn(headers, listOf("油价", "单价", "oilPrice", "price"))
                val provinceIdx = findColumn(headers, listOf("省份", "省市", "province"))
                val fullTankIdx = findColumn(headers, listOf("本次加满", "加满", "isFullTank", "fullTank"))

                if (dateIdx < 0 || mileageIdx < 0 || oilAmountIdx < 0 || actualIdx < 0) {
                    // 首行带替换字符 = 解码失败：用户多半是被 Excel 存成了 ANSI(GBK)，
                    // 若只说「缺少必需列」他会一直去核对列名，永远查不到原因
                    val garbled = records[0].any { it.contains('\uFFFD') }
                    PendingCsvImport.uri = null
                    exportMessage.value = ExportNotice(
                        if (garbled) "missing_columns_encoding" else "missing_columns"
                    )
                    return@launch
                }

                // 解析 + 判定均为 CPU 密集，切后台线程（大文件不卡 UI）
                val preview = withContext(Dispatchers.Default) {
                    val existing = recordDao.getRange("1970-01-01", "2999-12-31")
                    // 合并视图有序集合：库内记录 + 已接受的文件行。compareBy(date,mileage) 后
                    // lower/higher 即"日期/里程的前一条/后一条"，contains 即同日同里程重复（Double 精确比较）
                    val tree = TreeSet<MileageKey>(compareBy({ it.date }, { it.mileage }))
                    existing.forEach { tree.add(MileageKey(it.reoilDate, it.mileage)) }

                    val errors = mutableListOf<ParsedRecord>()
                    // 第一遍：按文件原顺序解析；格式错误直接入 errors，合法行保序暂存
                    val parsed = mutableListOf<ParsedRecord>()
                    for (cols in records.drop(1)) {
                        val date = cols.getOrNull(dateIdx)?.trim()?.normalizeDate() ?: ""
                        val mileage = cols.getOrNull(mileageIdx)?.toDoubleOrNull()
                        val oilAmount = cols.getOrNull(oilAmountIdx)?.toDoubleOrNull()
                        val actual = cols.getOrNull(actualIdx)?.toDoubleOrNull()

                        val payable = cols.getOrNull(payableIdx)?.toDoubleOrNull() ?: actual

                        // 统一走 RecordValidator：NaN/Infinity、"2026-02-30" 这类伪日期、越界金额
                        // 一律判 format_error，避免脏值入库后把备份/云同步导出卡死。
                        if (date.isBlank() || !CSV_DATE_REGEX.matches(date) ||
                            mileage == null || oilAmount == null || actual == null || payable == null ||
                            !RecordValidator.isValidRecord(date, mileage, oilAmount, payable, actual)
                        ) {
                            errors.add(ParsedRecord(date = date, errorKey = "format_error"))
                            continue
                        }

                        val grade = normalizeGrade(cols.getOrNull(gradeIdx))
                        // 油价列单独校验：NaN/Infinity/非正数都不得入库（否则云备份 JSON 序列化会抛异常）
                        val price = cols.getOrNull(priceIdx)?.toDoubleOrNull()
                            ?.takeIf { it.isFinite() && it > 0 && it <= RecordValidator.MAX_MONEY }
                        val province = cols.getOrNull(provinceIdx)?.trim()?.let { RecordValidator.sanitizeText(it) }
                        // 满箱列：是/yes/true/1 → true；否/no/false/0 → false；缺列/空值 → true（旧 CSV 口径）
                        val isFullTank = parseFullTankColumn(cols.getOrNull(fullTankIdx))
                        parsed.add(
                            ParsedRecord(
                                date = date, mileage = mileage, oilAmount = oilAmount,
                                actualAmount = actual, payableAmount = payable,
                                oilGrade = grade, oilPrice = price, province = province,
                                isFullTank = isFullTank,
                            )
                        )
                    }

                    // 第二遍：按 (date,mileage) 升序，在合并视图上二分判重 + 严格递增里程链；
                    // 已接受的文件行即时入树，故文件内自身重复/冲突也能被发现
                    val verdicts = HashMap<Int, CsvVerdict>()
                    parsed.withIndex()
                        .sortedWith(compareBy({ it.value.date }, { it.value.mileage }))
                        .forEach { (idx, p) ->
                            val key = MileageKey(p.date, p.mileage)
                            val prev = tree.lower(key)
                            val next = tree.higher(key)
                            when {
                                tree.contains(key) ->
                                    verdicts[idx] = CsvVerdict(CSV_DUP)
                                prev != null && p.mileage <= prev.mileage ->
                                    verdicts[idx] = CsvVerdict(CSV_CONFLICT, "lt_prev", prev.mileage.toInt())
                                next != null && p.mileage >= next.mileage ->
                                    verdicts[idx] = CsvVerdict(CSV_CONFLICT, "gt_next", next.mileage.toInt())
                                else -> {
                                    tree.add(key)
                                    verdicts[idx] = CsvVerdict(CSV_VALID)
                                }
                            }
                        }

                    // 第三遍：按文件原顺序归类（展示顺序与文件一致）
                    val valid = mutableListOf<ParsedRecord>()
                    val duplicates = mutableListOf<ParsedRecord>()
                    val conflicts = mutableListOf<ParsedRecord>()
                    parsed.forEachIndexed { idx, p ->
                        when (val v = verdicts[idx]) {
                            null -> errors.add(p.copy(errorKey = "format_error"))
                            else -> when (v.group) {
                                CSV_VALID -> valid.add(p)
                                CSV_DUP -> duplicates.add(p.copy(errorKey = "duplicate"))
                                else -> conflicts.add(p.copy(conflictKey = v.conflictKey, conflictArg = v.conflictArg))
                            }
                        }
                    }

                    ImportPreview(
                        valid = valid, duplicates = duplicates,
                        mileageConflicts = conflicts, errors = errors,
                    )
                }

                importPreview.value = preview
                exportMessage.value = ExportNotice()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PendingCsvImport.uri = null
                exportMessage.value = ExportNotice("parse_failed", listOf(e.message ?: ""))
            }
        }
    }

    /**
     * 确认导入：将 valid 组批量写入数据库（单事务 + IGNORE，避免逐条 insert 的逐条事务开销与吞异常）。
     *
     * 失败必须兜住：批量写的前提是"整批进不进得去"，约束冲突/库异常会覆盖整批；而 scope 是
     * viewModelScope（没装 CoroutineExceptionHandler，异常会冒到默认处理器直接崩）。
     * 清理放在 finally：失败时若留着 importPreview / PendingCsvImport.uri，用户回到列表还是那份
     * 预览，容易反复点确认。口径与同文件的 exportRecords / parseCsv / restoreBackup 一致。
     */
    fun confirmImport() {
        val preview = importPreview.value ?: return
        scope.launch {
            try {
                val entities = preview.valid.map { r ->
                    KOiLRecordEntity(
                        reoilDate = r.date, mileage = r.mileage, oilAmount = r.oilAmount,
                        payableAmount = r.payableAmount, actualAmount = r.actualAmount,
                        oilPrice = r.oilPrice, oilGrade = r.oilGrade, province = r.province,
                        source = "csv_import", isFullTank = r.isFullTank,
                    )
                }
                // 单事务批量插入；IGNORE 兜底唯一索引冲突（预览后数据被改动），rowId=-1 即跳过
                val imported = if (entities.isEmpty()) 0
                else withContext(Dispatchers.Default) {
                    recordStore.insertAll(entities)
                }
                val skipped = preview.duplicates.size + preview.mileageConflicts.size + preview.errors.size
                exportMessage.value = ExportNotice("import_done", listOf(imported, skipped))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("KOiL", "csv import failed: ${e.javaClass.simpleName} ${e.message}")
                exportMessage.value = ExportNotice("import_failed", listOf(e.message ?: ""))
            } finally {
                importPreview.value = null
                PendingCsvImport.uri = null
            }
        }
    }

    fun dismissImportPreview() {
        importPreview.value = null
        PendingCsvImport.uri = null
    }

    /**
     * 从完整备份 JSON 恢复数据（§7.10 反向操作）。
     * 解析 records + settings，写入数据库和 DataStore。
     *
     * 导入的性能与校验约束：
     * ① 读文件 + JSON 解析 + 入库整段放在 IO 线程，几千条备份放 Main 线程会卡到 ANR；
     * ② 用单事务 [KOiLRecordDao.insertAllIgnore]（逐条 insert 每条一个事务，5000 条要数秒）；
     * ③ 补数值校验：负里程/负油量/非法日期/NaN 一律跳过，避免脏备份污染派生计算。
     */
    fun importBackup(uri: Uri) {
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    // 与 CSV 导入同一套编码探测：备份虽由本应用写成 UTF-8，但用户可能用编辑器
                    // 「另存为 ANSI」再传回来，按 UTF-8 硬读会得到一屏替换字符然后报"版本不支持"
                    val content = context.contentResolver.openInputStream(uri)
                        ?.use { decodeTextSmart(it.readBytes()) }
                        ?: return@runCatching BackupOutcome.Failure("cannot_read")
                    val json = org.json.JSONObject(content)
                    // 显式 version 必须是已知格式（M-05）；缺 version 的旧格式按宽松口径继续解析
                    val v = if (json.has("version")) json.optInt("version", -1) else -1
                    if (v >= 0 && !BackupCodec.isKnownBackupVersion(v)) {
                        return@runCatching BackupOutcome.Failure("restore_failed", "unsupported backup version: $v")
                    }
                    val recordsArr = json.optJSONArray("records")
                    if (recordsArr == null || recordsArr.length() == 0) {
                        return@runCatching BackupOutcome.Failure("backup_no_records")
                    }

                    val entities = ArrayList<KOiLRecordEntity>(recordsArr.length())
                    var skipped = 0
                    for (i in 0 until recordsArr.length()) {
                        val o = recordsArr.optJSONObject(i)
                        if (o == null) { skipped++; continue }
                        val date = o.optString("date")
                        val mileage = o.optDouble("mileage", Double.NaN)
                        val oilAmount = o.optDouble("oilAmount", Double.NaN)
                        val actual = o.optDouble("actualAmount", Double.NaN)
                        val payable = o.optDouble("payableAmount", actual)
                        // 与云同步恢复、CSV 导入共用同一口径（真实日期 + isFinite + 上界）
                        if (!RecordValidator.isValidRecord(date, mileage, oilAmount, payable, actual)) {
                            skipped++
                            continue
                        }
                        entities.add(
                            KOiLRecordEntity(
                                reoilDate = date,
                                mileage = mileage,
                                oilAmount = oilAmount,
                                payableAmount = payable,
                                actualAmount = actual,
                                oilPrice = if (o.isNull("oilPrice")) null
                                else o.optDouble("oilPrice", Double.NaN).takeIf { it.isFinite() && it > 0 },
                                oilGrade = if (!o.has("oilGrade") || o.isNull("oilGrade")) null
                                else o.optString("oilGrade").takeIf { it.isNotEmpty() && it != "null" }?.let { RecordValidator.sanitizeText(it) },
                                province = if (!o.has("province") || o.isNull("province")) null
                                else o.optString("province").takeIf { it.isNotEmpty() && it != "null" }?.let { RecordValidator.sanitizeText(it) },
                                source = if (!o.has("source")) "backup_restore"
                                else if (o.isNull("source")) null
                                else o.optString("source").takeIf { it.isNotEmpty() && it != "null" }?.let { RecordValidator.sanitizeText(it) },
                                // v1 手动备份无此字段：缺省 true（历史口径=全部视为加满）
                                isFullTank = if (o.has("isFullTank") && !o.isNull("isFullTank")) o.optBoolean("isFullTank", true) else true,
                            )
                        )
                    }

                    val inserted = if (entities.isEmpty()) 0
                    else recordStore.insertAll(entities)
                    // 命中唯一索引被忽略的行也算跳过（并发/重复备份）
                    skipped += entities.size - inserted

                    // 油价库：主键 (省, 油号, 生效日) 冲突就 REPLACE。旧备份没有这个数组，
                    // 或者导出时库本来就是空的，这里自然跳过（v1/v2 全部兼容）。
                    val pricesArr = json.optJSONArray("oilPrices")
                    var pricesRestored = 0
                    if (pricesArr != null && pricesArr.length() > 0) {
                        val priceEntities = ArrayList<KOiLPriceEntity>(pricesArr.length())
                        // 被挡的按原因计数：提示里只报「回来多少条」，不报「为什么少」，
                        // 真出现条数对不上时日志里得有依据，否则等于把问题藏起来。
                        val priceDropped = LinkedHashMap<String, Int>()
                        fun drop(reason: String) {
                            priceDropped[reason] = (priceDropped[reason] ?: 0) + 1
                        }
                        for (i in 0 until pricesArr.length()) {
                            val o = pricesArr.optJSONObject(i)
                            if (o == null) {
                                drop("notObject")
                                continue
                            }
                            val province = o.optString("province").takeIf { Provinces.isValid(it) }
                                .also { if (it == null) drop("province") } ?: continue
                            val grade = o.optString("grade").takeIf { isValidPriceGrade(it) }
                                .also { if (it == null) drop("grade") } ?: continue
                            val date = o.optString("effectiveDate").takeIf { isValidEffectiveDate(it) }
                                .also { if (it == null) drop("date") } ?: continue
                            val price = o.optDouble("price", Double.NaN)
                                .takeIf { isValidPriceValue(it) }
                                .also { if (it == null) drop("price") } ?: continue
                            priceEntities.add(
                                KOiLPriceEntity(
                                    province = province,
                                    grade = grade,
                                    effectiveDate = date,
                                    price = price,
                                    source = o.optString("source")
                                        .takeIf { it.isNotEmpty() && it != "null" }
                                        ?.let { RecordValidator.sanitizeText(it) },
                                    isVerified = o.optBoolean("isVerified", false),
                                    isStranded = o.optBoolean("isStranded", false),
                                )
                            )
                        }
                        if (priceDropped.isNotEmpty()) {
                            android.util.Log.w(
                                "KOiL",
                                "backup oil prices skipped: " +
                                    priceDropped.entries.joinToString { "${it.key}=${it.value}" } +
                                    " (kept=${priceEntities.size}/${pricesArr.length()})",
                            )
                        }
                        if (priceEntities.isNotEmpty()) {
                            priceDao.insertAll(priceEntities)
                            pricesRestored = priceEntities.size
                        }
                    }

                    // 恢复设置（v2 云端备份无 settings 块，此处自然跳过）
                    json.optJSONObject("settings")?.let { applyBackupSettings(it) }
                    BackupOutcome.Success(inserted, skipped, pricesRestored)
                }.getOrElse { BackupOutcome.Failure("restore_failed", it.message) }
            }
            exportMessage.value = when (outcome) {
                // 三个数一起报：油价 0 也要露出来，否则「文件里没有」与「被校验挡掉」无从区分
                is BackupOutcome.Success ->
                    ExportNotice("restore_done", listOf(outcome.imported, outcome.skipped, outcome.prices))
                is BackupOutcome.Failure -> ExportNotice(outcome.messageKey, listOf(outcome.detail ?: ""))
            }
        }
    }

    private sealed interface BackupOutcome {
        data class Success(val imported: Int, val skipped: Int, val prices: Int = 0) : BackupOutcome
        data class Failure(val messageKey: String, val detail: String? = null) : BackupOutcome
    }

    /**
     * 备份设置块回写（仅白名单键，未知键忽略；非法枚举值不改变现状）。
     * 校验逐项照旧，落盘收口为一次事务（AppSettings.applyBackupValues）——
     * 曾逐项 setXxx 产生 11 次独立 DataStore 事务，每次都让订阅设置的页面整批重算（M-08）。
     */
    private suspend fun applyBackupSettings(obj: org.json.JSONObject) {
        // 格式不坏的项照旧静默保留现状（覆盖现状比丢掉更危险），但要留痕：
        // 否则「恢复完发现主题没变」在现场只能靠猜是文件旧了还是值不合法
        val dropped = mutableListOf<String>()
        val themeMode = obj.optString("themeMode").takeIf { it.isNotEmpty() }?.let {
            runCatching { AppSettings.ThemeMode.valueOf(it) }.getOrNull()
                ?: run { dropped += "themeMode=$it"; null }
        }
        val language = obj.optString("language").takeIf { it.isNotEmpty() }?.let {
            runCatching { AppSettings.Language.valueOf(it) }.getOrNull()
                ?: run { dropped += "language=$it"; null }
        }
        val province = obj.optString("defaultProvince").takeIf { it.isNotEmpty() }?.let {
            it.takeIf { Provinces.isValid(it) } ?: run { dropped += "defaultProvince=$it"; null }
        }
        val grade = obj.optString("defaultGrade").takeIf { it.isNotEmpty() }?.let {
            it.takeIf { it in OilPriceNetwork.GRADE_LABELS } ?: run { dropped += "defaultGrade=$it"; null }
        }
        val tank = if (!obj.isNull("tankCapacity")) {
            obj.optDouble("tankCapacity", Double.NaN)
                .takeIf { it.isFinite() && it in 5.0..200.0 }
                ?.let { it.toFloat() }
                ?: run { dropped += "tankCapacity=${obj.optString("tankCapacity")}"; null }
        } else null
        val keep = if (!obj.isNull("keepLastGrade")) obj.optBoolean("keepLastGrade") else null
        // 阈值导入收口：口径以设置页为准（异常 0..50、偏差 1..50），且 UI 步进只收整数，
        // 备份可能写 20.5 这类小数——导入一律四舍五入取整（normalizeThresholdPct，可单测）。
        val abnormal = if (!obj.isNull("abnormalThreshold")) {
            normalizeThresholdPct(obj.optDouble("abnormalThreshold", Double.NaN), 0.0, 50.0)
                ?: run { dropped += "abnormalThreshold=${obj.optString("abnormalThreshold")}"; null }
        } else null
        val deviation = if (!obj.isNull("deviationThreshold")) {
            normalizeThresholdPct(obj.optDouble("deviationThreshold", Double.NaN), 1.0, 50.0)
                ?: run { dropped += "deviationThreshold=${obj.optString("deviationThreshold")}"; null }
        } else null
        val alert = if (!obj.isNull("priceAlert")) obj.optBoolean("priceAlert") else null
        val location = if (!obj.isNull("locationEnabled")) obj.optBoolean("locationEnabled") else null
        val autoUpdate = if (!obj.isNull("priceDbAutoUpdate")) obj.optBoolean("priceDbAutoUpdate") else null
        // 新补的 7 项：旧备份里没有这些键，取不到就保持现状（不落盘、不报错）
        val notify = if (!obj.isNull("notifyEnabled")) obj.optBoolean("notifyEnabled") else null
        val monthSpend = if (!obj.isNull("homeMonthSpend")) obj.optBoolean("homeMonthSpend") else null
        val blur = if (!obj.isNull("blurEnabled")) obj.optBoolean("blurEnabled") else null
        val predictive = if (!obj.isNull("predictiveBack")) obj.optBoolean("predictiveBack") else null
        val swipeDismiss = if (!obj.isNull("swipeDismissEnabled")) obj.optBoolean("swipeDismissEnabled") else null
        // 两个样式键是字符串枚举：只认白名单，别的值写进去会让底栏/手势回落到默认值
        val bottomBarStyle = obj.optString("floatingBottomBarStyle").takeIf { it.isNotEmpty() }?.let {
            it.takeIf { v -> v in BOTTOM_BAR_STYLES } ?: run { dropped += "floatingBottomBarStyle=$it"; null }
        }
        val pagerMode = obj.optString("pagerGestureMode").takeIf { it.isNotEmpty() }?.let {
            it.takeIf { v -> v in PAGER_GESTURE_MODES } ?: run { dropped += "pagerGestureMode=$it"; null }
        }

        if (dropped.isNotEmpty()) {
            android.util.Log.w("KOiL", "backup settings skipped (invalid): ${dropped.joinToString()}")
        }
        settings.applyBackupValues(
            themeMode = themeMode,
            language = language,
            defaultProvince = province,
            defaultOilGrade = grade,
            tankCapacity = tank,
            keepLastGrade = keep,
            abnormalThreshold = abnormal,
            deviationThreshold = deviation,
            priceAlert = alert,
            locationEnabled = location,
            priceDbAutoUpdate = autoUpdate,
            notifyEnabled = notify,
            homeMonthSpend = monthSpend,
            floatingBottomBarStyle = bottomBarStyle,
            pagerGestureMode = pagerMode,
            blurEnabled = blur,
            predictiveBack = predictive,
            swipeDismissEnabled = swipeDismiss,
        )
    }

    private fun findColumn(headers: List<String>, candidates: List<String>): Int {
        for ((i, h) in headers.withIndex()) {
            if (candidates.any { h.startsWith(it, ignoreCase = true) }) return i
        }
        return -1
    }

    private fun normalizeGrade(raw: String?): String? = normalizeGradeForImport(raw)
    private fun String.removeBOM(): String = if (startsWith("\uFEFF")) substring(1) else this

    private fun String.normalizeDate(): String = replace("/", "-").let {
        val parts = it.split("-")
        if (parts.size == 3) {
            // 非法数字日期（如 abc-01-01）单行容错——返回原串，由调用方正则判 format_error，
            // 不抛 NumberFormatException 拖垮整文件解析
            runCatching {
                "%04d-%02d-%02d".format(Locale.ROOT, parts[0].toInt(), parts[1].toInt(), parts[2].toInt())
            }.getOrDefault(it)
        } else it
    }

    /** 里程/距离导出：整数不带小数点，小数保留原值（避免 %.0f 截断小数，保证导入回环不失真） */
    private fun Double.fmtMileage(): String =
        if (this % 1.0 == 0.0) this.toLong().toString() else this.toString()

    /**
     * 完整备份（§7.10）：导出 JSON，包含全部记录（含派生字段）+ 设置项。
     * 文件名：KOiL_完整备份_YYYYMMDD.json，version 1。
     */
    fun exportBackup() {
        scope.launch {
            // 同 exportCsv——全表读 + 逐行派生（含 LocalDate.parse）+ JSON 手拼 + 写盘整段切 IO
            withContext(Dispatchers.IO) {
                try {
                    val records = recordDao.getRange("1970-01-01", "2999-12-31")
                        .inChronologicalOrder()
                    if (records.isEmpty()) {
                        exportMessage.value = ExportNotice("no_records_backup")
                        return@withContext
                    }

                    // 计算派生字段：统一走 DerivedCalculator（满箱区间口径，与总览/云同步一致）；
                    // abnormalPct 取 0（只影响状态判定，不影响派生数值），脏日期容错在计算器内部
                    val derived = DerivedCalculator.compute(records, 0.0)
                    val recordList = mutableListOf<Map<String, Any?>>()
                    for (d in derived) {
                        val r = d.record
                        recordList.add(
                            mapOf(
                                "date" to r.reoilDate,
                                "mileage" to r.mileage,
                                "oilAmount" to r.oilAmount,
                                "payableAmount" to r.payableAmount,
                                "actualAmount" to r.actualAmount,
                                "oilPrice" to r.oilPrice,
                                "oilGrade" to r.oilGrade,
                                "province" to r.province,
                                "source" to r.source,
                                "distance" to d.distance,
                                "oilDays" to d.oilDays,
                                "oilConsumption" to d.oilConsumption,
                                "costPerKm" to d.costPerKm,
                                "isFullTank" to r.isFullTank,
                            )
                        )
                    }

                    // 油价库一并整包：只备份加油记录时，恢复后「最近同步」卡与价格偏差
                    // 全靠重新灌库或云同步才回得来，那份文件撑不起「完整」这个名字。
                    val prices = priceDao.getAll()
                    val priceList = prices.map { p ->
                        mapOf(
                            "province" to p.province,
                            "grade" to p.grade,
                            "effectiveDate" to p.effectiveDate,
                            "price" to p.price,
                            "source" to p.source,
                            "isVerified" to p.isVerified,
                            "isStranded" to p.isStranded,
                        )
                    }

                    // 设置项：与设置页可见开关一一对应，漏一项恢复后就会出现
                    // 「主题回来了、通知却还关着」这种半个备份的状态。
                    val settingsMap = mapOf(
                        "themeMode" to settings.themeMode.first().name,
                        "language" to settings.language.first().name,
                        "defaultProvince" to settings.defaultProvince.first(),
                        "defaultGrade" to settings.defaultOilGrade.first(),
                        "tankCapacity" to settings.tankCapacity.first(),
                        "keepLastGrade" to settings.keepLastGrade.first(),
                        "abnormalThreshold" to settings.abnormalThreshold.first(),
                        "deviationThreshold" to settings.deviationThreshold.first(),
                        "priceAlert" to settings.priceAlert.first(),
                        "locationEnabled" to settings.locationEnabled.first(),
                        "priceDbAutoUpdate" to settings.priceDbAutoUpdate.first(),
                        "notifyEnabled" to settings.notifyEnabled.first(),
                        "homeMonthSpend" to settings.homeMonthSpend.first(),
                        "floatingBottomBarStyle" to settings.floatingBottomBarStyle.first(),
                        "pagerGestureMode" to settings.pagerGestureMode.first(),
                        "blurEnabled" to settings.blurEnabled.first(),
                        "predictiveBack" to settings.predictiveBack.first(),
                        "swipeDismissEnabled" to settings.swipeDismissEnabled.first(),
                    )

                    val backup = mapOf(
                        // 手动备份是独立的 MANUAL_BACKUP_VERSION 格式：含 settings 块；
                        // 与云快照按文件结构（有无 settings）分流，解析入口各自独立。
                        // 版本常量收在 BackupCodec：导出侧写、导入侧读同一个来源（M-05）。
                        "version" to BackupCodec.MANUAL_BACKUP_VERSION,
                        "exportTime" to TimeFormats.second(),
                        "recordCount" to records.size,
                        "oilPriceCount" to prices.size,
                        "records" to recordList,
                        "oilPrices" to priceList,
                        "settings" to settingsMap,
                    )

                    // 手动构建 JSON（避免额外依赖）
                    val json = buildJsonString(backup)
                    val timestamp = TimeFormats.fileStamp()
                    val fileName = "KOiL_完整备份_$timestamp.json"
                    // 输出到用户可浏览的公共位置（Download/KOiL/，不写入私有 files 目录）
                    val saved = ExportHelper.saveToDownloads(context, fileName, json)
                    if (saved == null) {
                        exportMessage.value = ExportNotice("backup_failed", listOf(context.getString(R.string.koil_ov_save_failed)))
                        return@withContext
                    }
                    // 三个数字都要报：只报记录数时，用户没法确认油价是否真的打进了文件
                    exportMessage.value = ExportNotice("backup_done", listOf(records.size, prices.size, saved))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    exportMessage.value = ExportNotice("backup_failed", listOf(e.message ?: ""))
                }
            }
        }
    }

    private fun buildJsonString(obj: Any?): String = when (obj) {
        null -> "null"
        is Map<*, *> -> obj.entries.joinToString(",", "{", "}") { (k, v) ->
            "\"$k\":${buildJsonString(v)}"
        }
        is List<*> -> obj.joinToString(",", "[", "]") { buildJsonString(it) }
        // 用 org.json 的 quote 完整转义：只转义 \ 与 " 时，字段里含换行/制表符会
        // 生成含裸控制字符的非法 JSON，备份无法恢复且只报笼统的「恢复失败」。
        is String -> org.json.JSONObject.quote(obj)
        // NaN/Infinity 输出非法 JSON——防御性写 null（当前数据源不会产生，防外部异常值）
        is Double -> if (obj.isFinite()) obj.toString() else "null"
        is Number -> obj.toString()
        is Boolean -> obj.toString()
        else -> "\"$obj\""
    }
}

// ===== CSV 导入二分判定辅助（O(n log n)，库内 + 文件内合并视图）=====
/** (日期, 里程) 复合键；ISO 日期字符串字典序即时间序，配合 TreeSet 做 lower/higher 二分定位 */
private data class MileageKey(val date: String, val mileage: Double)

/** CSV 日期列格式闸（作为文件级常量，避免每行都 new 一个 Regex、万行文件白建万个对象） */
private val CSV_DATE_REGEX = Regex("""\d{4}-\d{2}-\d{2}""")

/** CSV 行判定结果；group 取 CSV_VALID / CSV_DUP / CSV_CONFLICT，冲突时带 conflictKey/Arg */
private data class CsvVerdict(val group: Int, val conflictKey: String? = null, val conflictArg: Int = 0)

private const val CSV_VALID = 0
private const val CSV_DUP = 1
private const val CSV_CONFLICT = 2

/**
 * CSV 字段转义（M-06）：含逗号/引号/换行的字段用双引号包裹、内部 " 翻倍；
 * 与整文件切分 [splitCsvRecords] 严格互逆，保证「导出 → 再导入」等价（字段含换行也不裂行）。
 * 注意单行版 [parseCsvLine] 只处理"不含换行"的输入，别拿它去解析整份文件。
 * 导出侧曾直接 joinToString(",")，字段里出现逗号或换行时列错位，回环丢数据。
 * 文件级 internal 纯函数：可直接单测。
 */
internal fun csvEscape(field: String): String =
    if (field.any { it == ',' || it == '"' || it == '\n' || it == '\r' })
        "\"" + field.replace("\"", "\"\"") + "\""
    else field

/**
 * 最小 CSV 行解析——双引号包裹字段 + "" 转义；未包裹字段按逗号切分（兼容 KOiL 导出格式，回环等价）。
 * 文件级 internal 纯函数：可直接单测。
 */
internal fun parseCsvLine(line: String): List<String> {
    val out = mutableListOf<String>()
    val sb = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < line.length) {
        val c = line[i]
        when {
            inQuotes -> {
                if (c == '"') {
                    if (i + 1 < line.length && line[i + 1] == '"') { sb.append('"'); i++ }
                    else inQuotes = false
                } else sb.append(c)
            }
            c == '"' -> inQuotes = true
            c == ',' -> { out.add(sb.toString()); sb.setLength(0) }
            else -> sb.append(c)
        }
        i++
    }
    out.add(sb.toString())
    return out
}

/**
 * 文本解码：按 BOM → 严格 UTF-8 → GBK 的顺序探测。
 *
 * 导出侧一律写 UTF-8 + BOM，但用户常把 CSV 用 Excel 打开改数后「另存为 CSV」——
 * Windows Excel 会写成 ANSI(GBK) 并丢掉 BOM。此时按 UTF-8 硬读，中文表头全变成 U+FFFD，
 * 列名匹配全部失败，界面只报「缺少必需列」，用户根本联想不到是编码问题。
 * 顺序不能颠倒：GBK 解码几乎不会失败（任意字节都能映射到某个汉字），
 * 所以必须先做一次**严格** UTF-8 解码，失败才回退 GBK。
 */
internal fun decodeTextSmart(bytes: ByteArray): String {
    if (bytes.isEmpty()) return ""
    // 1) BOM 优先
    if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
        return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
    }
    if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
        return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
    }
    if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
        return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
    }
    // 2) 严格 UTF-8（REPORT 而不是 REPLACE：要能失败，才能判断"不是 UTF-8"）
    val strict = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    runCatching { strict.decode(ByteBuffer.wrap(bytes)).toString() }.getOrNull()?.let { return it }
    // 3) 回退 GBK（Excel 默认落盘编码）；再不行按宽松 UTF-8 收尾，保证总有结果
    runCatching { String(bytes, charset("GBK")) }.getOrNull()?.let { return it }
    return String(bytes, Charsets.UTF_8)
}

/**
 * 整文件 CSV 切分：返回「记录 → 字段」。
 *
 * 与 [parseCsvLine] 的差别只有一条：**引号内的换行不切行**。[csvEscape] 会给含 `\n`/`\r`
 * 的字段加引号，但先 `lines()` 再逐行解析时，那条记录已经在换行处被劈成两半，
 * 前半截列数不足、后半截落进 format_error，注释里声称的"导出→导入等价"并不成立。
 *
 * 空行（所有字段都是空白）整条丢弃；文件末尾没有换行时最后一条照常收下。
 * 文件级 internal 纯函数：可直接单测。
 */
internal fun splitCsvRecords(text: String): List<List<String>> {
    val records = mutableListOf<List<String>>()
    var fields = mutableListOf<String>()
    val sb = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < text.length) {
        val c = text[i]
        when {
            inQuotes -> {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { sb.append('"'); i++ }
                    else inQuotes = false
                } else sb.append(c)
            }
            c == '"' -> inQuotes = true
            c == ',' -> { fields.add(sb.toString()); sb.setLength(0) }
            c == '\r' || c == '\n' -> {
                fields.add(sb.toString()); sb.setLength(0)
                records.add(fields)
                fields = mutableListOf()
                // CRLF 只算一个行尾
                if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
            }
            else -> sb.append(c)
        }
        i++
    }
    // 收尾：最后一条没有换行结尾
    if (sb.isNotEmpty() || fields.isNotEmpty()) {
        fields.add(sb.toString())
        records.add(fields)
    }
    return records.filter { rec -> rec.any { it.isNotBlank() } }
}

/**
 * CSV 油号归一：App 内部口径是 [OilPriceNetwork.GRADE_LABELS] 的键（"92"/"95"/"98"/"0"），
 * 但外部 CSV/备份常写全名（"92号汽油"、"0号柴油"、"柴油"）。原先只 removeSuffix("号")/"#"，
 * "92号汽油" 原样入库 → 与油价库 join、调价核验、备份恢复的油号口径全部错位。
 * 归一顺序：全名精确匹配 → "柴油"/"汽油" 这类简写 → 后缀剥离（"92号"/"92#" → "92"）。
 * 文件级 internal 纯函数：可直接单测，SettingsViewModel 成员委托到此处。
 */
internal fun normalizeGradeForImport(raw: String?): String? {
    val s = raw?.trim()?.let { RecordValidator.sanitizeText(it) } ?: return null
    if (s.isEmpty()) return null
    OilPriceNetwork.GRADE_LABELS.entries.firstOrNull { it.value == s }?.let { return it.key }
    val simplified = mapOf("柴油" to "0", "汽油" to null, "天然气" to null)
    if (s in simplified) return simplified[s]
    return s.removeSuffix("号").removeSuffix("#").takeIf { it.isNotBlank() }
}
/**
 * 备份/恢复里的阈值归一：先四舍五入取整（UI 步进只收整数，备份里可能写 20.5），
 * 再校验口径区间（异常油耗 0..50、偏差 1..50，以设置页为准）。区间外返回 null 表示不采用。
 * 舍入用 [Math.round]（ties 向上，20.5→21），与 UI 显示的 roundToInt 同口径——
 * kotlin.math.round 是 ties-to-even（20.5→20），两者混用会出现"导入 20.5 存成 20、UI 却显示 21"。
 */
internal fun normalizeThresholdPct(raw: Double, min: Double, max: Double): Double? {
    if (!raw.isFinite()) return null
    return Math.round(raw).toDouble().takeIf { it in min..max }
}

/** 记录导出 21 列表头（尾列「本次加满」）；导出侧与单测共用同一来源，避免两侧漂移 */
internal const val CSV_RECORD_HEADER =
    "加油日期,上次加油日期,油号,加油量(L),油价(元/L),应付金额(元),实付金额(元)," +
        "本次里程(km),上次里程(km),行驶里程(km),上次加油量(L),上次实付金额(元)," +
        "应付单价(元/L),实付单价(元/L),用油天数,平均油耗(L/100km),每公里成本(元/km)," +
        "油耗状态,省份,来源,本次加满"

/**
 * CSV 满箱列解析：是/yes/true/1（及其他任何值）→ true；否/no/false/0 → false；
 * 缺列/空值 → true（旧 20 列 CSV 无该列，历史口径=全部视为加满）。
 * 文件级 internal 纯函数：可直接单测。
 */
internal fun parseFullTankColumn(raw: String?): Boolean =
    when (raw?.trim()?.lowercase()) {
        null, "" -> true
        "否", "no", "false", "0" -> false
        else -> true
    }

/** 底栏样式合法值（与 AppSettings.DEFAULT_FLOATING_BAR_STYLE / 设置页选择项一一对应）。 */
private val BOTTOM_BAR_STYLES = setOf("miuix", "ios_like")

/** 翻页手势合法值（与 miuix PagerInterceptionMode 映射一致）。 */
private val PAGER_GESTURE_MODES = setOf("cross_axis", "native")

/**
 * 备份里的生效日必须是可解析的 `yyyy-MM-dd`。
 * 脏日期一旦进库，「最近同步」卡的窗口推算与调价历史会整段错位，比丢一条更麻烦。
 */
internal fun isValidEffectiveDate(raw: String): Boolean {
    if (raw.length != 10) return false
    return runCatching { LocalDate.parse(raw) }.isSuccess
}

/**
 * 备份里油价库的油号白名单。
 *
 * 库里存的是**中文标签**（`92号汽油`），而 [OilPriceNetwork.GRADE_LABELS] 是 `key -> label` 的 Map，
 * 直接 `grade in GRADE_LABELS` 判的是 key（`92`），会把备份里每一行油价全挡掉——
 * 表现为「还原完成：N 条记录，0 条油价」，且文件其实完好。
 */
internal fun isValidPriceGrade(raw: String): Boolean = raw in OilPriceNetwork.GRADE_LABELS.values

/**
 * 备份里油价库的价格合法区间。
 *
 * `0.0` 必须放行：源没给某档价时，同步器自己写进库的就是 `0.0`（并标 isStranded）。
 * 库里本来合法的形态，还原时若判非法，就会出现「备份 2857 条、只回来 2847 条」这种对不上的账。
 * 负值、超过 99 的异常值和 NaN 仍然拒收。
 */
internal fun isValidPriceValue(v: Double): Boolean = v.isFinite() && v >= 0.0 && v <= 99.0
