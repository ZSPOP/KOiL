package com.llpop.koil.data.sync

import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.domain.logic.DerivedCalculator
import com.llpop.koil.domain.logic.RecordValidator
import com.llpop.koil.util.AppClock
import com.llpop.koil.util.TimeFormats
import org.json.JSONArray
import org.json.JSONObject
import com.llpop.koil.data.oil.FuelGrades
import com.llpop.koil.data.oil.Provinces

/**
 * Cloud-sync backup codec (aligned with the §7.10 manual-backup JSON format):
 * - records: isomorphic to SettingsViewModel.exportBackup (derived fields included, recomputed locally after restoring)
 * - records carry isFullTank; older formats lacking it default to true (historical basis = everything counted as a full tank)
 * - meta: writes appVersion/exportTime; a file without meta is parsed and meta simply ignored
 * - sync scope: fuel records only (settings are not backed up or restored by cloud sync; a settings block in a cloud file
 *   is ignored on restore and never written back locally)
 *
 * Parse compatibility: org.json's opt* family — unknown fields are ignored and missing ones default, so every format version parses.
 */
object BackupCodec {

    /**
     * The backup format version written now.
     * v1: records only. v2: + `deleted: [{key, at}]` (deletion propagation).
     * The version is bumped not because "a field was added" but because the cloud-sync read path needs it to decide "can this round-trip losslessly" —
     * this release cannot read a v2 snapshot's deleted, and it must admit it cannot, or writing back would silently erase deletions.
     */
    const val BACKUP_VERSION = 2
    /** Format version of the manual backup (with a settings block); the file has a settings block and is routed by structure, unlike a cloud snapshot */
    const val MANUAL_BACKUP_VERSION = 1

    /**
     * Version routing basis: an explicitly written version must be readable for validation; an older format without version is parsed loosely.
     * Compatibility set 1..3: earlier snapshots lack isFullTank and parse with the default true, so historical backups still restore.
     */
    fun isKnownBackupVersion(v: Int): Boolean = v in 1..3

    /** The fixed cloud file name (locating "the latest backup" across devices; manual backups still use timestamped names) */
    const val CLOUD_FILE_NAME = "koil_backup.json"

    /** Tombstone window: only the last 180 days, at most 1000 entries (Jianguoyun's 500MB per file is ample, but deleted would grow unbounded) */
    private const val TOMBSTONE_WINDOW_MS = 180L * 24 * 60 * 60 * 1000
    private const val TOMBSTONE_MAX = 1000
    private const val ONE_DAY_MS = 24L * 60 * 60 * 1000

    /**
     * A cloud deletion marker. `at` supports "the latest of several deletions of one key" and window trimming.
     * Every write must pass through [clampAt]: a device with a future clock would otherwise win every merge forever.
     */
    data class DeletedEntry(val key: String, val at: Long)

    /** `at` clamp: never later than now+1d (tolerating a device slightly ahead without granting it a permanent advantage) */
    fun clampAt(at: Long, now: Long = AppClock.millis()): Long =
        if (at > now + ONE_DAY_MS) now + ONE_DAY_MS else if (at < 0) now else at

    /**
     * Trimming basis for deletion markers: **the input is already a de-duplicated Map** (max per key is taken in [parse]'s deletedMap)
     * → clamp each at → drop those outside the window → keep only the latest N when over the limit.
     *
     * The emitted JSON and the local cache must go through the **same** function: trimming the JSON alone leaves out-of-window keys in the cache
     * that are trimmed every time and come back unchanged next time — an endless cycle that never writes out and never frees them.
     */
    fun pruneTombstones(
        deleted: Map<String, Long>,
        now: Long = AppClock.millis(),
    ): Map<String, Long> =
        deleted.entries
            .associate { it.key to clampAt(it.value, now) }
            .filterValues { it >= now - TOMBSTONE_WINDOW_MS }
            .entries
            .sortedByDescending { it.value }
            .take(TOMBSTONE_MAX)
            .associateTo(LinkedHashMap()) { it.key to it.value }

