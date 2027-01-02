package com.llpop.koil.data.settings

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.datastore.core.DataStore
import com.llpop.koil.data.sync.RecordMerger
import com.llpop.koil.util.AppClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import com.llpop.koil.data.oil.Provinces
import java.io.File

/**
 * One Preferences DataStore per file path, shared by every caller in the same process.
 *
 * A plain `preferencesDataStore` delegate caches its instance forever, including the first Context's filesDir. Under
 * Robolectric each test method gets a fresh filesDir and deletes it afterwards, so a cached store would keep pointing
 * at a deleted directory; in the shared test JVM that left one store's write actor stuck with seven queued updates and
 * blocked every later edit. Keys are resolved file paths, and entries whose data directory has disappeared are
 * cancelled and dropped on the next lookup. Production has one stable filesDir, so pruning never fires there and the
 * cache stays equivalent to the previous process-wide singleton.
 */
internal object KoilDataStores {
    private class Entry(
        val file: File,
        val store: DataStore<Preferences>,
        val scope: CoroutineScope,
    )

    private val lock = Any()
    private val stores = HashMap<String, Entry>()

    fun preferences(context: Context, name: String): DataStore<Preferences> {
        val file = context.applicationContext.preferencesDataStoreFile(name)
        val path = file.absolutePath
        synchronized(lock) {
            dropDeletedDirectories()
            return stores[path]?.store ?: createEntry(file, path)
        }
    }

    private fun createEntry(file: File, path: String): DataStore<Preferences> {
        file.parentFile?.mkdirs()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = PreferenceDataStoreFactory.create(produceFile = { file }, scope = scope)
        stores[path] = Entry(file, store, scope)
        return store
    }

    private fun dropDeletedDirectories() {
        val iterator = stores.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next().value
            if (entry.file.parentFile?.isDirectory != true) {
                entry.scope.cancel()
                iterator.remove()
            }
        }
    }

    @VisibleForTesting
    internal fun clearForTest() {
        synchronized(lock) {
            stores.values.forEach { it.scope.cancel() }
            stores.clear()
        }
    }
}

private val Context.KOiLDataStore: DataStore<Preferences>
    get() = KoilDataStores.preferences(this, "KOiL_settings")

/**
 * **The cloud-sync app password lives in its own file**, isolated from the main settings file:
 * credentials never share storage with theme, province, threshold and other ordinary settings; reads and clears use a separate path.
 * System auto-backup is disabled; data is handled only by the user's explicit backup export or WebDAV sync.
 */
private val Context.KOiLSecretStore: DataStore<Preferences>
    get() = KoilDataStores.preferences(this, "KOiL_secret")

/**
 * DataStore's `data` re-emits the whole Preferences snapshot on **any** key change, and `map` alone does not filter duplicates,
 * so "changing one unrelated setting" wakes all 48 subscribers (AddViewModel has about 12 collectors, one of which,
 * priceDbNextAdjustment, also runs DataStore + DB queries; the settings page has 13 collectAsState calls;
 * the overview page's abnormalThreshold triggers a full derived recompute).
 *
 * Every map is therefore followed by distinctUntilChanged(): only a real change goes downstream, so the subscriber count cannot inflate the cost of a write.
 */
private fun <T> Flow<Preferences>.distinctValue(transform: (Preferences) -> T): Flow<T> =
    map(transform).distinctUntilChanged()

/**
 * App settings (mirrors the 14 KOiL-prefixed keys in the Web app's localStorage;
 * docs §17.6: plain key-value pairs go to DataStore Preferences, only business tables go to Room).
 */
class AppSettings(private val context: Context) {

    enum class ThemeMode { SYSTEM, LIGHT, DARK }

    enum class Language { SYSTEM, ZH_CN, ZH_TW, EN }

