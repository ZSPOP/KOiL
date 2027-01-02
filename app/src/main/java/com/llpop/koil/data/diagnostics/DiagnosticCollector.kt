package com.llpop.koil.data.diagnostics

import android.content.Context
import android.os.Build
import com.llpop.koil.BuildConfig
import com.llpop.koil.data.local.dao.DiagnosticTotals
import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.oil.CN_ZONE
import com.llpop.koil.data.oil.EiaProbe
import com.llpop.koil.data.oil.FuelGrades
import com.llpop.koil.data.oil.OilPriceDateUtil
import com.llpop.koil.data.oil.Provinces
import com.llpop.koil.data.oil.windowYearFromEffective
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.data.sync.SyncConfig
import com.llpop.koil.util.AppClock
import com.llpop.koil.util.CrashReporter
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Collects the device-side facts that [DiagnosticReport] renders.
 *
 * Kept apart from the renderer on purpose: this half touches the platform (Build, display metrics, DataStore, Room,
 * the crash log) and cannot run off-device, while the renderer holds every redaction rule and is unit tested.
 *
 * What is read here and nowhere else: the database is asked for counts and bounds, never rows; each credential is
 * reduced to one of three states ([DiagnosticReport.CredentialState]) and the value itself is dropped as soon as it
 * has been looked at, before anything is formatted. Nothing here decrypts, so no plaintext secret is ever produced.
 *
 * Reading and assembling are split: this class only fills [DiagnosticReadings], and [assembleReport] turns readings into
 * the renderer's input. The assembly half needs no Context, so the wiring -- which stored value feeds which row -- is
 * unit tested instead of being trusted because it compiled.
 */