    /** One parsed record (one-to-one with KOiLRecordEntity's fields; id is not transferred across devices) */
    data class RecordData(
        val reoilDate: String,
        val mileage: Double,
        val oilAmount: Double,
        val payableAmount: Double,
        val actualAmount: Double,
        val oilPrice: Double? = null,
        val oilGrade: String? = null,
        val province: String? = null,
        val source: String? = null,
        /** Full-tank flag: earlier backup formats lack it and it defaults to true */
        val isFullTank: Boolean = true,
    ) {
        fun toEntity(): KOiLRecordEntity = KOiLRecordEntity(
            reoilDate = reoilDate,
            mileage = mileage,
            oilAmount = oilAmount,
            payableAmount = payableAmount,
            actualAmount = actualAmount,
            oilPrice = oilPrice,
            oilGrade = oilGrade,
            province = province,
            source = source,
            isFullTank = isFullTank,
        )
    }

    // ===== Build =====

    /**
     * org.json throws JSONException on NaN/Infinity, and one dirty record would make every cloud push fail forever.
     * Non-finite values are written as JSONObject.NULL and the restoring side skips the row per RecordValidator, instead of failing the whole backup.
     */
    private fun JSONObject.putFinite(name: String, value: Double?): JSONObject {
        put(name, value?.takeIf { it.isFinite() } ?: JSONObject.NULL)
        return this
    }

    /**
     * Builds the full backup JSON (records ascending by reoilDate, derived fields distance/oilDays/oilConsumption/costPerKm/isFullTank included).
     * Fuel records only, no settings (cloud-sync scope = record data).
     * The derived basis goes through [DerivedCalculator] (full-tank interval basis, consistent with the overview page);
     * distance/oilDays keep the adjacent-segment basis; the derivation needs ascending order, so the function sorts internally and the caller need not (M-21).
     */
    fun buildBackup(
        records: List<KOiLRecordEntity>,
        appVersion: String,
        deleted: List<DeletedEntry> = emptyList(),
    ): String {
        val now = AppClock.millis()
        // De-duplicate by key taking max → trim the window → then a push can "remove them all at once" and the file does not grow unbounded
        val deduped = pruneTombstones(deleted.associate { it.key to it.at }, now)
            .map { (key, at) -> DeletedEntry(key, at) }
        val deletedArr = JSONArray()
        deduped.forEach { deletedArr.put(JSONObject().put("key", it.key).put("at", it.at)) }
        val recordsArr = JSONArray()
        // The same calculator as the overview / CSV export: consumption and cost per km are only produced for closed full-tank intervals (null for a half tank),
        // and abnormalPct is 0 (it only affects the status verdict, not the derived numbers)
        val derived = DerivedCalculator.compute(records, 0.0)
        for (d in derived) {
            val r = d.record
            val distance = d.distance
            recordsArr.put(
                JSONObject()
                    .put("date", r.reoilDate)
                    .putFinite("mileage", r.mileage)
                    .putFinite("oilAmount", r.oilAmount)
                    .putFinite("payableAmount", r.payableAmount)
                    .putFinite("actualAmount", r.actualAmount)
                    .putFinite("oilPrice", r.oilPrice)
                    .put("oilGrade", r.oilGrade ?: JSONObject.NULL)
                    .put("province", r.province ?: JSONObject.NULL)
                    .put("source", r.source ?: JSONObject.NULL)
                    .putFinite("distance", distance)
                    .put("oilDays", d.oilDays ?: JSONObject.NULL)
                    .putFinite("oilConsumption", d.oilConsumption)
                    .putFinite("costPerKm", d.costPerKm)
                    .put("isFullTank", r.isFullTank)
            )
        }

        val backup = JSONObject()
            .put("version", BACKUP_VERSION)
            .put("exportTime", TimeFormats.second())
            .put("recordCount", records.size)
            .put("records", recordsArr)
            .put("deleted", deletedArr)
            .put(
                "meta", JSONObject()
                    .put("appVersion", appVersion)
                    .put("app", "KOiL")
            )
        return backup.toString()
    }

