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
import com.llpop.koil.data.oil.FuelGrades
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
 * CSV / backup export and import for the settings page.
 *
 * This whole block (about 480 lines) used to live in [SettingsViewModel], squeezed with unrelated duties such as theme, price library, notifications and location
 * into one 1386-line class. This is only a **move**: the logic, thread switching, message keys and
 * validation basis are unchanged word for word; only the two state flows and the coroutine scope are injected through the constructor.
 *
 * Only four dependencies: the record table (read / write), settings (thresholds and the backup settings block), the app Context (ContentResolver
 * and resources), and the channel writing back [ExportNotice] / [ImportPreview].
 */
internal class SettingsCsvTransfer(
    private val settings: AppSettings,
    private val recordDao: KOiLRecordDao,
    /** Price library: merged into the "full backup", written back by primary-key REPLACE on restore. */
    private val priceDao: KOiLPriceDao,
    private val recordStore: RecordStore,
    private val context: Application,
    private val scope: CoroutineScope,
    private val exportMessage: MutableStateFlow<ExportNotice>,
    private val importPreview: MutableStateFlow<ImportPreview?>,
) {
    /**
     * Exports fuel records as CSV (§8.7 format, 20 columns), written into the Download/KOiL/ public directory.
     * After exporting, [exportMessage] shows the file path or an error message.
     */
    fun exportCsv() {
        scope.launch {
            // Whole-table read + full derivation + 20-column string assembly + MediaStore write, all on IO.
            // Not on viewModelScope's default Main.immediate (measured: deriving 2000 records 12.6ms, 10000 records 33.8ms,
            // 3~5x more on a phone, plus the disk write makes a clear stutter, and 10000 records crosses the ANR line).
            // MutableStateFlow.value is thread-safe itself, so _exportMessage is assigned directly, no switch back to the main thread.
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
                    // Shares DerivedCalculator with the overview, exporting the real fuel-economy status (no hard-coded "normal"), mileage keeps decimals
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
                        // Mileage keeps its original decimals (the former %.0f would truncate 89050.5 to 89050, distorting the import round trip)
                        val mileageStr = r.mileage.fmtMileage()
                        val prevMileageStr = prev?.mileage?.fmtMileage() ?: "-"
                        val distanceStr = distance?.fmtMileage() ?: "-"
                        // Fuel-economy status (full-tank interval basis, the same as the overview page):
                        // first record (no previous) → -; rollback / anomaly segment → anomaly; short closed interval → short-trip reference;
                        // not full and later absorbed by a full tank → settled with that day's segment; not full and still waiting → pending settlement; no anchor → no baseline;
                        // otherwise judged by the thresholds as normal / high / low
                        val status = when {
                            distance == null -> "-"
                            d.distanceAnomaly && d.oilConsumption == null -> "anomaly"
                            d.oilConsumption != null && d.shortInterval -> "short_trip"
                            d.oilConsumption != null && d.consumptionStatus == ConsumptionStatus.HIGH -> "high"
                            d.oilConsumption != null && d.consumptionStatus == ConsumptionStatus.LOW -> "low"
                            d.oilConsumption != null -> "normal"
                            d.consumptionStatus == ConsumptionStatus.PENDING -> when {
                                d.settledByDate != null -> "settled:${d.settledByDate.takeLast(5)}"
                                // Filled up but the interval mileage is 0: this is not "not filled up", do not merge them into one sentence
                                r.isFullTank -> "zero_interval"
                                else -> "pending"
                            }
                            d.consumptionStatus == ConsumptionStatus.NO_BASE -> "no_base"
                            else -> "-"
                        }

                        lines.add(
                            listOf(
                                r.reoilDate,
                                prev?.reoilDate ?: "-",
                                r.oilGrade ?: "-",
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
                                if (r.isFullTank) "true" else "false",
                            ).joinToString(",") { csvEscape(it) }
                        )
                    }

                    val timestamp = TimeFormats.fileStamp()
                    val fileName = "KOiL-records-$timestamp.csv"
                    // Output to a public location the user can browse (Download/KOiL/, not the private files directory)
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
     * Preview a CSV import (§7.8): parse the file into valid / duplicate / mileage_conflict / errors, without touching the database.
     * ① Duplicates within the file and mileage chains are checked too (a merged view of the library + accepted file rows); ② a TreeSet binary search (O(n log n), avoiding O(n²) full comparison);
     * ③ composite keys compare exactly as Double (no string concatenation); ④ parsing / judging switch to Dispatchers.Default, big files do not block the main thread.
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

                // Split the file into records with a state machine: line breaks inside quotes do not split. csvEscape quotes fields containing \n/\r,
                // so a lines() pass followed by line-by-line parsing would cut one record into two broken rows (the extra one going to format_error).
                val records = withContext(Dispatchers.Default) { splitCsvRecords(content) }
                if (records.size < 2) {
                    // Clear the pending-import uri as soon as the preview fails: otherwise SettingsViewModel.init re-parses the same file after a process restart
                    PendingCsvImport.uri = null
                    exportMessage.value = ExportNotice("file_empty")
                    return@launch
                }

                // The header row goes through the same field parser (it used to use split(","), which mis-parsed quoted headers)
                val headers = records[0].map { it.trim().removeBOM() }
                val dateIdx = findColumn(headers, listOf("\u52A0\u6CB9\u65E5\u671F", "\u65E5\u671F", "reoilDate", "date"))
                val mileageIdx = findColumn(headers, listOf("\u672C\u6B21\u91CC\u7A0B", "\u91CC\u7A0B", "\u91CC\u7A0B\u8868", "mileage"))
                val oilAmountIdx = findColumn(headers, listOf("\u52A0\u6CB9\u91CF", "\u6CB9\u91CF", "oilAmount", "fuel"))
                val actualIdx = findColumn(headers, listOf("\u5B9E\u4ED8\u91D1\u989D", "\u5B9E\u4ED8", "actualAmount", "actual"))
                val payableIdx = findColumn(headers, listOf("\u5E94\u4ED8\u91D1\u989D", "\u5E94\u4ED8", "payableAmount", "payable"))
                val gradeIdx = findColumn(headers, listOf("\u6CB9\u53F7", "\u6CB9\u54C1", "oilGrade", "grade"))
                val priceIdx = findColumn(headers, listOf("\u6CB9\u4EF7", "\u5355\u4EF7", "oilPrice", "price"))
                val provinceIdx = findColumn(headers, listOf("\u7701\u4EFD", "\u7701\u5E02", "province"))
                val fullTankIdx = findColumn(headers, listOf("\u672C\u6B21\u52A0\u6EE1", "\u52A0\u6EE1", "isFullTank", "fullTank"))

                if (dateIdx < 0 || mileageIdx < 0 || oilAmountIdx < 0 || actualIdx < 0) {
                    // A replacement character on the first line = decoding failed: the user most likely saved it as ANSI (GBK) in Excel;
                    // saying only "missing required columns" would make them keep checking column names and never find the cause
                    val garbled = records[0].any { it.contains('\uFFFD') }
                    PendingCsvImport.uri = null
                    exportMessage.value = ExportNotice(
                        if (garbled) "missing_columns_encoding" else "missing_columns"
                    )
                    return@launch
                }

                // Parsing and judging are both CPU-heavy, switch to a background thread (big files do not block the UI)
                val preview = withContext(Dispatchers.Default) {
                    val existing = recordDao.getRange("1970-01-01", "2999-12-31")
                    // Merged-view ordered set: library records + accepted file rows. After compareBy(date, mileage)
                    // lower/higher are "the previous / next by date or mileage", contains is a same-day same-mileage duplicate (exact Double comparison)
                    val tree = TreeSet<MileageKey>(compareBy({ it.date }, { it.mileage }))
                    existing.forEach { tree.add(MileageKey(it.reoilDate, it.mileage)) }

                    val errors = mutableListOf<ParsedRecord>()
                    // First pass: parse in the file's original order; format errors go straight to errors, valid rows are held in order
                    val parsed = mutableListOf<ParsedRecord>()
                    for (cols in records.drop(1)) {
                        val date = cols.getOrNull(dateIdx)?.trim()?.normalizeDate() ?: ""
                        val mileage = cols.getOrNull(mileageIdx)?.toDoubleOrNull()
                        val oilAmount = cols.getOrNull(oilAmountIdx)?.toDoubleOrNull()
                        val actual = cols.getOrNull(actualIdx)?.toDoubleOrNull()

                        val payable = cols.getOrNull(payableIdx)?.toDoubleOrNull() ?: actual

                        // All go through RecordValidator: NaN / Infinity, fake dates like "2026-02-30", out-of-range amounts
                        // are all format_error, so dirty values cannot lock up backup / cloud-sync export after entering the database.
                        if (date.isBlank() || !CSV_DATE_REGEX.matches(date) ||
                            mileage == null || oilAmount == null || actual == null || payable == null ||
                            !RecordValidator.isValidRecord(date, mileage, oilAmount, payable, actual)
                        ) {
                            errors.add(ParsedRecord(date = date, errorKey = "format_error"))
                            continue
                        }

                        val grade = normalizeGrade(cols.getOrNull(gradeIdx))
                        // The price column is validated separately: NaN / Infinity / non-positive values must not enter the database (otherwise cloud-backup JSON serialization throws)
                        val price = cols.getOrNull(priceIdx)?.toDoubleOrNull()
                            ?.takeIf { it.isFinite() && it > 0 && it <= RecordValidator.MAX_MONEY }
                        // Legacy files carry the Chinese province name; accept it and store the code
                        val province = cols.getOrNull(provinceIdx)?.trim()?.let { RecordValidator.sanitizeText(it) }
                            ?.let { Provinces.fromApiName(it) ?: Provinces.normalize(it) ?: it }
                            // Full-tank column: yes / true / 1 → true; no / false / 0 → false; missing column / empty → true (legacy CSV basis)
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

                    // Second pass: ascending by (date, mileage), binary-search duplicates and a strictly increasing mileage chain on the merged view;
                    // accepted file rows enter the tree immediately, so duplicates / conflicts within the file are also caught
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

                    // Third pass: classify in the file's original order (the display order matches the file)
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
     * Confirm the import: batch-write the valid group into the database (one transaction + IGNORE, avoiding per-row insert transaction cost and swallowed exceptions).
     *
     * Failure must be caught: batch writing assumes "the whole batch goes in"; a constraint conflict / database error covers the whole batch, and the scope is
     * viewModelScope (no CoroutineExceptionHandler installed, so an exception reaches the default handler and crashes outright).
     * Cleanup goes in finally: on failure, leaving importPreview / PendingCsvImport.uri means the user returns to the list and still sees that
     * preview, likely tapping confirm repeatedly. The basis matches this file's exportRecords / parseCsv / restoreBackup.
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
                // One transaction batch insert; IGNORE covers unique-index conflicts (data changed after preview), rowId=-1 means skipped
                val imported = if (entities.isEmpty()) 0
                else withContext(Dispatchers.Default) {
                    recordStore.insertAll(entities)
                }
                // Rows the unique index rejected at insert time count as skipped too — otherwise imported + skipped
                // falls short of the file's row count and the user reads that as "some rows vanished". The backup
                // restore path already counts them the same way (see importBackup).
                val skipped = preview.duplicates.size + preview.mileageConflicts.size + preview.errors.size +
                    (entities.size - imported)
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
     * Restores data from a full-backup JSON (§7.10 inverse operation).
     * Parses records + settings, writes into the database and DataStore.
     *
     * Import performance and validation constraints:
     * ① read file + JSON parse + insert all on the IO thread; a few thousand records on the Main thread hits ANR;
     * ② one transaction [KOiLRecordDao.insertAllIgnore] (per-row insert means one transaction each, several seconds for 5000 rows);
     * ③ extra numeric validation: negative mileage / negative volume / invalid date / NaN are all skipped, so a dirty backup cannot pollute the derived calculations.
     */
    fun importBackup(uri: Uri) {
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    // The same encoding detection as the CSV import: a backup is written as UTF-8 by this app, but the user may open it in an editor
                    // and "save as ANSI" before sending it back; reading it as UTF-8 hard gives a screen of replacement characters and a "version unsupported" error
                    val content = context.contentResolver.openInputStream(uri)
                        ?.use { decodeTextSmart(it.readBytes()) }
                        ?: return@runCatching BackupOutcome.Failure("cannot_read")
                    val json = org.json.JSONObject(content)
                    // The explicit version must be a known format (M-05); an old format without version keeps the lenient basis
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
                        // The same basis as cloud-sync restore and CSV import (real date + isFinite + upper bound)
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
                                // v1 manual backups lack this field: default true (legacy basis = all treated as full tank)
                                isFullTank = if (o.has("isFullTank") && !o.isNull("isFullTank")) o.optBoolean("isFullTank", true) else true,
                            )
                        )
                    }

                    val inserted = if (entities.isEmpty()) 0
                    else recordStore.insertAll(entities)
                    // Rows ignored by hitting a unique index also count as skipped (concurrent / duplicate backups)
                    skipped += entities.size - inserted

                    // Price library: on a primary-key (province, grade, effective day) conflict, REPLACE. Old backups lack this array,
                    // or the library was empty at export time, so it is skipped here naturally (v1 / v2 both compatible).
                    val pricesArr = json.optJSONArray("oilPrices")
                    var pricesRestored = 0
                    if (pricesArr != null && pricesArr.length() > 0) {
                        val priceEntities = ArrayList<KOiLPriceEntity>(pricesArr.length())
                        // Blocked rows are counted by reason: the notice only reports "how many came back", not "why fewer",
                        // so the log must hold the evidence when the counts really do not match, otherwise the problem is hidden.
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
                            // Old backups carry display names; normalise to codes before validating, otherwise the library is dropped silently
                            val province = Provinces.fromApiName(o.optString("province"))
                                ?.takeIf { Provinces.isValid(it) }
                                .also { if (it == null) drop("province") } ?: continue
                            val grade = FuelGrades.normalize(o.optString("grade"))
                                ?.takeIf { isValidPriceGrade(it) }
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

                    // Restore settings (v2 cloud backups have no settings block, skipped naturally here)
                    json.optJSONObject("settings")?.let { applyBackupSettings(it) }
                    BackupOutcome.Success(inserted, skipped, pricesRestored)
                }.getOrElse { BackupOutcome.Failure("restore_failed", it.message) }
            }
            exportMessage.value = when (outcome) {
                // Report all three numbers: even 0 prices must show, or "not in the file" and "blocked by validation" are indistinguishable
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
     * Write back the backup settings block (whitelist keys only, unknown keys ignored; invalid enum values do not change the current state).
     * Validation item by item as before, the write collapses into one transaction (AppSettings.applyBackupValues) —
     * it once did setXxx per item producing 11 separate DataStore transactions, each making every settings-subscribing page recompute wholesale (M-08).
     */
    private suspend fun applyBackupSettings(obj: org.json.JSONObject) {
        // Items with a bad format keep the current state silently as before (overwriting is more dangerous than dropping), but must leave a trace:
        // otherwise "the theme did not change after restoring" can only be guessed as an old file or an illegal value.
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
            Provinces.fromApiName(it)?.takeIf { code -> Provinces.isValid(code) }
                ?: run { dropped += "defaultProvince=$it"; null }
        }
        val grade = obj.optString("defaultGrade").takeIf { it.isNotEmpty() }?.let {
            FuelGrades.normalize(it)?.takeIf { code -> FuelGrades.isValid(code) }
                ?: run { dropped += "defaultGrade=$it"; null }
        }
        val tank = if (!obj.isNull("tankCapacity")) {
            obj.optDouble("tankCapacity", Double.NaN)
                .takeIf { it.isFinite() && it in 5.0..200.0 }
                ?.let { it.toFloat() }
                ?: run { dropped += "tankCapacity=${obj.optString("tankCapacity")}"; null }
        } else null
        val keep = if (!obj.isNull("keepLastGrade")) obj.optBoolean("keepLastGrade") else null
        // Threshold import collapse: the basis follows the settings page (anomaly 0..50, deviation 1..50), and the UI stepper only takes integers,
        // while a backup may write decimals like 20.5 — imports round to the nearest integer (normalizeThresholdPct, unit-testable).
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
        // The seven newly added items: old backups lack these keys, keep the current state when unavailable (no write, no error)
        val notify = if (!obj.isNull("notifyEnabled")) obj.optBoolean("notifyEnabled") else null
        val monthSpend = if (!obj.isNull("homeMonthSpend")) obj.optBoolean("homeMonthSpend") else null
        val blur = if (!obj.isNull("blurEnabled")) obj.optBoolean("blurEnabled") else null
        val predictive = if (!obj.isNull("predictiveBack")) obj.optBoolean("predictiveBack") else null
        val swipeDismiss = if (!obj.isNull("swipeDismissEnabled")) obj.optBoolean("swipeDismissEnabled") else null
        // The two style keys are string enums: only the whitelist is accepted; other values would make the bottom bar / gesture fall back to the defaults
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
            // Illegal numeric dates (e.g. abc-01-01) are tolerated per row — the original string is returned and the caller's regex judges format_error,
            // rather than throwing NumberFormatException and sinking the whole file's parsing
            runCatching {
                "%04d-%02d-%02d".format(Locale.ROOT, parts[0].toInt(), parts[1].toInt(), parts[2].toInt())
            }.getOrDefault(it)
        } else it
    }

    /** Mileage / distance export: integers without a decimal point, decimals keep their value (avoiding %.0f truncation so the import round trip is lossless) */
    private fun Double.fmtMileage(): String =
        if (this % 1.0 == 0.0) this.toLong().toString() else this.toString()

    /**
     * Full backup (§7.10): export JSON with all records (including derived fields) + settings.
     * File name pattern: constant prefix + date + .json (the literal itself is unchanged), version 1.
     */
    fun exportBackup() {
        scope.launch {
            // As exportCsv — whole-table read + per-row derivation (including LocalDate.parse) + hand-built JSON + disk write all switch to IO
            withContext(Dispatchers.IO) {
                try {
                    val records = recordDao.getRange("1970-01-01", "2999-12-31")
                        .inChronologicalOrder()
                    if (records.isEmpty()) {
                        exportMessage.value = ExportNotice("no_records_backup")
                        return@withContext
                    }

                    // Derived fields: all via DerivedCalculator (full-tank interval basis, the same as overview / cloud sync);
                    // abnormalPct taken as 0 (only affects status judgement, not the derived values), dirty-date tolerance lives in the calculator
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

                    // The price library is packed in as well: backing up only fuel records means after a restore the "recent sync" card and price deviation
                    // could only come back by re-seeding or cloud sync, and that file would not deserve the name "full".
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

                    // Settings: one-to-one with the visible switches on the settings page; missing one leaves after a restore
                    // a half backup like "the theme is back but notifications are still off".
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
                        // The manual backup is a separate MANUAL_BACKUP_VERSION format: it has a settings block;
                        // it splits from cloud snapshots by file structure (settings present or not), parsing entries are independent.
                        // The version constant lives in BackupCodec: the export side writes and the import side reads from one source (M-05).
                        "version" to BackupCodec.MANUAL_BACKUP_VERSION,
                        "exportTime" to TimeFormats.second(),
                        "recordCount" to records.size,
                        "oilPriceCount" to prices.size,
                        "records" to recordList,
                        "oilPrices" to priceList,
                        "settings" to settingsMap,
                    )

                    // Build the JSON by hand (avoiding an extra dependency)
                    val json = buildJsonString(backup)
                    val timestamp = TimeFormats.fileStamp()
                    val fileName = "KOiL-backup-$timestamp.json"
                    // Output to a public location the user can browse (Download/KOiL/, not the private files directory)
                    val saved = ExportHelper.saveToDownloads(context, fileName, json)
                    if (saved == null) {
                        exportMessage.value = ExportNotice("backup_failed", listOf(context.getString(R.string.koil_ov_save_failed)))
                        return@withContext
                    }
                    // Report all three numbers: reporting only the record count leaves the user unable to confirm the prices really made it into the file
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
        // Fully escaped with org.json's quote: escaping only \ and " would produce illegal JSON with bare control characters
        // when a field contains a newline / tab, the backup could not be restored and only a vague "restore failed" would show.
        is String -> org.json.JSONObject.quote(obj)
        // NaN / Infinity output illegal JSON — defensively write null (the current data sources never produce them, guarding against external values)
        is Double -> if (obj.isFinite()) obj.toString() else "null"
        is Number -> obj.toString()
        is Boolean -> obj.toString()
        else -> "\"$obj\""
    }
}

// ===== CSV import binary-search helpers (O(n log n), merged view of the library + file) =====
/** (date, mileage) composite key; an ISO date string's lexicographic order is its chronological order, with a TreeSet for lower/higher binary positioning */
private data class MileageKey(val date: String, val mileage: Double)

/** CSV date-column format gate (a file-level constant, so no Regex is created per row, i.e. ten thousand objects for a ten-thousand-row file) */
private val CSV_DATE_REGEX = Regex("""\d{4}-\d{2}-\d{2}""")

/** CSV row verdict; group is CSV_VALID / CSV_DUP / CSV_CONFLICT, with conflictKey/Arg on conflict */
private data class CsvVerdict(val group: Int, val conflictKey: String? = null, val conflictArg: Int = 0)

private const val CSV_VALID = 0
private const val CSV_DUP = 1
private const val CSV_CONFLICT = 2

/**
 * CSV field escaping (M-06): fields with commas / quotes / newlines are wrapped in double quotes with internal " doubled;
 * strictly inverse to the whole-file split [splitCsvRecords], guaranteeing "export → import again" equivalence (even fields with newlines do not split rows).
 * Note the single-line [parseCsvLine] only handles input without newlines; do not use it to parse a whole file.
 * The export side once used joinToString(",") directly, and a comma or newline in a field misaligned the columns and lost data on the round trip.
 * A file-level internal pure function: directly unit-testable.
 */
internal fun csvEscape(field: String): String =
    if (field.any { it == ',' || it == '"' || it == '\n' || it == '\r' })
        "\"" + field.replace("\"", "\"\"") + "\""
    else field

/**
 * Minimal CSV row parsing — double-quoted fields + "" escaping; unquoted fields split on commas (compatible with the KOiL export format, round-trip equivalent).
 * A file-level internal pure function: directly unit-testable.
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
 * Text decoding: probed in the order BOM → strict UTF-8 → GBK.
 *
 * The export side always writes UTF-8 + BOM, but users often open a CSV in Excel, edit it and "save as CSV" —
 * Windows Excel writes ANSI (GBK) and drops the BOM. Reading it as UTF-8 hard turns every Chinese header into U+FFFD,
 * all column-name matching fails, and the UI only says "missing required columns", so the user never connects it to an encoding problem.
 * The order must not be reversed: GBK decoding almost never fails (any byte maps to some character),
 * so a **strict** UTF-8 decode must come first, falling back to GBK only on failure.
 */
internal fun decodeTextSmart(bytes: ByteArray): String {
    if (bytes.isEmpty()) return ""
    // 1) BOM first
    if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
        return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
    }
    if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
        return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
    }
    if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
        return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
    }
    // 2) strict UTF-8 (REPORT rather than REPLACE: it must be able to fail, to judge "not UTF-8")
    val strict = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    runCatching { strict.decode(ByteBuffer.wrap(bytes)).toString() }.getOrNull()?.let { return it }
    // 3) fall back to GBK (Excel's default on-disk encoding); failing that, finish with lenient UTF-8 so there is always a result
    runCatching { String(bytes, charset("GBK")) }.getOrNull()?.let { return it }
    return String(bytes, Charsets.UTF_8)
}