    companion object {
        /** Default floating navigation style: the first UI frame must reference this same constant, otherwise it flashes another style */
        const val DEFAULT_FLOATING_BAR_STYLE = "ios_like"

        private val KEY_THEME_MODE = stringPreferencesKey("KOiL-theme-mode")
        private val KEY_LANGUAGE = stringPreferencesKey("KOiL-language")
        private val KEY_SUMMARY_RANGE = stringPreferencesKey("KOiL-summary-range")
        private val KEY_DEFAULT_PROVINCE = stringPreferencesKey("KOiL-default-province")
        private val KEY_DEFAULT_OIL_GRADE = stringPreferencesKey("KOiL-default-oil-grade")
        private val KEY_TANK_CAPACITY = floatPreferencesKey("KOiL-tank-capacity")
        private val KEY_KEEP_LAST_GRADE = booleanPreferencesKey("KOiL-keep-last-grade")
        private val KEY_ABNORMAL_THRESHOLD = doublePreferencesKey("KOiL-abnormal-threshold")
        private val KEY_PRICE_ALERT = booleanPreferencesKey("KOiL-price-alert")
        private val KEY_ADD_MONTH_SPEND = booleanPreferencesKey("KOiL-add-month-spend")
        private val KEY_MONTH_SPEND_LAST_NOTIFIED = stringPreferencesKey("KOiL-month-spend-last-notified")
        private val KEY_NOTIFY = booleanPreferencesKey("KOiL-notify")
        private val KEY_PRICE_LAST_NOTIFIED_DATE = stringPreferencesKey("KOiL-price-last-notified-date")
        private val KEY_NOTIFY_UPDATE_TAG = stringPreferencesKey("KOiL-notify-update-tag")
        private val KEY_NOTIFY_UPDATE_AT = longPreferencesKey("KOiL-notify-update-at")
        private val KEY_PRICE_LAST_WINDOW_REMINDED = stringPreferencesKey("KOiL-price-last-window-reminded")
        // De-duplication for the "takes effect at 24:00 tonight" reminder on window day (tagged by window date)
        private val KEY_PRICE_LAST_WINDOW_DAY_REMINDED = stringPreferencesKey("KOiL-price-last-window-day-reminded")
        // Latest sync-source snapshot (for the settings page's multi-source consistency display)
        private val KEY_PRICE_DB_LAST_SOURCES = stringPreferencesKey("KOiL-price-db-last-sources")
        // Latest anchor-hit source (xxapi/abapi/ndrc/none)
        private val KEY_PRICE_DB_LAST_ANCHOR_SOURCE = stringPreferencesKey("KOiL-price-db-last-anchor-source")
        private val KEY_LOCATION_ENABLED = booleanPreferencesKey("KOiL-location-enabled")
        private val KEY_HAS_PROMPTED_LOCATION = booleanPreferencesKey("KOiL-has-prompted-location")
        private val KEY_PRICE_DB_AUTO_UPDATE = booleanPreferencesKey("KOiL-price-db-auto-update")
        private val KEY_DEVIATION_THRESHOLD = doublePreferencesKey("KOiL-deviation-threshold")
        private val KEY_PRICE_DB_CACHE = stringPreferencesKey("KOiL-price-db-cache")
        /** Latest sync entries (JSON array, newest first, retained for [SYNC_HISTORY_RETENTION_DAYS] natural days), used by the home card and the detail dialog */
        private val KEY_PRICE_DB_HISTORY = stringPreferencesKey("KOiL-price-db-history")
        /** Hard safety cap for the rolling seven-day history so repeated manual checks cannot grow DataStore without bound */
        const val PRICE_DB_HISTORY_MAX = 200
        // ---- Price-database sync state (mirrors the Web appConfig's koil_price_* keys) ----
        private val KEY_PRICE_DB_LAST_CHECK_AT = longPreferencesKey("KOiL-price-db-last-check-at")

        /** versionCode seen at the previous launch. A different value means the app was just upgraded, so startup must bypass the 8-hour throttle and verify once */
        private val KEY_LAST_RUN_VERSION_CODE = longPreferencesKey("KOiL-last-run-version-code")
        private val KEY_PRICE_DB_LAST_UPDATE_DATE = stringPreferencesKey("KOiL-price-db-last-update-date")
        private val KEY_PRICE_DB_INIT_AT = longPreferencesKey("KOiL-price-db-init-at")
        private val KEY_PRICE_DB_LAST_WINDOW = stringPreferencesKey("KOiL-price-db-last-window-checked")
        private val KEY_PRICE_DB_NEXT_ADJUSTMENT = stringPreferencesKey("KOiL-price-db-next-adjustment")
        private val KEY_PRICE_DB_PREV_ADJUSTMENT = stringPreferencesKey("KOiL-price-db-prev-adjustment")
        private val KEY_PRICE_DB_ADJUST_DATES = stringPreferencesKey("KOiL-price-db-adjust-dates")
        private const val PRICE_DB_ADJUST_DATES_YEAR_PREFIX = "KOiL-price-db-adjust-dates-year-"
        private val KEY_PRICE_DB_CALENDAR_FORMAT = stringPreferencesKey("KOiL-price-db-calendar-format")

        /**
         * Persisted schema version for the window-calendar cache.
         *
         * Bumped whenever the stored list's shape or the archived-year semantics change. A persisted calendar written by an
         * older build cannot be trusted as the active whitelist: the year check alone cannot tell an older one-year-scoped
         * projection apart from a current one, so a stale list would otherwise keep bypassing recompute after an upgrade.
         */
        internal const val PRICE_DB_CALENDAR_FORMAT = "2"
        // ---- Crude estimate (local fallback, no paid third-party forecast): EIA official Brent spot price, daily ----
        private val KEY_EIA_API_KEY = stringPreferencesKey("KOiL-eia-api-key")
        private val KEY_EIA_ENABLED = booleanPreferencesKey("KOiL-eia-enabled")
        private val KEY_EIA_PROBE = stringPreferencesKey("KOiL-eia-probe")
        private val KEY_EIA_LAST_SUCCESS = stringPreferencesKey("KOiL-eia-last-success")
        private val KEY_EIA_PROBE_SUCCEEDED_AT = longPreferencesKey("KOiL-eia-probe-succeeded-at")
        private val KEY_FORECAST_SNAPSHOT = stringPreferencesKey("KOiL-forecast-snapshot")
        private val KEY_FORECAST_SNAPSHOT_AT = longPreferencesKey("KOiL-forecast-snapshot-at")

        // ---- Cloud sync (Nutstore WebDAV: private data backup/restore, see docs/cloud-sync-design.md) ----
        private val KEY_SYNC_ENABLED = booleanPreferencesKey("KOiL-sync-enabled")
        private val KEY_SYNC_URL = stringPreferencesKey("KOiL-sync-url")
        private val KEY_SYNC_USERNAME = stringPreferencesKey("KOiL-sync-username")
        /** Whether an account was **ever set**, the same idea as the password marker: an empty store usually means "fall back to the built-in account", but "set then cleared" must stay empty, otherwise a cleared account silently reappears */
        private val KEY_SYNC_USERNAME_EVER_SET = booleanPreferencesKey("KOiL-sync-username-ever-set")
        // App password: Android Keystore ciphertext preferred, plaintext fallback when Keystore is unavailable (KOiL-sync-password-encrypted=false)
        private val KEY_SYNC_APP_PASSWORD = stringPreferencesKey("KOiL-sync-app-password")
        private val KEY_SYNC_PASSWORD_ENCRYPTED = booleanPreferencesKey("KOiL-sync-password-encrypted")
        /**
         * Whether an app password was ever set.
         *
         * It separates two look-alike cases: never set (may fall back to the built-in default password) versus
         * set and then cleared by the user (treated as a deliberate disable; the default must never be used to connect again).
         * A non-empty check cannot tell them apart, which is exactly why the old implementation treated "cleared" as "never set".
         */
        private val KEY_SYNC_PASSWORD_EVER_SET = booleanPreferencesKey("KOiL-sync-password-ever-set")
        private val KEY_SYNC_LAST_PUSH_AT = longPreferencesKey("KOiL-sync-last-push-at")
        private val KEY_SYNC_LAST_STATUS = stringPreferencesKey("KOiL-sync-last-status")
        private val KEY_SYNC_DELETED_KEYS = stringSetPreferencesKey("KOiL-sync-deleted-keys")
        /** Revival marker (written from PR ③; PR ②'s "cloud wins" has to clear it — the field lands early to avoid another migration) */
        private val KEY_SYNC_REVIVED_KEYS = stringSetPreferencesKey("KOiL-sync-revived-keys")
        /** Whether a cloud snapshot was ever pushed successfully (used for tombstone decisions; a missing key reads as false and the next successful push fills it in) */
        private val KEY_SYNC_EVER_CONFIGURED = booleanPreferencesKey("KOiL-sync-ever-configured")
        private val KEY_SYNC_VERIFIED_FP = stringPreferencesKey("KOiL-sync-verified-fp")
        private val KEY_SYNC_FIRST_PAIR_DONE = booleanPreferencesKey("KOiL-sync-first-pair-done")
        /**
         * Delete-history cache (key → at, serialized as a JSON array).
         *
         * Its only reason to exist: a v1 client that reads `deleted` wipes the whole block (it rebuilds the JSON).
         * So this device remembers the deletions it knows about and puts them back into the cloud on the next push —
         * "cache is empty" cannot mean "first time" (a device that never deleted anything also has an empty cache).
         */
        private val KEY_SYNC_DELETED_CACHE = stringPreferencesKey("KOiL-sync-deleted-cache")
        /** Last snapshot version this device pushed successfully; < 2 means v2 was never written and a repair merge is required */
        private val KEY_LAST_PUSHED_BACKUP_VERSION = intPreferencesKey("KOiL-last-pushed-backup-version")
        const val DEFAULT_SYNC_URL = "https://dav.jianguoyun.com/dav/KOiL/"

        // ---- App update checks (silent GitHub Releases query on cold start; 45-minute throttle plus a check on return to foreground; a new version puts a red dot on the settings entry) ----
        private val KEY_UPDATE_LATEST_TAG = stringPreferencesKey("KOiL-update-latest-tag")
        private val KEY_UPDATE_LAST_CHECK_AT = longPreferencesKey("KOiL-update-last-check-at")

        /** Timestamp of the latest failed check (0 = the latest one succeeded). It separates "failing all along" from "just checked, all good" */
        private val KEY_UPDATE_LAST_FAILED_AT = longPreferencesKey("KOiL-update-last-failed-at")

        /** Direct link to the latest APK (Gitee asset). The APK name carries the versionCode, which the app cannot compose on its own,
         *  so it is taken from the Release assets on every check. */
        private val KEY_UPDATE_APK_URL = stringPreferencesKey("KOiL-update-apk-url")

        /**
         * The **same release**, from the other source: a first-download fallback when the primary host dies before writing a byte.
         * Both sides carry the same CI-built file for the same tag, so either may serve the whole package.
         */
        private val KEY_UPDATE_APK_URL_ALT = stringPreferencesKey("KOiL-update-apk-url-alt")

        /** On-disk copy of the downloaded tag. `ApkUpdater.readyTag` is an in-memory variable that dies with the process,
         *  while the package under `updates/` is still there — without restoring it, a complete package is deleted and 6.7MB is re-downloaded. */
        private val KEY_UPDATE_READY_TAG = stringPreferencesKey("KOiL-update-ready-tag")

    // ---- Navigation bar (floating bar / style / mode) ----
        private val KEY_FLOATING_BOTTOM_BAR_STYLE = stringPreferencesKey("KOiL-floating-bottom-bar-style")
        private val KEY_BLUR_ENABLED = booleanPreferencesKey("KOiL-blur-enabled")
        private val KEY_PAGER_GESTURE_MODE = stringPreferencesKey("KOiL-pager-gesture-mode")
        private val KEY_PREDICTIVE_BACK = booleanPreferencesKey("KOiL-predictive-back")
        private val KEY_SWIPE_DISMISS = booleanPreferencesKey("KOiL-swipe-dismiss")
        /** Wide-screen navigation rail (GlassNavigationRail) expanded state, remembered across processes (same intent as the upstream reference `StorageKeys.NAV_RAIL_EXPANDED`) */
        private val KEY_NAV_RAIL_EXPANDED = booleanPreferencesKey("KOiL-nav-rail-expanded")

        const val DEFAULT_TANK_CAPACITY = 65f
        const val DEFAULT_ABNORMAL_THRESHOLD = 20.0   // Default abnormal-consumption threshold, 20% (user requirement)
        // Notification-permission first-request flag (recorded whether allowed or denied; asked once at startup — on Android 13+ a denial means the system never prompts again)
        private val KEY_NOTIFICATION_PERMISSION_REQUESTED = booleanPreferencesKey("KOiL-notification-permission-requested")
        const val DEFAULT_DEVIATION_THRESHOLD = 25.0
        /** EIA official free API key (registered by the user, built in as the default; editable in settings, replaceable if it ever stops working) */
        const val DEFAULT_EIA_API_KEY = "GkLpNbWtHq677CmtfR6qHz9hfqqTgnbpM9PGWnLf"
    }