class DiagnosticCollector(
    private val context: Context,
    private val settings: AppSettings,
    private val records: KOiLRecordDao,
    private val priceDao: KOiLPriceDao,
) {

    suspend fun build(): String = assembleReport(read()).render()

    private suspend fun read(): DiagnosticReadings {
        val metrics = context.resources.displayMetrics
        val density = metrics.density.takeIf { it > 0f } ?: 1f
        // Read once: the account value feeds both the comparison and the state rule
        val username = settings.syncUsername.first()

        // —— Price-library window calendar, read-only diagnostic snapshot (mirrors the light-stage resolution) ——
        val today = AppClock.todayIn(CN_ZONE).toString()
        val calendar = settings.priceDbAdjustDates.first()
            .split(",").map { it.trim() }.filter { it.isNotBlank() }
        // The prev archive may hold an effective day written by an older build: accept it only when it is a genuine
        // authoritative window day, mirroring the status engine and add feed.
        val prevArchive = OilPriceDateUtil.normalize(settings.priceDbPrevNextAdjustment.first())
            ?.takeIf { it in calendar }
        val nextArchive = OilPriceDateUtil.normalize(settings.priceDbNextAdjustment.first())
        val lastWindowChecked = OilPriceDateUtil.normalize(settings.priceDbLastWindowChecked.first())
        val probe = EiaProbe.decode(settings.eiaProbe.first())
        val latestSettled = priceDao.maxDateUpTo(today) ?: ""
        val allStoredEff = priceDao.distinctEffectiveDates().sorted()
        val storedEffDates = allStoredEff.takeLast(5)
        val strandedCount = priceDao.countStranded()
        // Per-grade and per-province row/period coverage: reveals whether the nationwide back-fill thinned every
        // province or only the home one, without reading individual rows.
        val gradeCounts = priceDao.gradeRowCounts()
            .map { "${it.grade}:${it.rowCount}" }
            .sorted()
        val provinceCoverage = priceDao.provinceDateCounts()
            .sortedBy { it.province }
            .map { "${it.province}:${it.dateCount}" }
        // Distinct effective days grouped by the policy year that owns the window (effective − 1 day).
        // Exposes how many rounds actually landed in last year when the fresh-install seeding only writes the current year's basis.
        val yearCounts = allStoredEff
            .mapNotNull { windowYearFromEffective(it) }
            .groupingBy { it }.eachCount()
            .toSortedMap()
            .map { "${it.key}:${it.value}" }
        val baseDate = priceDao.getLatestNonStrandedEffectiveDate()
        // Same precedence as PriceDbStatusEngine's light stage: prev archive → last past calendar day → next − 14 → last checked.
        // The calendar's most recent past window wins when it is newer than the stored prev archive (stale rolling chain),
        // mirroring the engine so the diagnostic snapshot never diverges from what the UI judges.
        val calendarPast = calendar.lastOrNull { it < today }
        val adjustWindow = when {
            calendarPast != null && (prevArchive == null || calendarPast > prevArchive) -> calendarPast
            prevArchive != null -> prevArchive
            calendarPast != null -> calendarPast
            else -> nextArchive?.let {
                runCatching { LocalDate.parse(it).minusDays(14).toString() }.getOrNull()
            } ?: lastWindowChecked
        }
        val adjustEff = adjustWindow?.let {
            runCatching { LocalDate.parse(it).plusDays(1).toString() }.getOrNull()
        }
        val home = settings.defaultProvince.first().takeIf { it in Provinces.ALL } ?: Provinces.ALL[0]
        val homeGradeEffDates = priceDao.getByProvinceGrade(home, FuelGrades.GAS92)
            .map { it.effectiveDate }.distinct().sorted().takeLast(10)
        val w1Row = when {
            adjustEff == null -> "n/a"
            priceDao.getPrice(home, FuelGrades.GAS92, adjustEff) != null -> "present"
            else -> "missing"
        }

        return DiagnosticReadings(
            generatedAtMillis = AppClock.millis(),
            versionName = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            buildType = BuildConfig.BUILD_TYPE,
            model = Build.MODEL.orEmpty(),
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            widthPx = metrics.widthPixels,
            heightPx = metrics.heightPixels,
            widthDp = (metrics.widthPixels / density).toInt(),
            heightDp = (metrics.heightPixels / density).toInt(),
            densityDpi = metrics.densityDpi,
            languageTag = Locale.getDefault().toLanguageTag(),
            totals = records.diagnosticTotals(),
            urlOrDefault = settings.syncUrl.first(),
            defaultUrl = AppSettings.DEFAULT_SYNC_URL,
            username = username,
            usernameEverSet = settings.syncUsernameEverSet.first(),
            usernameIsBuiltIn = SyncConfig.isBuiltInUsername(username),
            passwordStored = settings.syncAppPassword.first(),
            passwordEverSet = settings.syncPasswordEverSet.first(),
            eiaKeyOrDefault = settings.eiaApiKey.first(),
            defaultEiaKey = AppSettings.DEFAULT_EIA_API_KEY,
            syncEnabled = settings.syncEnabled.first(),
            lastPushAt = settings.syncLastPushAt.first(),
            oilCalendarCount = calendar.size,
            oilCalendarFirst = calendar.firstOrNull(),
            oilCalendarLast = calendar.lastOrNull(),
            oilPrevArchive = prevArchive,
            oilNextArchive = nextArchive,
            oilAnchorSource = settings.priceDbLastAnchorSource.first().ifBlank { null },
            oilProbeStatus = probe?.status?.name,
            oilProbeDataDate = probe?.dataDate,
            oilProbeSampleDays = probe?.sampleDays,
            oilProbeIncHttp = probe?.incHttp,
            oilProbeIncPoints = probe?.incPoints,
            oilProbeIncReleaseRaw = probe?.incReleaseRaw,
            oilProbeIncReleaseValidated = probe?.incReleaseValidated,
            oilBaseDate = baseDate,
            oilLatestSettled = latestSettled.ifBlank { null },
            oilStoredEffDates = storedEffDates,
            oilStrandedCount = strandedCount,
            oilGradeCounts = gradeCounts,
            oilProvinceCoverage = provinceCoverage,
            oilYearCounts = yearCounts,
            oilHomeProvince = home,
            oilHomeGradeEffDates = homeGradeEffDates,
            oilAdjustWindow = adjustWindow,
            oilAdjustEff = adjustEff,
            oilW1Row = w1Row,
            crashEntries = CrashReporter.readEntries(context),
        )
    }
}

/**
 * Everything the collector reads, as plain values.
 *
 * Exists so the step after reading -- deciding which value becomes which row -- can be exercised without a device,
 * Room, DataStore or the crash log.
 */
internal data class DiagnosticReadings(
    val generatedAtMillis: Long,
    val versionName: String,
    val versionCode: Int,
    val buildType: String,
    val model: String,
    val androidRelease: String,
    val sdkInt: Int,
    val widthPx: Int,
    val heightPx: Int,
    val widthDp: Int,
    val heightDp: Int,
    val densityDpi: Int,
    val languageTag: String,
    val totals: DiagnosticTotals,
    /** The WebDAV address as the settings flow reports it, default substituted for a blank slot */
    val urlOrDefault: String,
    val defaultUrl: String,
    /** Raw stored account; blank means either "never set" or "cleared", told apart by [usernameEverSet] */
    val username: String,
    val usernameEverSet: Boolean,
    /** Whether [username] equals the built-in account */
    val usernameIsBuiltIn: Boolean,
    /** Raw stored password, possibly ciphertext; never decrypted */
    val passwordStored: String,
    val passwordEverSet: Boolean,
    /** The EIA key as the settings flow reports it, default substituted for an absent entry */
    val eiaKeyOrDefault: String,
    val defaultEiaKey: String,
    val syncEnabled: Boolean,
    val lastPushAt: Long,
    val oilCalendarCount: Int,
    val oilCalendarFirst: String?,
    val oilCalendarLast: String?,
    val oilPrevArchive: String?,
    val oilNextArchive: String?,
    val oilAnchorSource: String?,
    val oilProbeStatus: String?,
    val oilProbeDataDate: String?,
    val oilProbeSampleDays: Int?,
    val oilProbeIncHttp: Int? = null,
    val oilProbeIncPoints: Int? = null,
    val oilProbeIncReleaseRaw: String? = null,
    val oilProbeIncReleaseValidated: String? = null,
    val oilBaseDate: String?,
    val oilLatestSettled: String?,
    val oilStoredEffDates: List<String>,
    val oilStrandedCount: Int,
    val oilGradeCounts: List<String>,
    val oilProvinceCoverage: List<String>,
    val oilYearCounts: List<String>,
    val oilHomeProvince: String,
    val oilHomeGradeEffDates: List<String>,
    val oilAdjustWindow: String?,
    val oilAdjustEff: String?,
    val oilW1Row: String,
    val crashEntries: List<String>,
)