/**
 * Whole-file CSV splitting: returns "record → fields".
 *
 * Only one difference from [parseCsvLine]: **line breaks inside quotes do not split rows**. [csvEscape] quotes
 * fields containing \n/\r, but a lines() pass followed by line-by-line parsing splits that record at the newline,
 * leaving the first half with too few columns and the second half in format_error, so the promised "export → import equivalence" does not hold.
 *
 * Blank rows (all fields empty) are dropped entirely; a file without a trailing newline still takes its last record.
 * A file-level internal pure function: directly unit-testable.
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
                // CRLF counts as a single line ending
                if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
            }
            else -> sb.append(c)
        }
        i++
    }
    // End: the last record without a trailing newline
    if (sb.isNotEmpty() || fields.isNotEmpty()) {
        fields.add(sb.toString())
        records.add(fields)
    }
    return records.filter { rec -> rec.any { it.isNotBlank() } }
}

/**
 * CSV grade normalization: the app's internal basis is the keys of [OilPriceNetwork.GRADE_LABELS] ("92"/"95"/"98"/"0"),
 * but external CSVs / backups often write the full names (the Chinese full grade names for gasoline and diesel). It used to strip only the suffix,
 * so the full name entered the database verbatim → the grade basis for the price-library join, adjustment verification and backup restore all shifted.
 * Normalization order: exact full-name match → shorthands like diesel / gasoline → suffix stripping (grade label forms → the bare number).
 * A file-level internal pure function: directly unit-testable; SettingsViewModel members delegate here.
 */
