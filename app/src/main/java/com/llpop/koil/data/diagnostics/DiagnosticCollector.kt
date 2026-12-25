package com.llpop.koil.data.diagnostics

import android.content.Context
import android.os.Build
import com.llpop.koil.BuildConfig
import com.llpop.koil.data.local.dao.DiagnosticTotals
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.data.sync.SyncConfig
import com.llpop.koil.util.AppClock
import com.llpop.koil.util.CrashReporter
import kotlinx.coroutines.flow.first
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
) {

    suspend fun build(): String = assembleReport(read()).render()

    private suspend fun read(): DiagnosticReadings {
        val metrics = context.resources.displayMetrics
        val density = metrics.density.takeIf { it > 0f } ?: 1f
        // Read once: the account value feeds both the comparison and the state rule
        val username = settings.syncUsername.first()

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
    crashes = DiagnosticReport.crashHeads(readings.crashEntries),
    crashTotal = readings.crashEntries.size,
)

// Formatted against AppClock's zone, the same source of "now" everything else in the app uses, so a report cannot
// disagree with the timestamps shown elsewhere
private fun formatTimestamp(millis: Long, pattern: String): String =
    DateTimeFormatter.ofPattern(pattern, Locale.US)
        .withZone(AppClock.zone())
        .format(java.time.Instant.ofEpochMilli(millis))