/** Turns readings into the renderer's input. Pure, so the wiring is testable. */
internal fun assembleReport(readings: DiagnosticReadings): DiagnosticReport.Input = DiagnosticReport.Input(
    generatedAt = formatTimestamp(readings.generatedAtMillis, "yyyy-MM-dd HH:mm:ss"),
    versionName = readings.versionName,
    versionCode = readings.versionCode,
    buildType = readings.buildType,
    model = readings.model,
    androidRelease = readings.androidRelease,
    sdkInt = readings.sdkInt,
    widthPx = readings.widthPx,
    heightPx = readings.heightPx,
    widthDp = readings.widthDp,
    heightDp = readings.heightDp,
    densityDpi = readings.densityDpi,
    languageTag = readings.languageTag,
    recordCount = readings.totals.count,
    earliestDate = readings.totals.earliest,
    latestDate = readings.totals.latest,
    monthCount = readings.totals.months,
    // The rules live in DiagnosticCredentials, where they have their own tests; this only routes each stored value
    webdavUrl = DiagnosticCredentials.url(readings.urlOrDefault, readings.defaultUrl),
    webdavAccount = DiagnosticCredentials.account(
        stored = readings.username,
        everSet = readings.usernameEverSet,
        isBuiltIn = readings.usernameIsBuiltIn,
    ),
    webdavPassword = DiagnosticCredentials.password(
        stored = readings.passwordStored,
        everSet = readings.passwordEverSet,
    ),
    eiaKey = DiagnosticCredentials.eiaKey(readings.eiaKeyOrDefault, readings.defaultEiaKey),
    syncEnabled = readings.syncEnabled,
    lastPushAt = readings.lastPushAt.takeIf { it > 0 }?.let { formatTimestamp(it, "yyyy-MM-dd HH:mm") },
    oilCalendarCount = readings.oilCalendarCount,
    oilCalendarFirst = readings.oilCalendarFirst,
    oilCalendarLast = readings.oilCalendarLast,
    oilPrevArchive = readings.oilPrevArchive,
    oilNextArchive = readings.oilNextArchive,
    oilAnchorSource = readings.oilAnchorSource,
    oilProbeStatus = readings.oilProbeStatus,
    oilProbeDataDate = readings.oilProbeDataDate,
    oilProbeSampleDays = readings.oilProbeSampleDays,
    oilProbeIncHttp = readings.oilProbeIncHttp,
    oilProbeIncPoints = readings.oilProbeIncPoints,
    oilProbeIncReleaseRaw = readings.oilProbeIncReleaseRaw,
    oilProbeIncReleaseValidated = readings.oilProbeIncReleaseValidated,
    oilBaseDate = readings.oilBaseDate,
    oilLatestSettled = readings.oilLatestSettled,
    oilStoredEffDates = readings.oilStoredEffDates,
    oilStrandedCount = readings.oilStrandedCount,
    oilGradeCounts = readings.oilGradeCounts,
    oilProvinceCoverage = readings.oilProvinceCoverage,
    oilYearCounts = readings.oilYearCounts,
    oilHomeProvince = readings.oilHomeProvince,
    oilHomeGradeEffDates = readings.oilHomeGradeEffDates,
    oilAdjustWindow = readings.oilAdjustWindow,
    oilAdjustEff = readings.oilAdjustEff,
    oilW1Row = readings.oilW1Row,
    crashes = DiagnosticReport.crashHeads(readings.crashEntries),
    crashTotal = readings.crashEntries.size,
)

// Formatted against AppClock's zone, the same source of "now" everything else in the app uses, so a report cannot
// disagree with the timestamps shown elsewhere
private fun formatTimestamp(millis: Long, pattern: String): String =
    DateTimeFormatter.ofPattern(pattern, Locale.US)
        .withZone(AppClock.zone())
        .format(java.time.Instant.ofEpochMilli(millis))