internal fun normalizeGradeForImport(raw: String?): String? {
    val s = raw?.trim()?.let { RecordValidator.sanitizeText(it) } ?: return null
    if (s.isEmpty()) return null
    OilPriceNetwork.GRADE_LABELS.entries.firstOrNull { it.value == s }?.let { return it.key }
    val simplified = mapOf("\u67F4\u6CB9" to "0", "\u6C7D\u6CB9" to null, "\u5929\u7136\u6C14" to null)
    if (s in simplified) return simplified[s]
    return s.removeSuffix("\u53F7").removeSuffix("#").takeIf { it.isNotBlank() }
}
/**
 * Threshold normalization in backup / restore: round to the nearest integer first (the UI stepper only takes integers, a backup may write 20.5),
 * then validate the basis range (anomaly fuel economy 0..50, deviation 1..50, following the settings page). Outside the range returns null meaning not adopted.
 * Rounding uses [Math.round] (ties up, 20.5→21), the same basis as the UI's roundToInt —
 * kotlin.math.round is ties-to-even (20.5→20), mixing the two shows "import 20.5 stored as 20 but the UI shows 21".
 */
internal fun normalizeThresholdPct(raw: Double, min: Double, max: Double): Double? {
    if (!raw.isFinite()) return null
    return Math.round(raw).toDouble().takeIf { it in min..max }
}