    // ---- Theme (koil-theme-mode) ----
    val themeMode: Flow<ThemeMode> = context.KOiLDataStore.data.distinctValue { p ->
        when (p[KEY_THEME_MODE]) {
            "dark" -> ThemeMode.DARK
            "light" -> ThemeMode.LIGHT
            else -> ThemeMode.SYSTEM
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.KOiLDataStore.edit { p -> p[KEY_THEME_MODE] = mode.toPrefValue() }
    }

    // ---- Language (koil-language) ----
    val language: Flow<Language> = context.KOiLDataStore.data.distinctValue { p ->
        when (p[KEY_LANGUAGE]) {
            "zh-cn" -> Language.ZH_CN
            "zh-tw" -> Language.ZH_TW
            "en" -> Language.EN
            else -> Language.SYSTEM
        }
    }

    /**
     * Store the chosen language. This is the only place the language lives:
     * the UI renders through the Compose-side override, so nothing is written to the system per-app locale any more
     * (writing it restarted the Activity on the first switch, which showed up as a visible flash).
     */
    suspend fun setLanguage(lang: Language) {
        context.KOiLDataStore.edit { p -> p[KEY_LANGUAGE] = lang.toPrefValue() }
    }

    // ---- Summary range (koil-summary-range) ----
    val summaryRange: Flow<String> = context.KOiLDataStore.data.distinctValue { it[KEY_SUMMARY_RANGE] ?: "all" }
    suspend fun setSummaryRange(range: String) {
        context.KOiLDataStore.edit { it[KEY_SUMMARY_RANGE] = range }
    }

    // ---- Default province (koil-default-province) ----
    val defaultProvince: Flow<String> = context.KOiLDataStore.data.distinctValue {
        // Legacy installs stored the Chinese name; normalise it to the code on read so nothing downstream sees a name
        com.llpop.koil.data.oil.Provinces.normalize(it[KEY_DEFAULT_PROVINCE]) ?: "GD"
    }
    suspend fun setDefaultProvince(province: String) {
        val code = com.llpop.koil.data.oil.Provinces.normalize(province) ?: "GD"
        context.KOiLDataStore.edit { it[KEY_DEFAULT_PROVINCE] = code }
    }

    // ---- Default fuel grade (koil-default-oil-grade) ----
    val defaultOilGrade: Flow<String> = context.KOiLDataStore.data.distinctValue { it[KEY_DEFAULT_OIL_GRADE] ?: "92" }
    suspend fun setDefaultOilGrade(grade: String) {
        context.KOiLDataStore.edit { it[KEY_DEFAULT_OIL_GRADE] = grade }
    }

    // ---- Tank capacity (koil-tank-capacity, default 65L) ----
    val tankCapacity: Flow<Float> =
        context.KOiLDataStore.data.distinctValue { it[KEY_TANK_CAPACITY] ?: DEFAULT_TANK_CAPACITY }
    suspend fun setTankCapacity(capacity: Float) {
        context.KOiLDataStore.edit { it[KEY_TANK_CAPACITY] = capacity }
    }

    // ---- Keep the last grade (koil-keep-last-grade, on by default; the actual grade comes from the latest record, see AddViewModel) ----
    val keepLastGrade: Flow<Boolean> =
        context.KOiLDataStore.data.distinctValue { it[KEY_KEEP_LAST_GRADE] ?: true }
    suspend fun setKeepLastGrade(keep: Boolean) {
        context.KOiLDataStore.edit { it[KEY_KEEP_LAST_GRADE] = keep }
    }

    // ---- Abnormal-consumption threshold (koil-abnormal-threshold, default 20%) ----
    val abnormalThreshold: Flow<Double> =
        context.KOiLDataStore.data.distinctValue { it[KEY_ABNORMAL_THRESHOLD] ?: DEFAULT_ABNORMAL_THRESHOLD }
    suspend fun setAbnormalThreshold(pct: Double) {
        context.KOiLDataStore.edit { it[KEY_ABNORMAL_THRESHOLD] = pct }
    }

    // ---- Price-adjustment alert toggle (koil-price-alert) ----
    val priceAlert: Flow<Boolean> = context.KOiLDataStore.data.distinctValue { it[KEY_PRICE_ALERT] ?: true }
    suspend fun setPriceAlert(on: Boolean) {
        context.KOiLDataStore.edit { it[KEY_PRICE_ALERT] = on }
    }

    // ---- Entry-page monthly fuel-spend row (KOiL-add-month-spend, on by default) ----
    // A display toggle next to the price-adjustment alert: when off, the entry page drops the this-month / last-month fuel-spend card entirely.
    val addMonthSpend: Flow<Boolean> =
        context.KOiLDataStore.data.distinctValue { it[KEY_ADD_MONTH_SPEND] ?: true }
    suspend fun setAddMonthSpend(on: Boolean) {
        context.KOiLDataStore.edit { it[KEY_ADD_MONTH_SPEND] = on }
    }

    // ---- Monthly fuel-spend notification de-duplication (koil-month-spend-last-notified, stores "yyyy-MM") ----
    // Records only which month's report has been sent, ignoring timestamps: a month fires once no matter how often a scheduled run or startup catch-up triggers it.
    val monthSpendLastNotified: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_MONTH_SPEND_LAST_NOTIFIED] ?: "" }
    suspend fun setMonthSpendLastNotified(monthKey: String) {
        context.KOiLDataStore.edit { it[KEY_MONTH_SPEND_LAST_NOTIFIED] = monthKey }
    }

    // ---- System notification master switch (koil-notify, on by default) ----
    // Covers every system notification: price-adjustment alerts and new-version alerts. The two channels stay independent,
    // so users can still disable either one in system settings; this is the app-side master gate.
    val notifyEnabled: Flow<Boolean> = context.KOiLDataStore.data.distinctValue { it[KEY_NOTIFY] ?: true }
    suspend fun setNotifyEnabled(on: Boolean) {
        context.KOiLDataStore.edit { it[KEY_NOTIFY] = on }
    }

    // New-version alerts no longer have a separate switch: they fold into the system-notification master switch (notifyEnabled).

    /** New-version tag already notified: paired with a timestamp for 7-day throttling, so repeated cold-start or foreground checks never disturb the user twice */
    val notifyUpdateTag: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_NOTIFY_UPDATE_TAG] ?: "" }
    suspend fun setNotifyUpdateTag(tag: String) {
        context.KOiLDataStore.edit { it[KEY_NOTIFY_UPDATE_TAG] = tag }
    }

    /** When the new-version notification was last sent (or opened by the user): throttles re-sends for the same version */
    val notifyUpdateAt: Flow<Long> = context.KOiLDataStore.data.distinctValue { it[KEY_NOTIFY_UPDATE_AT] ?: 0L }
    suspend fun setNotifyUpdateAt(at: Long) {
        context.KOiLDataStore.edit { it[KEY_NOTIFY_UPDATE_AT] = at }
    }

    // ---- Effective date of the last pushed price adjustment (avoids duplicate notifications) ----
    val priceLastNotifiedDate: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_PRICE_LAST_NOTIFIED_DATE] ?: "" }
    suspend fun setPriceLastNotifiedDate(date: String) {
        context.KOiLDataStore.edit { it[KEY_PRICE_LAST_NOTIFIED_DATE] = date }
    }

    // ---- Last reminded window date (de-duplicates the reminder on the day before the window) ----
    val priceLastWindowReminded: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_PRICE_LAST_WINDOW_REMINDED] ?: "" }
    suspend fun setPriceLastWindowReminded(date: String) {
        context.KOiLDataStore.edit { it[KEY_PRICE_LAST_WINDOW_REMINDED] = date }
    }

    // Last reminded window date (de-duplicates the "takes effect at 24:00 tonight" reminder on window day)
    val priceLastWindowDayReminded: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_PRICE_LAST_WINDOW_DAY_REMINDED] ?: "" }
    suspend fun setPriceLastWindowDayReminded(date: String) {
        context.KOiLDataStore.edit { it[KEY_PRICE_LAST_WINDOW_DAY_REMINDED] = date }
    }

    // Latest sync-source snapshot (settings page multi-source display, e.g. "anchor:xxapi · today:xxapi";
    // the today-price source follows the live source and falls back to youjia when xxapi is unavailable; labels are written by OilPriceDbSyncer per actual source)
    val priceDbLastSources: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_PRICE_DB_LAST_SOURCES] ?: "" }
    suspend fun setPriceDbLastSources(value: String) {
        context.KOiLDataStore.edit { it[KEY_PRICE_DB_LAST_SOURCES] = value }
    }

    // Latest anchor-hit source (xxapi/abapi/ndrc/none)
    val priceDbLastAnchorSource: Flow<String> =
        context.KOiLDataStore.data.distinctValue { legacyAnchorSource(it[KEY_PRICE_DB_LAST_ANCHOR_SOURCE]) }
    suspend fun setPriceDbLastAnchorSource(value: String) {
        context.KOiLDataStore.edit { it[KEY_PRICE_DB_LAST_ANCHOR_SOURCE] = value }
    }

    // ---- Location (koil-location-enabled) ----
    val locationEnabled: Flow<Boolean> = context.KOiLDataStore.data.distinctValue { it[KEY_LOCATION_ENABLED] ?: false }
    suspend fun setLocationEnabled(on: Boolean) {
        context.KOiLDataStore.edit { it[KEY_LOCATION_ENABLED] = on }
    }

    // ---- First-launch location prompt (koil-has-prompted-location) ----
    val hasPromptedLocation: Flow<Boolean> =
        context.KOiLDataStore.data.distinctValue { it[KEY_HAS_PROMPTED_LOCATION] ?: false }
    suspend fun setHasPromptedLocation(prompted: Boolean) {
        context.KOiLDataStore.edit { it[KEY_HAS_PROMPTED_LOCATION] = prompted }
    }

    // ---- Price-database auto update (koil-price-db-auto-update, on by default) ----
    val priceDbAutoUpdate: Flow<Boolean> =
        context.KOiLDataStore.data.distinctValue { it[KEY_PRICE_DB_AUTO_UPDATE] ?: true }
    suspend fun setPriceDbAutoUpdate(on: Boolean) {
        context.KOiLDataStore.edit { it[KEY_PRICE_DB_AUTO_UPDATE] = on }
    }

    // ---- Price deviation threshold (koil-deviation-threshold, Web measured 3.5, default 25%) ----
    val deviationThreshold: Flow<Double> =
        context.KOiLDataStore.data.distinctValue { it[KEY_DEVIATION_THRESHOLD] ?: DEFAULT_DEVIATION_THRESHOLD }
    suspend fun setDeviationThreshold(pct: Double) {
        context.KOiLDataStore.edit { it[KEY_DEVIATION_THRESHOLD] = pct }
    }

    /**
     * Writes several settings in one transaction; a null argument leaves that item untouched.
     * Backup restore used to call setXxx item by item — 11 separate transactions, each making every page subscribed to all settings Flows recompute in bulk;
     * restore means "replace the whole package", so one transaction both cuts the recomputes and prevents a half-applied set on partial failure.
     */
    suspend fun applyBackupValues(
        themeMode: ThemeMode? = null,
        language: Language? = null,
        defaultProvince: String? = null,
        defaultOilGrade: String? = null,
        tankCapacity: Float? = null,
        keepLastGrade: Boolean? = null,
        abnormalThreshold: Double? = null,
        deviationThreshold: Double? = null,
        priceAlert: Boolean? = null,
        locationEnabled: Boolean? = null,
        priceDbAutoUpdate: Boolean? = null,
        notifyEnabled: Boolean? = null,
        addMonthSpend: Boolean? = null,
        floatingBottomBarStyle: String? = null,
        pagerGestureMode: String? = null,
        blurEnabled: Boolean? = null,
        predictiveBack: Boolean? = null,
        swipeDismissEnabled: Boolean? = null,
    ) {
        context.KOiLDataStore.edit { p ->
            themeMode?.let { p[KEY_THEME_MODE] = it.toPrefValue() }
            language?.let { p[KEY_LANGUAGE] = it.toPrefValue() }
            // Normalised on the way in, like setDefaultProvince: a backup written by an older build may carry the
            // Chinese name (or anything else), and writing it verbatim left a non-canonical value on disk.
            defaultProvince?.let { p[KEY_DEFAULT_PROVINCE] = com.llpop.koil.data.oil.Provinces.normalize(it) ?: "GD" }
            defaultOilGrade?.let { p[KEY_DEFAULT_OIL_GRADE] = it }
            tankCapacity?.let { p[KEY_TANK_CAPACITY] = it }
            keepLastGrade?.let { p[KEY_KEEP_LAST_GRADE] = it }
            abnormalThreshold?.let { p[KEY_ABNORMAL_THRESHOLD] = it }
            deviationThreshold?.let { p[KEY_DEVIATION_THRESHOLD] = it }
            priceAlert?.let { p[KEY_PRICE_ALERT] = it }
            locationEnabled?.let { p[KEY_LOCATION_ENABLED] = it }
            priceDbAutoUpdate?.let { p[KEY_PRICE_DB_AUTO_UPDATE] = it }
            notifyEnabled?.let { p[KEY_NOTIFY] = it }
            addMonthSpend?.let { p[KEY_ADD_MONTH_SPEND] = it }
            floatingBottomBarStyle?.let { p[KEY_FLOATING_BOTTOM_BAR_STYLE] = it }
            pagerGestureMode?.let { p[KEY_PAGER_GESTURE_MODE] = it }
            blurEnabled?.let { p[KEY_BLUR_ENABLED] = it }
            predictiveBack?.let { p[KEY_PREDICTIVE_BACK] = it }
            swipeDismissEnabled?.let { p[KEY_SWIPE_DISMISS] = it }
        }
    }

    private fun ThemeMode.toPrefValue(): String = when (this) {
        ThemeMode.SYSTEM -> "system"
        ThemeMode.LIGHT -> "light"
        ThemeMode.DARK -> "dark"
    }

    private fun Language.toPrefValue(): String = when (this) {
        Language.SYSTEM -> "system"
        Language.ZH_CN -> "zh-cn"
        Language.ZH_TW -> "zh-tw"
        Language.EN -> "en"
    }

    // ---- Price-database cache state (koil-price-db-cache, lastUpdateMessage etc.) ----
    val priceDbCache: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_PRICE_DB_CACHE] ?: "" }
    suspend fun setPriceDbCache(message: String) {
        context.KOiLDataStore.edit { it[KEY_PRICE_DB_CACHE] = message }
    }

    /**
     * Latest sync entries (JSON array string, newest first). The home card shows the newest three and the detail dialog shows the last seven days;
     * stored separately from [priceDbCache] because cache is the single "last verdict" value while entries keep the recent history.
     */
    val priceDbHistory: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_PRICE_DB_HISTORY] ?: "" }

    /**
     * Appends one sync entry: the new item goes to the front, older entries are kept only while inside the seven-day window,
     * and the list is capped at [max] as a safety bound. The record is encoded by the Syncer.
     */
    suspend fun appendPriceDbHistory(record: String, max: Int = PRICE_DB_HISTORY_MAX) {
        val cutoff = syncHistoryCutoffMillis()
        context.KOiLDataStore.edit { prefs ->
            val current = prefs[KEY_PRICE_DB_HISTORY]?.let { raw ->
                runCatching {
                    org.json.JSONArray(raw)
                }.getOrNull()
            } ?: org.json.JSONArray()
            val next = org.json.JSONArray()
            // It must be put as a JSON object: put(String) would insert the record as a plain string element,
            // optJSONObject would then read null back and the whole entry would be silently skipped (the historical "never records anything" bug)
            next.put(runCatching { org.json.JSONObject(record) }.getOrElse { record })
            var kept = 1
            if (max > 1) {
                for (i in 0 until current.length()) {
                    if (kept >= max) break
                    val item = current.optJSONObject(i)
                        ?: current.optString(i).takeIf { it.startsWith("{") }
                            ?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
                        ?: continue
                    val ts = item.optLong("ts")
                    if (ts <= 0L || ts < cutoff) continue
                    next.put(item)
                    kept++
                }
            }
            prefs[KEY_PRICE_DB_HISTORY] = next.toString()
        }
    }

    /** Removes the stored recent-sync history; live sync state and fuel records are untouched. */
    suspend fun clearPriceDbHistory() {
        context.KOiLDataStore.edit { prefs ->
            prefs.remove(KEY_PRICE_DB_HISTORY)
        }
    }

    // ---- Price-database sync state (mirrors Web appConfig: koil_price_last_check_at etc.) ----

    /** Timestamp of the latest check (ms); 0 means never checked */
    val priceDbLastCheckAt: Flow<Long> =
        context.KOiLDataStore.data.distinctValue { it[KEY_PRICE_DB_LAST_CHECK_AT] ?: 0L }
    suspend fun setPriceDbLastCheckAt(ts: Long) {
        context.KOiLDataStore.edit { it[KEY_PRICE_DB_LAST_CHECK_AT] = ts }
    }

    /** versionCode of the previous launch (0 = never recorded, first launch after upgrading from an older build) */
    val lastRunVersionCode: Flow<Long> =
        context.KOiLDataStore.data.distinctValue { it[KEY_LAST_RUN_VERSION_CODE] ?: 0L }
    suspend fun setLastRunVersionCode(code: Long) {
        context.KOiLDataStore.edit { it[KEY_LAST_RUN_VERSION_CODE] = code }
    }

    /** Date of the latest price update (yyyy-MM-dd) */
    val priceDbLastUpdateDate: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_PRICE_DB_LAST_UPDATE_DATE] ?: "" }
    suspend fun setPriceDbLastUpdateDate(date: String) {
        context.KOiLDataStore.edit { it[KEY_PRICE_DB_LAST_UPDATE_DATE] = date }
    }

    /** Initialization timestamp (ms) */
    val priceDbInitAt: Flow<Long> =
        context.KOiLDataStore.data.distinctValue { it[KEY_PRICE_DB_INIT_AT] ?: 0L }
    suspend fun setPriceDbInitAt(ts: Long) {
        context.KOiLDataStore.edit { it[KEY_PRICE_DB_INIT_AT] = ts }
    }

    /** Latest verified window date (equals today when stranded) */
    val priceDbLastWindowChecked: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_PRICE_DB_LAST_WINDOW] ?: "" }
    suspend fun setPriceDbLastWindowChecked(date: String) {
        context.KOiLDataStore.edit { it[KEY_PRICE_DB_LAST_WINDOW] = date }
    }

    /** Next adjustment date (from the API's next_adjustment, yyyy-MM-dd) */
    val priceDbNextAdjustment: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_PRICE_DB_NEXT_ADJUSTMENT] ?: "" }
    suspend fun setPriceDbNextAdjustment(date: String) {
        context.KOiLDataStore.edit { it[KEY_PRICE_DB_NEXT_ADJUSTMENT] = date }
    }

    /** Most recent past adjustment window (rolling archive: the previously announced next_adjustment, now expired) */
    val priceDbPrevNextAdjustment: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_PRICE_DB_PREV_ADJUSTMENT] ?: "" }
    suspend fun setPriceDbPrevNextAdjustment(date: String) {
        context.KOiLDataStore.edit { it[KEY_PRICE_DB_PREV_ADJUSTMENT] = date }
    }

    /** Whether notification permission was ever requested (asked once on first launch; a denial is recorded so startup asks only once) */
    val notificationPermissionRequested: Flow<Boolean> =
        context.KOiLDataStore.data.distinctValue { it[KEY_NOTIFICATION_PERMISSION_REQUESTED] ?: false }
    suspend fun setNotificationPermissionRequested(requested: Boolean) {
        context.KOiLDataStore.edit { it[KEY_NOTIFICATION_PERMISSION_REQUESTED] = requested }
    }

    /**
     * Computed authoritative window dates for the current projection year (comma-separated yyyy-MM-dd).
     * The active list opens with at most two prior-year tail windows as the latest real round's baseline; per-year archives
     * ([priceDbWindowCalendars]) hold only dates of their own year.
     */
    val priceDbAdjustDates: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_PRICE_DB_ADJUST_DATES] ?: "" }

    /** Persisted window-calendar schema version; absent on calendars written before the format marker existed. */
    val priceDbCalendarFormat: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_PRICE_DB_CALENDAR_FORMAT] ?: "" }

    /**
     * Window calendars archived by policy year. The current key remains the fast path used by sync and reminders;
     * year-specific keys let the adjustment-record page reconcile a past year after the annual projection rolls over.
     * Every per-year list is filtered to dates of its own year on read, so a value written before the archive was
     * year-scoped self-heals instead of feeding a stray date into that year's statistics.
     */
    val priceDbWindowCalendars: Flow<Map<String, List<String>>> =
        context.KOiLDataStore.data
            .map { prefs ->
                val archived = prefs.asMap().entries.mapNotNull { entry ->
                    val name = entry.key.name
                    if (!name.startsWith(PRICE_DB_ADJUST_DATES_YEAR_PREFIX)) return@mapNotNull null
                    val year = name.removePrefix(PRICE_DB_ADJUST_DATES_YEAR_PREFIX)
                    if (!isCalendarYearKey(year)) return@mapNotNull null
                    val raw = entry.value as? String ?: return@mapNotNull null
                    year to parseStoredWindowDates(raw).filter { it.startsWith(year) }
                }.toMap().toMutableMap()
                parseStoredWindowDates(prefs[KEY_PRICE_DB_ADJUST_DATES])
                    .groupBy { it.take(4) }
                    .forEach { (year, yearDates) ->
                        archived.merge(year, yearDates) { existing, incoming ->
                            (existing + incoming).distinct().sorted()
                        }
                    }
                archived.filterKeys { isCalendarYearKey(it) }
            }
            .distinctUntilChanged()

    private fun isCalendarYearKey(year: String): Boolean = year.length == 4 && year.all(Char::isDigit)

    suspend fun setPriceDbAdjustDates(dates: List<String>, archivedExtra: Map<String, List<String>> = emptyMap()) {
        // Archives are keyed by policy year and hold only dates of that year: the storage layer enforces this itself, so a
        // caller passing a mixed list (an anchor outside the year, a cross-year tail) can never write one year's archive
        // with another year's dates.
        val byYear = dates.groupBy { it.take(4) }.filterKeys(::isCalendarYearKey).toMutableMap()
        archivedExtra.forEach { (year, extra) ->
            if (!isCalendarYearKey(year)) return@forEach
            val yearDates = extra.filter { it.startsWith(year) }
            byYear[year] = ((byYear[year] ?: emptyList()) + yearDates).distinct().sorted()
        }
        context.KOiLDataStore.edit { prefs ->
            prefs[KEY_PRICE_DB_ADJUST_DATES] = dates.joinToString(",")
            prefs[KEY_PRICE_DB_CALENDAR_FORMAT] = PRICE_DB_CALENDAR_FORMAT
            byYear.forEach { (year, yearDates) ->
                prefs[stringPreferencesKey(PRICE_DB_ADJUST_DATES_YEAR_PREFIX + year)] =
                    yearDates.distinct().sorted().joinToString(",")
            }
        }
    }

    private fun parseStoredWindowDates(raw: String?): List<String> =
        raw?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() } ?: emptyList()

    /** EIA official API key (the user's registered key built in as default, editable in settings) — primary source for the crude estimate */
    val eiaApiKey: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_EIA_API_KEY] ?: DEFAULT_EIA_API_KEY }
    suspend fun setEiaApiKey(key: String) {
        context.KOiLDataStore.edit { it[KEY_EIA_API_KEY] = key }
    }

    /**
     * Snapshot of the last successful outlook, formatted `amount|source|dataDate|releaseDate|sampleDays`, with its write time (ms).
     * A cold start shows it as a placeholder (the in-memory result is gone after a restart) until a background refreshForecast overwrites it.
     * Returns a Pair rather than two Flows: callers need only one read.
     */
    suspend fun forecastSnapshotOnce(): Pair<String, Long> {
        val prefs = context.KOiLDataStore.data.first()
        return (prefs[KEY_FORECAST_SNAPSHOT] ?: "") to (prefs[KEY_FORECAST_SNAPSHOT_AT] ?: 0L)
    }

    suspend fun setForecastSnapshot(snapshot: String) {
        context.KOiLDataStore.edit {
            it[KEY_FORECAST_SNAPSHOT] = snapshot
            it[KEY_FORECAST_SNAPSHOT_AT] = AppClock.millis()
        }
    }

    /** EIA crude-estimate source toggle (on = use EIA by default; off = use Tencent directly, with the input shown for editing) */
    val eiaEnabled: Flow<Boolean> =
        context.KOiLDataStore.data.distinctValue { it[KEY_EIA_ENABLED] ?: true }
    suspend fun setEiaEnabled(enabled: Boolean) {
        context.KOiLDataStore.edit { it[KEY_EIA_ENABLED] = enabled }
    }

    /**
     * The last EIA call's outcome, encoded by [com.llpop.koil.data.oil.EiaProbe].
     *
     * Written by the estimator on every forecast refresh (passive record) and by "save and test" on demand.
     * Exposed as raw text rather than a parsed object because this layer only stores; the decode lives with the type.
     */
    val eiaProbe: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_EIA_PROBE] ?: "" }

    /** Last time EIA actually returned a usable series, same encoding. Kept apart from [eiaProbe] so a failure does not erase the last good time. */
    val eiaLastSuccess: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_EIA_LAST_SUCCESS] ?: "" }

    suspend fun setEiaProbe(raw: String) {
        context.KOiLDataStore.edit { it[KEY_EIA_PROBE] = raw }
    }

    suspend fun setEiaLastSuccess(raw: String) {
        context.KOiLDataStore.edit { it[KEY_EIA_LAST_SUCCESS] = raw }
    }

    /**
     * When "save and test" last reached the EIA endpoint, 0 when it never has.
     *
     * A signal rather than a value shown anywhere: the forecast subscribes to it so a key that starts working repaints
     * the card instead of waiting for the eight-hour cycle or a manual tap. Written by the settings page alone, and
     * deliberately kept apart from [eiaProbe] and [eiaLastSuccess] — those two are also written by the estimator on
     * every forecast refresh, so subscribing to them would make the forecast retrigger itself in a loop.
     */
    val eiaProbeSucceededAt: Flow<Long> =
        context.KOiLDataStore.data.distinctValue { it[KEY_EIA_PROBE_SUCCEEDED_AT] ?: 0L }

    suspend fun setEiaProbeSucceededAt(atMillis: Long) {
        context.KOiLDataStore.edit { it[KEY_EIA_PROBE_SUCCEEDED_AT] = atMillis }
    }

    // ---- Cloud sync (Nutstore WebDAV, docs/cloud-sync-design.md) ----
    val syncEnabled: Flow<Boolean> =
        context.KOiLDataStore.data.distinctValue { it[KEY_SYNC_ENABLED] ?: false }
    suspend fun setSyncEnabled(enabled: Boolean) {
        context.KOiLDataStore.edit { it[KEY_SYNC_ENABLED] = enabled }
    }

    /** An empty string also falls back to the default: a stored empty value (an older build persisting an empty draft) must not count as a valid address */
    val syncUrl: Flow<String> =
        context.KOiLDataStore.data.distinctValue {
            it[KEY_SYNC_URL]?.takeIf { url -> url.isNotBlank() } ?: DEFAULT_SYNC_URL
        }
    suspend fun setSyncUrl(url: String) {
        context.KOiLDataStore.edit { it[KEY_SYNC_URL] = url.trim() }
    }

    val syncUsername: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_SYNC_USERNAME] ?: "" }
    suspend fun setSyncUsername(username: String) {
        context.KOiLDataStore.edit { it[KEY_SYNC_USERNAME] = username.trim() }
    }

    /**
     * Whether an account was ever set (see [KEY_SYNC_USERNAME_EVER_SET]).
     *
     * While this is false an empty store reads as the built-in account; once it is true an empty store reads as "cleared",
     * so the account box stays empty instead of refilling with the built-in one right after the user cleared it.
     */
    val syncUsernameEverSet: Flow<Boolean> =
        context.KOiLDataStore.data.distinctValue { it[KEY_SYNC_USERNAME_EVER_SET] ?: false }
    suspend fun setSyncUsernameEverSet(everSet: Boolean) {
        context.KOiLDataStore.edit { it[KEY_SYNC_USERNAME_EVER_SET] = everSet }
    }

    /** App password as stored (ciphertext or plaintext fallback, returned verbatim; see syncPasswordEncrypted for which).
     *  Reads and writes the separate credential file KOiL_secret, never mixed into the main settings */
    val syncAppPassword: Flow<String> =
        context.KOiLSecretStore.data.distinctValue { it[KEY_SYNC_APP_PASSWORD] ?: "" }
    suspend fun setSyncAppPassword(encryptedOrPlain: String) {
        context.KOiLSecretStore.edit { it[KEY_SYNC_APP_PASSWORD] = encryptedOrPlain }
    }

    val syncPasswordEncrypted: Flow<Boolean> =
        context.KOiLSecretStore.data.distinctValue { it[KEY_SYNC_PASSWORD_ENCRYPTED] ?: false }
    suspend fun setSyncPasswordEncrypted(encrypted: Boolean) {
        context.KOiLSecretStore.edit { it[KEY_SYNC_PASSWORD_ENCRYPTED] = encrypted }
    }

    /**
     * Whether an app password was ever set (stored in the credential file together with the password).
     *
     * When the key is absent this is **not** simply false; it looks at the password: older builds had no such marker and wrote an empty string for "cleared" and
     * a non-empty string for "set" — so a stored non-empty password always means the user set one. That is the upgrade path for existing users, no migration job needed.
     *
     * **Known gap**: with nothing stored, "never set" and "cleared on an older build" cannot be told apart (the clear left no trace; information-theoretically
     * impossible), so both count as never set. Consequence: a user who cleared the password on an older build and then enables the switch will still connect with
     * the built-in default and **must set a password again** to truly disable it; from then on the marker works and clearing means disabled. This is deliberate.
     */
    val syncPasswordEverSet: Flow<Boolean> = context.KOiLSecretStore.data.distinctValue { p ->
        p[KEY_SYNC_PASSWORD_EVER_SET]
            ?: !p[KEY_SYNC_APP_PASSWORD].isNullOrBlank()
    }
    suspend fun setSyncPasswordEverSet(everSet: Boolean) {
        context.KOiLSecretStore.edit { it[KEY_SYNC_PASSWORD_EVER_SET] = everSet }
    }

    /**
     * Clears the credential file; test use only.
     *
     * Credentials live in their own file, and tests sharing an application data directory must clear them explicitly so a password
     * written by one case cannot leak into the next.
     */
    @VisibleForTesting
    internal suspend fun clearSyncSecretForTest() {
        // Address and account live in the normal settings file, password and marker in the credential file — both must be cleared
        context.KOiLDataStore.edit {
            it.remove(KEY_SYNC_URL)
            it.remove(KEY_SYNC_USERNAME)
            it.remove(KEY_SYNC_USERNAME_EVER_SET)
        }
        context.KOiLSecretStore.edit { it.clear() }
    }

    /**
     * Raw stored value (**bypassing every default fallback**); test use only.
     *
     * Why it is needed: Flows such as syncUrl carry their own default, so they always read non-empty and cannot prove
     * "the default was never written to storage". Pinning that down requires the raw value of the key.
     */
    @VisibleForTesting
    internal suspend fun rawSyncConfig(): Triple<String?, String?, String?> {
        // Address and account come from the normal settings file, the password from the credential file — each reads its own store
        val prefs = context.KOiLDataStore.data.first()
        val secret = context.KOiLSecretStore.data.first()
        return Triple(
            prefs[KEY_SYNC_URL],
            prefs[KEY_SYNC_USERNAME],
            secret[KEY_SYNC_APP_PASSWORD],
        )
    }

    val syncLastPushAt: Flow<Long> =
        context.KOiLDataStore.data.distinctValue { it[KEY_SYNC_LAST_PUSH_AT] ?: 0L }
    suspend fun setSyncLastPushAt(at: Long) {
        context.KOiLDataStore.edit { it[KEY_SYNC_LAST_PUSH_AT] = at }
    }

    /**
     * Whether a cloud snapshot was **ever pushed successfully**.
     *
     * It cannot be decided by `syncUrl.isNotBlank() && syncUsername.isNotBlank()`: syncUrl has a default and is always non-blank,
     * so that check really only looks at the username — a user who opens the settings form and saves a username would start accumulating delete tombstones
     * even without ever enabling sync. It is therefore set on the first successful push, independent of any default.
     *
     * When the key is missing it falls back to existing evidence: the explicit key may not be written yet (data cleared, or no successful push since install),
     * in which case `syncLastPushAt > 0` or a status line starting with `ok@` / `restore@` (both written only after a successful sync or restore) counts.
     * Otherwise, deleting a record before any successful push would skip the tombstone, and the next push would merge the record back from the cloud snapshot (deletion reverted).
     * After the first successful push the explicit key sets itself.
     */
    val syncEverConfigured: Flow<Boolean> =
        context.KOiLDataStore.data.distinctValue { p ->
            p[KEY_SYNC_EVER_CONFIGURED] == true ||
                (p[KEY_SYNC_LAST_PUSH_AT] ?: 0L) > 0L ||
                // restore@ (restored) and restore-none@ (restore with no new records) both start with restore:
                // a successful restore means cloud sync was configured, the same class of evidence as a successful push
                p[KEY_SYNC_LAST_STATUS]?.startsWith("restore") == true ||
                p[KEY_SYNC_LAST_STATUS]?.startsWith("ok@") == true
        }
    suspend fun setSyncEverConfigured() {
        context.KOiLDataStore.edit { it[KEY_SYNC_EVER_CONFIGURED] = true }
    }

    /**
     * Whether the user has already settled the first pairing on the panel.
     *
     * Separate from [syncEverConfigured]: the latter answers "should a delete tombstone be written" (any successful push or restore counts),
     * while this one answers "when facing an existing cloud backup for the first time, did the user actually choose". Mixing the two up already caused a bug once —
     * background auto-push used it as a stand-in for "fully configured" and merged data back before anyone had chosen on the panel.
     *
     * Migration takes the union: an existing user with no explicit key but a history of successful pushes or restores counts as paired,
     * otherwise an upgrade would look like "never reconciled" and auto-push would be gated.
     */
    val syncFirstPairDone: Flow<Boolean> =
        context.KOiLDataStore.data.distinctValue { p ->
            p[KEY_SYNC_FIRST_PAIR_DONE] == true || p[KEY_SYNC_EVER_CONFIGURED] == true ||
                (p[KEY_SYNC_LAST_PUSH_AT] ?: 0L) > 0L ||
                p[KEY_SYNC_LAST_STATUS]?.startsWith("restore") == true ||
                p[KEY_SYNC_LAST_STATUS]?.startsWith("ok@") == true
        }
    suspend fun setSyncFirstPairDone() {
        context.KOiLDataStore.edit { it[KEY_SYNC_FIRST_PAIR_DONE] = true }
    }

    /** Sync status ("ok@MM-dd HH:mm" / "restore@MM-dd HH:mm" / "fail:<reason>" / empty = never synced), shown on the settings status row */
    val syncLastStatus: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_SYNC_LAST_STATUS] ?: "" }
    suspend fun setSyncLastStatus(status: String) {
        context.KOiLDataStore.edit { it[KEY_SYNC_LAST_STATUS] = status }
    }

    /** Fingerprint of the configuration that passed the connection test; any mismatch with the current configuration means unverified */
    val syncVerifiedFingerprint: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_SYNC_VERIFIED_FP] ?: "" }
    suspend fun setSyncVerifiedFingerprint(fingerprint: String) {
        context.KOiLDataStore.edit { it[KEY_SYNC_VERIFIED_FP] = fingerprint }
    }

    /**
     * Record keys this device deleted that have not reached the cloud yet (RecordMerger.keyOf).
     * Merging the cloud snapshot before a push skips these keys so deleted records are not pulled back; cleared after a successful push.
     */
    val syncDeletedKeys: Flow<Set<String>> =
        context.KOiLDataStore.data.distinctValue { it[KEY_SYNC_DELETED_KEYS] ?: emptySet() }
    suspend fun markRecordDeleted(reoilDate: String, mileage: Double) {
        val key = RecordMerger.keyOf(reoilDate, mileage)
        context.KOiLDataStore.edit { prefs ->
            val cur = prefs[KEY_SYNC_DELETED_KEYS] ?: emptySet()
            prefs[KEY_SYNC_DELETED_KEYS] = cur + key
            // Deleting must also drop the revival marker of this key: re-add (sets it), then delete (clears it),
            // because a leftover marker would strip the cloud deletion on the next push — effectively "deleted, then back from the dead"
            prefs[KEY_SYNC_REVIVED_KEYS] = (prefs[KEY_SYNC_REVIVED_KEYS] ?: emptySet()) - key
        }
    }
    suspend fun clearSyncDeletedKeys(pushedKeys: Set<String>) {
        context.KOiLDataStore.edit { prefs ->
            val remaining = (prefs[KEY_SYNC_DELETED_KEYS] ?: emptySet()) - pushedKeys
            if (remaining.isEmpty()) prefs.remove(KEY_SYNC_DELETED_KEYS)
            else prefs[KEY_SYNC_DELETED_KEYS] = remaining
        }
    }

    /** Revival markers (keys the user re-entered that must be removed from the cloud's deleted set). Written from PR ③; cleared by "cloud wins" */
    val syncRevivedKeys: Flow<Set<String>> =
        context.KOiLDataStore.data.distinctValue { it[KEY_SYNC_REVIVED_KEYS] ?: emptySet() }
    suspend fun setSyncRevivedKeys(keys: Set<String>) {
        context.KOiLDataStore.edit { it[KEY_SYNC_REVIVED_KEYS] = keys }
    }
    suspend fun clearRevivedKeys() {
        setSyncRevivedKeys(emptySet())
    }

    /** A re-entry hits a tombstone → set the revival marker (called from RecordStore; sync inserts must not go through here) */
    suspend fun markRecordRevived(key: String) {
        context.KOiLDataStore.edit { prefs ->
            prefs[KEY_SYNC_REVIVED_KEYS] = (prefs[KEY_SYNC_REVIVED_KEYS] ?: emptySet()) + key
        }
    }

    // ---- Delete-history cache (lets a v1 client put deletions back after it wipes the deleted block) ----

    /** key → at; a parse failure yields an empty set (a corrupt cache must never stall sync) */
    val syncDeletedCache: Flow<Map<String, Long>> =
        context.KOiLDataStore.data.distinctValue { prefs ->
            runCatching {
                val raw = prefs[KEY_SYNC_DELETED_CACHE] ?: return@runCatching emptyMap()
                val arr = org.json.JSONArray(raw)
                val out = HashMap<String, Long>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val key = o.optString("key").takeIf { it.isNotBlank() } ?: continue
                    val at = o.optLong("at", 0L)
                    val prev = out[key]
                    if (prev == null || at > prev) out[key] = at
                }
                out
            }.getOrDefault(emptyMap())
        }

    suspend fun setSyncDeletedCache(cache: Map<String, Long>) {
        context.KOiLDataStore.edit { prefs ->
            if (cache.isEmpty()) {
                prefs.remove(KEY_SYNC_DELETED_CACHE)
            } else {
                val arr = org.json.JSONArray()
                cache.forEach { (k, at) -> arr.put(org.json.JSONObject().put("key", k).put("at", at)) }
                prefs[KEY_SYNC_DELETED_CACHE] = arr.toString()
            }
        }
    }

    /** Test isolation: DataStore is a process-wide singleton, so tombstones, revival markers and the cache leak across test methods */
    @VisibleForTesting
    suspend fun clearSyncTombstonesForTest() {
        context.KOiLDataStore.edit { prefs ->
            prefs.remove(KEY_SYNC_DELETED_KEYS)
            prefs.remove(KEY_SYNC_REVIVED_KEYS)
            prefs.remove(KEY_SYNC_DELETED_CACHE)
            prefs.remove(KEY_LAST_PUSHED_BACKUP_VERSION)
            prefs.remove(KEY_SYNC_EVER_CONFIGURED)
            prefs.remove(KEY_SYNC_FIRST_PAIR_DONE)
        }
    }

    /** 0 = never pushed; < BACKUP_VERSION means this device has not written the new format yet and needs a repair merge before pushing */
    val lastPushedBackupVersion: Flow<Int> =
        context.KOiLDataStore.data.distinctValue { it[KEY_LAST_PUSHED_BACKUP_VERSION] ?: 0 }
    suspend fun setLastPushedBackupVersion(version: Int) {
        context.KOiLDataStore.edit { it[KEY_LAST_PUSHED_BACKUP_VERSION] = version }
    }

    // ---- App update checks ----

    /** Timestamp of the latest **successful** check (ms, 0 = never) — basis for the 45-minute silent-check throttle and the settings page's "last checked" */
    val updateLastCheckAt: Flow<Long> =
        context.KOiLDataStore.data.distinctValue { it[KEY_UPDATE_LAST_CHECK_AT] ?: 0L }
    suspend fun setUpdateLastCheckAt(at: Long) {
        context.KOiLDataStore.edit { it[KEY_UPDATE_LAST_CHECK_AT] = at }
    }

    /**
     * Timestamp of the latest **failed** check (ms, 0 = no unrecovered failure).
     *
     * [updateLastCheckAt] advances only on success, so on its own it cannot tell "just checked, all fine" from "continuously unreachable":
     * while Gitee stays down the user only sees "never a new version" and the app offers no explanation.
     * This value is written on failure and cleared on success; the UI shows a "check failed" note whenever it is non-zero.
     */
    val updateLastFailedAt: Flow<Long> =
        context.KOiLDataStore.data.distinctValue { it[KEY_UPDATE_LAST_FAILED_AT] ?: 0L }
    suspend fun setUpdateLastFailedAt(at: Long) {
        context.KOiLDataStore.edit { it[KEY_UPDATE_LAST_FAILED_AT] = at }
    }

    /**
     * The **same snapshot** of tag and direct link (one map emits both).
     * Subscribing [updateLatestTag] and [updateApkUrl] separately means two collections, leaving one frame of
     * "new tag + old url" — that downloads the previous build's package, passes every check, installs the old build and still marks the new one as read.
     */
    /** Downloaded tag; an empty string means none */
    val updateReadyTag: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_UPDATE_READY_TAG] ?: "" }

    suspend fun setUpdateReadyTag(tag: String?) {
        context.KOiLDataStore.edit { p ->
            if (tag.isNullOrBlank()) p.remove(KEY_UPDATE_READY_TAG) else p[KEY_UPDATE_READY_TAG] = tag
        }
    }

    val updateTargetPair: Flow<Triple<String, String, String>> =
        context.KOiLDataStore.data.distinctValue {
            Triple(
                it[KEY_UPDATE_LATEST_TAG] ?: "",
                it[KEY_UPDATE_APK_URL] ?: "",
                it[KEY_UPDATE_APK_URL_ALT] ?: "",
            )
        }

    /**
     * Writes the tag and the direct link in one go.
     * It must be a single `edit`: split into two writes, a failure or a process kill on the second leaves a **persistent** mismatch
     * of "tag is the new version, link still points at the previous one" — the download is a real APK, all three checks pass, the user still ends up on the old build
     * and the new version is marked as read.
     */
    suspend fun setUpdateTarget(tag: String, apkUrl: String, altUrl: String = "") {
        context.KOiLDataStore.edit {
            it[KEY_UPDATE_LATEST_TAG] = tag
            it[KEY_UPDATE_APK_URL] = apkUrl
            if (altUrl.isBlank()) it.remove(KEY_UPDATE_APK_URL_ALT) else it[KEY_UPDATE_APK_URL_ALT] = altUrl
        }
    }

    // ---- Bottom navigation bar (fixed floating; only the style is switchable) ----

    /** Floating style: miuix (Miuix capsule) / ios_like (iOS liquid glass) */
    val floatingBottomBarStyle: Flow<String> =
        context.KOiLDataStore.data.distinctValue {
            it[KEY_FLOATING_BOTTOM_BAR_STYLE] ?: DEFAULT_FLOATING_BAR_STYLE
        }
    suspend fun setFloatingBottomBarStyle(style: String) {
        context.KOiLDataStore.edit { it[KEY_FLOATING_BOTTOM_BAR_STYLE] = style }
    }

    /**
     * Blur toggle: when off, every backdrop is passed null and glass/blur components fall back to an opaque background.
     * It affects looks only, never behaviour; devices without runtime shader support never had blur anyway.
     */
    val blurEnabled: Flow<Boolean> =
        context.KOiLDataStore.data.distinctValue { it[KEY_BLUR_ENABLED] ?: true }
    suspend fun setBlurEnabled(enabled: Boolean) {
        context.KOiLDataStore.edit { it[KEY_BLUR_ENABLED] = enabled }
    }

    /**
     * Whether the wide-screen navigation rail is expanded. Upstream persists the rail's expanded state as a UI preference (upstream reference
     * `StorageKeys.NAV_RAIL_EXPANDED`), and a cold start restores the last state; expanded by default.
     */
    val navRailExpanded: Flow<Boolean> =
        context.KOiLDataStore.data.distinctValue { it[KEY_NAV_RAIL_EXPANDED] ?: true }
    suspend fun setNavRailExpanded(expanded: Boolean) {
        context.KOiLDataStore.edit { it[KEY_NAV_RAIL_EXPANDED] = expanded }
    }

    /**
     * Page-switch gesture: cross_axis (intercept across axes, decide the main axis before a horizontal page change) / native (native Pager gestures).
     * The values map one-to-one to miuix PagerInterceptionMode, see PagerGestureMode.
     */
    val pagerGestureMode: Flow<String> =
        context.KOiLDataStore.data.distinctValue { it[KEY_PAGER_GESTURE_MODE] ?: "cross_axis" }
    suspend fun setPagerGestureMode(mode: String) {
        context.KOiLDataStore.edit { it[KEY_PAGER_GESTURE_MODE] = mode }
    }

    /** Predictive back (Android 14+ back-preview animation) toggle, follows the system by default */
    val predictiveBack: Flow<Boolean> =
        context.KOiLDataStore.data.distinctValue { it[KEY_PREDICTIVE_BACK] ?: true }
    suspend fun setPredictiveBack(enabled: Boolean) {
        context.KOiLDataStore.edit { it[KEY_PREDICTIVE_BACK] = enabled }
    }

    /** Edge swipe-back (interactive swipe to close a secondary page) toggle, on by default */
    val swipeDismissEnabled: Flow<Boolean> =
        context.KOiLDataStore.data.distinctValue { it[KEY_SWIPE_DISMISS] ?: true }
    suspend fun setSwipeDismissEnabled(enabled: Boolean) {
        context.KOiLDataStore.edit { it[KEY_SWIPE_DISMISS] = enabled }
    }
}

/** Legacy anchor markers were Chinese words; normalise them to the stable codes used from v2 on. */
private fun legacyAnchorSource(raw: String?): String = when (raw?.trim()) {
    null, "" -> ""
    "\u951A\u70B9" -> "anchor"
    "\u4ECA\u65E5\u4EF7" -> "today"
    "\u65E0" -> "none"
    else -> raw.trim()
}