    /**
     * Whether two backup texts have identical **content**.
     *
     * A raw string comparison does not work: [buildBackup] writes the current second-precision exportTime every time, and two pushes are at least
     * 30s apart due to the rate gate, so byte comparison would never be equal — the skip-PUT branch would become dead code.
     * exportTime, which necessarily changes on every build, is excluded, and the remaining fields are compared after sorting by key.
     *
     * A parse failure is always "not identical": better to upload once too often than to treat different content as the same and skip it.
     */
    fun sameContent(a: String, b: String): Boolean {
        if (a == b) return true
        return try {
            canonical(JSONObject(a)) == canonical(JSONObject(b))
        } catch (_: Exception) {
            false
        }
    }

    /** Fields that change on every build and take no part in the content comparison */
    private val VOLATILE_FIELDS = setOf("exportTime")

    /** Normalisation: objects sorted by key with volatile fields removed; arrays keep their order (records are already ascending by date) */
    private fun canonical(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> value.keys().asSequence()
            .filter { it !in VOLATILE_FIELDS }
            .sorted()
            .joinToString(",", "{", "}") { JSONObject.quote(it) + ":" + canonical(value.opt(it)) }
        is JSONArray -> (0 until value.length()).joinToString(",", "[", "]") { canonical(value.opt(it)) }
        is String -> JSONObject.quote(value)
        else -> value.toString()   // Boolean / numeric: toString suffices and both sides share the source
    }

    // ===== Parse =====

    /**
     * Android org.json's optString() returns the string "null" for an explicit JSONObject.NULL,
     * so isNull() must be consulted first to separate "missing / explicit null / a real string". fallback is used only when source is missing.
     */
    private fun JSONObject.optNullableString(name: String, fallback: String? = null): String? {
        // Android org.json's isNull() is also true for a "missing field", so has() must be consulted first
        if (!has(name)) return fallback
        if (isNull(name)) return null
        // A backup with the string "null" written in must be normalised too (hand-built JSON produces that)
        return optString(name, fallback ?: "").takeIf { it.isNotEmpty() && it != "null" }
    }

    /**
     * Nullable Double fields: a missing key / explicit null / non-finite value all return null.
     * oilPrice used to test emptiness with isNull() directly — correct by accident (isNull is also true when missing),
     * but inconsistent with optNullableString's has() discipline; everything goes through the helper and call sites keep only the domain check (> 0).
     */
    private fun JSONObject.optNullableDouble(name: String): Double? {
        if (!has(name)) return null
        if (isNull(name)) return null
        return optDouble(name, Double.NaN).takeIf { it.isFinite() }
    }

    /** Parse result: cloud row count (dirty rows included) + validated records + backup version (null when missing/invalid). Produced in one parse so a large JSON is not parsed twice. */
    data class ParseResult(
        val total: Int,
        val records: List<RecordData>,
        val version: Int? = null,
        /** v1 snapshots read as an empty set; multiple rows for one key keep the latest at */
        val deleted: List<DeletedEntry> = emptyList(),
    )

    /** Length of the parsed records array (the cloud row count, for errors = total - parsed) */
    fun countRecords(jsonText: String): Int {
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return 0
        return root.optJSONArray("records")?.length() ?: 0
    }

    /** Parses the records array of a backup JSON; returns an empty list on parse failure (the caller treats it as an empty database / format error) */
    fun parseRecords(jsonText: String): List<RecordData> = parse(jsonText).records