/** Record export's 21-column header (last column "filled up this time"); the export side and unit tests share one source, avoiding drift */
internal const val CSV_RECORD_HEADER =
    "date,prevDate,grade,oilAmount(L),oilPrice(cny/L),payableAmount(cny),actualAmount(cny)," +
        "mileage(km),prevMileage(km),distance(km),prevOilAmount(L),prevActualAmount(cny)," +
        "unitPayable(cny/L),unitActual(cny/L),oilDays,oilConsumption(L/100km),costPerKm(cny/km)," +
        "consumptionStatus,province,source,isFullTank"

/**
 * CSV full-tank column parsing: yes / true / 1 (and any other value) → true; no / false / 0 → false;
 * missing column / empty → true (an old 20-column CSV has no such column, legacy basis = all treated as full tank).
 * A file-level internal pure function: directly unit-testable.
 */
internal fun parseFullTankColumn(raw: String?): Boolean =
    when (raw?.trim()?.lowercase()) {
        null, "" -> true
        "\u5426", "no", "false", "0" -> false
        else -> true
    }

/** Legal bottom-bar style values (one-to-one with AppSettings.DEFAULT_FLOATING_BAR_STYLE / the settings page options). */
private val BOTTOM_BAR_STYLES = setOf("miuix", "ios_like")

/** Legal pager gesture values (matching the miuix PagerInterceptionMode mapping). */
private val PAGER_GESTURE_MODES = setOf("cross_axis", "native")

/**
 * The effective day in a backup must be a parseable `yyyy-MM-dd`.
 * Once a dirty date enters the database, the "recent sync" card's window computation and the adjustment history shift wholesale, worse than losing one row.
 */
internal fun isValidEffectiveDate(raw: String): Boolean {
    if (raw.length != 10) return false
    return runCatching { LocalDate.parse(raw) }.isSuccess
}

/**
 * The grade whitelist of the price library in a backup.
 *
 * The library stores grade **codes**, so the whitelist is [FuelGrades.ALL]; judging against the label map used to block every
 * price row in the backup, showing as "restore complete: N records, 0 prices" even though the file was intact.
 */
internal fun isValidPriceGrade(raw: String): Boolean = FuelGrades.isValid(raw)

/**
 * Legal price range for the price library in a backup.
 *
 * `0.0` must pass: when the source gives no price for a grade, the syncer writes `0.0` itself (marked isStranded).
 * A form legal in the library, if judged illegal on restore, produces an account that does not add up like "backup 2857, only 2847 back".
 * Negative values, outliers above 99 and NaN are still rejected.
 */
internal fun isValidPriceValue(v: Double): Boolean = v.isFinite() && v >= 0.0 && v <= 99.0