    /**
     * Structural self-check: can this text be recognised as a backup file at all (regardless of record validity).
     *
     * It must be separate from [parse]: [parse] is the "never throws" lenient parse (bad JSON / missing fields degrade to 0 records),
     * but "0 records" and "cannot be read" are opposites in sync — the former is an empty backup that may be overwritten, the latter is someone else's data
     * (an error page, a truncated file, another format) that is gone once overwritten. Treating both as 0 records is "unknown error as empty set".
     */
    fun looksLikeBackup(jsonText: String): Boolean {
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return false
        // There must be at least a records array: a legal empty backup is records: [], not a file without that key
        return root.has("records") && root.optJSONArray("records") != null
    }

    /**
     * One parse: the total count and the validated records. Validation basis — the date must be a real yyyy-MM-dd,
     * mileage/volume positive, amount non-negative and finite, with sensible upper bounds: a cloud file may be hand-corrupted or produced by another version,
     * and a dirty value entering the database pollutes the whole derived chain (consumption, cost per km and the abnormality verdict all use adjacent-record differences).
     */
    fun parse(jsonText: String): ParseResult {
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return ParseResult(0, emptyList())
        val arr = root.optJSONArray("records") ?: return ParseResult(0, emptyList())
        // A version must be readable if it is writable (M-05): exposed to the caller for format routing; missing or invalid reads as null (lenient basis)
        val version = root.takeIf { it.has("version") }?.optInt("version", -1)?.takeIf { it >= 0 }
        val out = ArrayList<RecordData>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val date = o.optString("date")
            val mileage = o.optDouble("mileage", Double.NaN)
            val oilAmount = o.optDouble("oilAmount", Double.NaN)
            val actual = o.optDouble("actualAmount", Double.NaN)
            val payable = o.optDouble("payableAmount", actual)
            if (!RecordValidator.isValidRecord(date, mileage, oilAmount, payable, actual)) continue
            out.add(
                RecordData(
                    reoilDate = date,
                    mileage = mileage,
                    oilAmount = oilAmount,
                    payableAmount = payable,
                    actualAmount = actual,
                    oilPrice = o.optNullableDouble("oilPrice")?.takeIf { it > 0 },
                    // Backups made before the i18n pass carry display names (Guangdong / 92 RON): normalise them to storage codes
                    oilGrade = o.optNullableString("oilGrade")?.let { FuelGrades.normalize(it) ?: it },
                    province = o.optNullableString("province")?.let { Provinces.fromApiName(it) ?: Provinces.normalize(it) ?: it },
                    source = o.optNullableString("source", "cloud_sync"),
                    // An older format without this field: default true; only an explicit false or a negative marker counts as not full, and an invalid value also defaults
                    isFullTank = if (o.has("isFullTank") && !o.isNull("isFullTank")) o.optBoolean("isFullTank", true) else true,
                )
            )
        }
        // De-duplicate by key taking max: two rows for one key (at=100, at=200) parse into one with at=200,
        // so a removal can take them all at once instead of removing one and missing another
        val deletedMap = HashMap<String, Long>()
        root.optJSONArray("deleted")?.let { dArr ->
            for (i in 0 until dArr.length()) {
                val o = dArr.optJSONObject(i) ?: continue
                val key = o.optString("key").takeIf { it.isNotBlank() } ?: continue
                // A missing at (hand-edited, or produced by a recovery tool) used to read as 0 → trimmed by the window the next second → the deletion silently vanished.
                // Default to now: propagating with the current time is better than losing this deletion.
                val rawAt = o.optLong("at", 0L)
                val at = clampAt(if (rawAt <= 0L) AppClock.millis() else rawAt)
                val prev = deletedMap[key]
                if (prev == null || at > prev) deletedMap[key] = at
            }
        }
        return ParseResult(arr.length(), out, version, deletedMap.map { DeletedEntry(it.key, it.value) })
    }

    // The validation basis is provided uniformly by domain.logic.RecordValidator (shared by CSV / manual backup / cloud backup)
}
