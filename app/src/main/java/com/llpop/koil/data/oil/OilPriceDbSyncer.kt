package com.llpop.koil.data.oil

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.local.entity.KOiLPriceEntity
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.AppClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Price-database sync service (aligned with the web oil-price-db.service.ts):
 * - checkAndUpdate: primary-source sampling → stranded verdict (0.005) → per-province back-fill across 31 provinces
 * - 8-hour throttle + auto-update switch + concurrency guard
 * - checkDeviation: pre-check of the day's historical reference price deviation
 *
 * Internal responsibilities split (M-09, public API unchanged):
 * - [OilPriceAdjustCalendar]: window calendar (anchor chain + local projection + fake effective-date purge)
 * - [OilPriceSeeder]: seeding and the back-fill retry loop
 * - [OilPriceChangeNotifier]: price-change / window reminders and scheduling
 * - shared utilities (merge / conversion / default province): OilPriceCommon.kt
 *
 * Full mechanics: docs/fuel-price-database.md.
 */
class OilPriceDbSyncer(
    private val db: AppDatabase,
    private val priceDao: KOiLPriceDao,
    private val settings: AppSettings,
    private val network: OilPriceNetwork,
) {

    companion object {
        const val CHECK_INTERVAL_MS = 8L * 60 * 60 * 1000
        const val STRANDED_EPSILON = 0.005
        val PROVINCES = Provinces.ALL

        /** Reference grade for the check: 92, as a storage code (see [PriceLookup.DEFAULT_GRADE]); the display name comes from the resource layer at render time */
        private const val GRADE_92_GRADE = "92"
        private val GRADE_92_CODE = PriceLookup.DEFAULT_GRADE

        /**
         * Only a successful check may write the 8h throttle timestamp.
         * performPriceCheck returns success=false instead of throwing when both sources fail, so every call site must check it
         */
        internal fun shouldWriteLastCheckAt(result: OilPriceSyncResult): Boolean = result.success
    }

    private val checking = AtomicBoolean(false)
    private val upcomingWindowRefreshing = AtomicBoolean(false)

    // ===== Internal collaborators (M-09 split; construction order: calendar → seeder → notifier) =====

    private val calendar = OilPriceAdjustCalendar(network, settings, priceDao, db)
    private val seeder = OilPriceSeeder(db, priceDao, settings, network, calendar)
    private val notifier = OilPriceChangeNotifier(settings, priceDao)

    /**
     * Nationwide back-fill state.
     * The settings page uses it to tell "actually running" from "already gave up" — with only a constant
     * "back-filling in the background, refreshes when done", a spent retry budget that runs nothing would mislead users into waiting.
     */
    enum class SeedState {
        /** Not back-filling: no gap, or not a single budget round was used */
        IDLE,
        /** The window calendar is not ready and the retry loop is still waiting (no seeding before readiness, to avoid fake effective dates) */
        WAITING,
        /** Back-filling province by province */
        RUNNING,
        /** Retry budget spent / a manual trigger failed; needs "update now" or the foreground fallback to retry */
        GAVE_UP,
    }

    // ===== Back-fill state exposure (implementation moved to OilPriceSeeder, public API unchanged) =====

    val seedState: SeedState get() = seeder.seedState

    /** Provinces handled successfully this round (including those already covered and skipped), driving the settings page's N/31 progress */
    val seedDone: Int get() = seeder.seedDone

    /** Provinces that failed this round / their names (weak-network first-install visibility, see OilPriceSeeder.seedFailedProvinces) */
    val seedFailedCount: Int get() = seeder.seedFailedCount
    val seedFailed: List<String> get() = seeder.seedFailed

    val seedTotal: Int get() = seeder.seedTotal

    private suspend fun defaultProvince(): String = settings.koilDefaultProvince()

    // ===== Config read/write (aligned with the web getConfig/setConfig) =====

    private suspend fun getLastCheckAt(): Long = settings.priceDbLastCheckAt.first()

    /**
     * Whether the last successful check already fell after the effective time of the most recent past window.
     *
     * The decision is extracted into [isPastLastEffectiveWindow] (pure function, unit-tested). This only reads settings:
     * it uses the locally stored prev window archive and triggers no calendar network request — all it needs is a "definitely expired"
     * boolean, and without an archive it treats the data as not expired and falls back to the 8-hour throttle.
     */
    private suspend fun pastLastEffectiveWindow(lastCheck: Long): Boolean {
        val prev = runCatching {
            OilPriceDateUtil.normalize(settings.priceDbPrevNextAdjustment.first())
        }.getOrNull()
        return isPastLastEffectiveWindow(lastCheck, prev)
    }

    private suspend fun getLastUpdatedAt(): String = settings.priceDbLastUpdateDate.first()

    private suspend fun getInitAt(): Long = settings.priceDbInitAt.first()

    private suspend fun getAutoEnabled(): Boolean = settings.priceDbAutoUpdate.first()

    /**
     * Extends the window archive across a calendar-year boundary without requiring a full price sync.
     * The annual projection stays year-scoped; this only resolves and persists the immediate upcoming window.
     */
    suspend fun refreshUpcomingWindow(): String? {
        if (!upcomingWindowRefreshing.compareAndSet(false, true)) {
            return OilPriceDateUtil.normalize(settings.priceDbNextAdjustment.first())
        }
        return try {
            val today = AppClock.todayIn(CN_ZONE).format(KOIL_DATE_FMT)
            val next = calendar.getUpcomingWindowDate()?.toString() ?: return null
            archiveAndStoreNextWindow(next, today)
            next
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("KOiL", "upcoming window refresh failed: ${e.javaClass.simpleName} ${e.message}")
            null
        } finally {
            upcomingWindowRefreshing.set(false)
        }
    }

    /** Rolls the previous next-window archive forward and stores a normalized future/expired window date. */
    private suspend fun archiveAndStoreNextWindow(newNextRaw: String?, today: String) {
        val authoritativeWindows = settings.priceDbAdjustDates.first()
            .split(",").map { it.trim() }.filter { it.isNotBlank() }.toSet()
        val update = resolveWindowArchiveUpdate(
            candidateRaw = newNextRaw,
            today = today,
            currentNextRaw = settings.priceDbNextAdjustment.first(),
            currentPrevRaw = settings.priceDbPrevNextAdjustment.first(),
            authoritativeWindows = authoritativeWindows,
        ) ?: return

        update.prevAdjustment?.let { settings.setPriceDbPrevNextAdjustment(it) }
        update.nextAdjustment?.let { settings.setPriceDbNextAdjustment(it) }
    }

    // ===== Main entry: checkAndUpdate(force) =====

    suspend fun checkAndUpdate(force: Boolean = false): OilPriceSyncResult {
        if (!checking.compareAndSet(false, true)) {
            return OilPriceSyncResult(
                success = false,
                outcome = PriceDbOutcome.Busy,
                latestDate = getLastUpdatedAt().ifBlank { null },
            )
        }
        return try {
            val now = AppClock.millis()

            // Window-date maintenance is independent of the price auto-update switch and sync throttle:
            // at year end the current annual cache can be valid while the next rolling window belongs to the next year.
            refreshUpcomingWindow()

            if (!force && !getAutoEnabled()) {
                return OilPriceSyncResult(
                    success = true, outcome = PriceDbOutcome.AutoUpdateOff,
                        latestDate = getLastUpdatedAt().ifBlank { null },
                )
            }
            if (!force) {
                val lastCheck = getLastCheckAt()
                // Besides the 8-hour throttle, a second criterion "definitely expired": no successful check since the previous past window
                // became effective at 24:00 means the database still holds the previous round's prices — such staleness must not be locked out by the
                // throttle (a window takes effect at 24:00 and users should see the new price when they turn the phone on in the morning, not after 8 hours).
                if (!pastLastEffectiveWindow(lastCheck) && now - lastCheck < CHECK_INTERVAL_MS) {
                    return OilPriceSyncResult(
                        success = true,
                        outcome = PriceDbOutcome.Throttled((CHECK_INTERVAL_MS / (60 * 60 * 1000)).toInt()),
                                latestDate = getLastUpdatedAt().ifBlank { null },
                    )
                }
            }

            ensureInitConfig()

            val result = performPriceCheck()
            // Window day (the apizero forecast-only endpoint is gone, so no result.nextAdjustDate;
            // only the aggregate endpoint's next_adjustment text is parsed → the local projected calendar's next future window as fallback).
            // The calendar fallback can cross December→January while annual statistics remain scoped to one year.
            val today = AppClock.todayIn(CN_ZONE).format(KOIL_DATE_FMT)
            val nextRaw = result.nextAdjustment?.takeIf { it.isNotBlank() }
                ?.let { OilPriceDateUtil.normalize(it) }
                ?: calendar.getUpcomingWindowDate()?.toString()
            archiveAndStoreNextWindow(nextRaw, today)
            // Only a genuinely successful check writes the 8h throttle timestamp. performPriceCheck does not throw when both
            // sources fail but returns success=false; an unconditional write would make one transient failure be skipped
            // by the next Worker run as "less than 8 hours" and lock automatic updates for 8 hours.
            if (shouldWriteLastCheckAt(result)) {
                settings.setPriceDbLastCheckAt(now)
            }
            settings.setPriceDbCache(result.outcome.encode())
            // Diagnostics-page log: same origin as the cache, with a few extra entries for context (failure paths are logged separately in the catch below)
            // The log carries the actual "today's price" source hit this round: writing "data source" on all three lines would
            // tell users only that some source lags and never which one. The snapshot was just written in the branches above, so this reads this round's.
            val historySource = runCatching {
                OilPriceSourceSnapshot.parse(settings.priceDbLastSources.first(), OilPriceSourceSnapshot.KEY_LIVE).name
            }.getOrNull()
            runCatching {
                settings.appendPriceDbHistory(
                    org.json.JSONObject()
                        .put("ts", now)
                        .put("o", result.outcome.encode())
                        .put("src", historySource ?: "")
                        .put("d", result.writeSummary.toJson())
                        .toString(),
                )
            }.onFailure { Log.w("KOiL", "append price db history failed: $it") }
            // The multi-source consistency snapshot has already been written by performPriceCheck when it selected the check source (with the real source tag)
            // A real write (new adjustment or cross-day repair) advances "last update"; otherwise a data-only fix would still show the old date
            if ((result.newAdjustments > 0 || result.newRecords > 0) && result.latestDate != null) {
                settings.setPriceDbLastUpdateDate(result.latestDate)
                settings.setPriceDbLastWindowChecked(result.latestDate)
            } else if (result.strandedWindowDate != null) {
                settings.setPriceDbLastWindowChecked(result.strandedWindowDate)
            }
            // Also back-fills a whole year of curve for missing provinces (idempotent: only provinces not yet covered are fetched):
            // in the scenario where a fresh install only seeded the current province or some provinces failed offline, "update now" or the periodic automatic
            // update continues completing the nationwide data without killing the process and restarting
            // The back-fill is incidental, so its failure must not fail this check; but cancellation must still propagate,
            // otherwise runCatching swallows CancellationException and the coroutine cannot stop.
            try {
                seeder.seedRemainingProvinces()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("KOiL", "seedRemainingProvinces failed: ${e.javaClass.simpleName} ${e.message}")
            }
            result
        } catch (e: CancellationException) {
            // Cancellation is not a business failure: it must not fall through to writing the cache and returning "price check failed", or the page flashes a fake error
            throw e
        } catch (e: Exception) {
            // Failures do not write lastCheckAt, so a failure does not stamp the 8h throttle:
            // one transient failure would lock automatic checks for 8 hours (and with the retry-less back-fill chain the user could only tap update now);
            // keeping the old timestamp after a failure lets the next launch / periodic Worker retry immediately and write the throttle only on success
            // The user-facing reason is a code; the exception text is only logged
            Log.w("KOiL", "price check failed: ${e.javaClass.simpleName} ${e.message}")
            val detail = PriceDbFailure.EXCEPTION
            settings.setPriceDbCache(PriceDbOutcome.Failed(detail).encode())
            runCatching {
                settings.appendPriceDbHistory(
                    org.json.JSONObject()
                        .put("ts", System.currentTimeMillis())
                        .put("o", PriceDbOutcome.Failed(detail).encode())
                        .toString(),
                )
            }.onFailure { Log.w("KOiL", "append price db history failed: $it") }
            OilPriceSyncResult(
                success = false,
                outcome = PriceDbOutcome.Failed(detail),
                latestDate = getLastUpdatedAt().ifBlank { null },
            )
        } finally {
            checking.set(false)
        }
    }

    /** Aligned with the web lazyInitIfEmpty: fill in the init / latest-date config when data exists (the price database is seeded over the network by initPriceDb) */
    private suspend fun ensureInitConfig() {
        val total = priceDao.count()
        if (total > 0) {
            if (getInitAt() == 0L) {
                settings.setPriceDbInitAt(AppClock.millis())
            }
            if (getLastUpdatedAt().isBlank()) {
                val latest = priceDao.maxDate()
                if (latest != null) settings.setPriceDbLastUpdateDate(latest)
            }
        }
    }

    // ===== Seeding and retry (implementation moved to OilPriceSeeder, public API unchanged) =====

    /** First fetch of the current province's whole-year curve into the database (runs only on an empty database, never overwriting an existing user's data) */
    suspend fun initPriceDb() = seeder.initPriceDb()

    /** Completes window-day coverage for every province (idempotent): see [OilPriceSeeder.seedRemainingProvinces] */
    suspend fun seedRemainingProvinces(): Boolean = seeder.seedRemainingProvinces()

    /** Runs the nationwide back-fill when the window calendar is ready, returning whether it ran (used by the launch fallback retry loop) */
    suspend fun fillRemainingProvincesIfCalendarReady(): Boolean = seeder.fillRemainingProvincesIfCalendarReady()

    /** Back-fill retry loop (shared by the launch and foreground fallbacks), with the launch-tier backoff schedule by default */
    suspend fun runSeedRetryLoop(scheduleMs: List<Long> = OilPriceSeeder.DEFAULT_SEED_RETRY_MS) =
        seeder.runSeedRetryLoop(scheduleMs)

    /** Budget spent: switch to GAVE_UP so the settings page moves from "back-filling" to "tap update now to retry" */
    fun markSeedGaveUp() = seeder.markSeedGaveUp()

    /** Foreground fallback — retry a round when the user returns to the app in GAVE_UP / WAITING (60s throttle by default) */
    suspend fun resumeSeedingIfNeeded(minIntervalMs: Long = 60_000L) =
        seeder.resumeSeedingIfNeeded(minIntervalMs)

    /** Purges orphaned fake effective dates from the database using the cached authoritative window calendar (idempotent; skipped when the calendar is empty) */
    suspend fun purgeIllegalEffectiveDatesIfReady() = calendar.purgeIllegalEffectiveDatesIfReady()

    // ===== Price-change detection and the full check =====

    private suspend fun performPriceCheck(): OilPriceSyncResult {
        if (PROVINCES.isEmpty()) {
            return OilPriceSyncResult(success = false, outcome = PriceDbOutcome.NoProvince)
        }

        // Sampling province: the default province (user-relevant), falling back to the first entry of the list
        val sampleProvince = settings.defaultProvince.first().takeIf { it in PROVINCES } ?: PROVINCES[0]
        val (samplePrimary, sampleSecondary) = network.fetchBothSources(sampleProvince)

        if (!samplePrimary.success && !sampleSecondary.success) {
            // Even an early exit writes the snapshot, otherwise the settings page's "multi-source consistency" stays on the previous round's value forever
            settings.setPriceDbLastSources(OilPriceSourceSnapshot.encode(null, null, null))
            return OilPriceSyncResult(
                success = false,
                outcome = PriceDbOutcome.FetchFailed(
                    samplePrimary.error ?: sampleSecondary.error ?: PriceDbFailure.UNKNOWN
                ),
                latestDate = getLastUpdatedAt().ifBlank { null },
            )
        }

        val today = AppClock.todayIn(CN_ZONE).format(KOIL_DATE_FMT)
        val nextAdjustment = samplePrimary.nextAdjustment ?: sampleSecondary.nextAdjustment

        // ── Cross-day repair: not dependent on "is it today" ──
        // xxapi's date is "the latest window's effective date", not "today's price". The day after it takes effect it already != today
        // and gets filtered out of usableSources below; if the repair only ran on same-day checks, the past wrong
        // "11-13 stranded 8.91" could only be fixed by users who opened the app on the effective day itself, while later upgraders / opens
        // would stay stuck on the old price until the next adjustment window. The live source's change is itself authoritative evidence, independent of the date,
        // so the database records for "the most recent effective date" are aligned once using it (idempotent, see reconcileLatestWindow).
        val writes = SyncWriteCollector()
        val liveAny = listOf(samplePrimary, sampleSecondary)
            .firstOrNull { it.success && it.data.any { d -> d.change != null } }
        val recon = liveAny?.let { live ->
            runCatching { reconcileLatestWindow(sampleProvince, live, writes) }.getOrNull()
        } ?: ReconcileResult(0, null)
        val repaired = recon.repaired

        // A live source is current when its date is today, the effective day of the most recent window, **or the library's latest settled date**.
        // xxapi reports "the latest window's effective date", not "the day this data was updated", so comparing it with today alone marked the
        // channel lagging on every day except the one the price took effect — about 28 days a month — while the data was already the newest round.
        // The latest settled date is the same accepted-date basis the source lamp (SourceSnapshot.freshOn) uses, so the two surfaces must not diverge:
        // one side calling it lagging and the other lighting it green for the very same date.
        val recentEffective = addOneDay(adjustToWindow(today, calendar.getAdjustDates()))
        val latestSettled = priceDao.maxDateUpTo(today)
        val usableSources = listOf(samplePrimary, sampleSecondary)
            .filter {
                it.success && it.data.isNotEmpty() &&
                    isFreshSourceDate(it.updateDate, today, recentEffective, latestSettled)
            }
        if (usableSources.isEmpty()) {
            val lagDate = (samplePrimary.updateDate ?: sampleSecondary.updateDate) ?: "unknown"
            // This is the normal path (youjia always lags), so the snapshot must be written or the settings page stays on the previous round's source tag
            val lagAnchor = settings.priceDbLastAnchorSource.first().ifBlank { "—" }
            val lagLiveSrc = listOf(samplePrimary, sampleSecondary)
                .firstOrNull { it.success }?.data?.firstOrNull()?.source ?: "—"
            // The snapshot carries a date so the settings page can decide "is this channel today's data"
            // instead of guessing from "is the name present" — a present name with an old date is exactly the amber light
            settings.setPriceDbLastSources(OilPriceSourceSnapshot.encode(lagAnchor, lagLiveSrc, lagDate))
            return OilPriceSyncResult(
                success = true,
                outcome = PriceDbOutcome.SourceLagging(lagDate, repaired),
                latestDate = recon.effectiveDate ?: getLastUpdatedAt().ifBlank { null },
                newRecords = repaired,
                writeSummary = writes.toSummary(),
                nextAdjustment = nextAdjustment,
            )
        }

        // The check source prefers a live source "with change" (xxapi); only when neither exists is the youjia curve source the fallback
        val sampleLive = usableSources.firstOrNull { src -> src.data.any { it.change != null } }
            ?: usableSources.first()
        // 92 is used for the before/after comparison (xxapi returns 4 grades, and whichever is taken must be compared with the same grade in the database, never mixed)
        val sampleItem = sampleLive.data.firstOrNull { it.grade == "92" } ?: sampleLive.data.first()

        // Multi-source consistency snapshot (settings page): the anchor source is recorded inside getAdjustDates, and the today's-price source follows the live source switch
        // (the old implementation hardcoded "today's price: abapi", which after the live sources were added misled users into thinking the price still came from the lagging source)
        val liveSourceLabel = sampleLive.data.firstOrNull()?.source?.takeIf { it.isNotBlank() } ?: "—"
        val anchorSrc = settings.priceDbLastAnchorSource.first().ifBlank { "—" }
        settings.setPriceDbLastSources(OilPriceSourceSnapshot.encode(anchorSrc, liveSourceLabel, sampleLive.updateDate))

        val latestRow = priceDao.getNewest(sampleProvince, FuelGrades.normalize(sampleItem.grade) ?: FuelGrades.GAS92)
        val latestPrice = latestRow?.price
        val latestDate = latestRow?.effectiveDate

        // Whether the price genuinely did not change this round.
        // - A live source has change: judged directly from the source's "change this round", which its own lag cannot fool
        //   (a production incident: the official price dropped 645 CNY/tonne at 24:00 on 11-12, the site pushed the date to 11-13 while the price stayed 8.91,
        //   and the old logic "sample 8.91 = database 8.91 → no change → day after the window → stranded" mistook not-updated for not-adjusted)
        // - With only youjia: change is null, so it can only fall back to the "sample price vs latest database price" difference;
        //   that test cannot separate "genuinely stranded" from "source lag", so no stranded verdict is issued afterwards (see the branch below)
        val sampledChange = sampleItem.change
        val unchanged = priceUnchanged(
            change = sampledChange,
            sampledPrice = sampleItem.price,
            latestPrice = latestPrice,
            eps = STRANDED_EPSILON,
        )
        if (unchanged) {
            // If today is a window day (effective after 24:00 / stranded confirmed), don't conclude "stranded" or write lastWindowChecked=today
            // while the price has not changed during the day — otherwise the database pins today and shows "V today stranded", treating the window day as effective from 00:00
            if (calendar.getAdjustDates().contains(today)) {
                return OilPriceSyncResult(
                    success = true,
                    outcome = PriceDbOutcome.WindowDay(today),
                    latestDate = latestDate,
                    writeSummary = writes.toSummary(),
                    nextAdjustment = nextAdjustment,
                )
            }
            // A stranded verdict is booked only "the day after the window day" — repeated checks on non-window days do not roll lastWindowChecked
            // (so an ordinary-day check does not roll the version label to the check date, e.g. V20261031 instead of the real window V20261029)
            val lastWindow = calendar.getAdjustDates().filter { it < today }.lastOrNull()
            val strandedConfirmDay = lastWindow?.let { LocalDate.parse(it).plusDays(1).toString() }
            if (strandedConfirmDay != null && strandedConfirmDay == today) {
                // Only a live source (with change) can back a genuine stranding; with the youjia fallback change is null and
                // the "price unchanged" may be the source not updating (see this incident), so it must not be written as stranded and pollute the database.
                if (sampledChange == null) {
                    return OilPriceSyncResult(
                        success = true,
                        outcome = PriceDbOutcome.UnchangedUnconfirmed(today),
                        latestDate = latestDate,
                        writeSummary = writes.toSummary(),
                        nextAdjustment = nextAdjustment,
                    )
                }
                // The live source confirms change≈0 this round = genuinely stranded: write the holding price into the database the same day (no waiting for the next-day back-fill,
                // which would leave the effective day empty and keep the UI on the previous window's price)
                val adjustDates = calendar.getAdjustDates()
                val eff = if (adjustDates.isEmpty()) today else addOneDay(adjustToWindow(today, adjustDates))
                val inserted = if (eff == today) {
                    writeLiveRows(sampleProvince, sampleLive.data, eff, stranded = true, writes = writes).total
                } else 0
                return OilPriceSyncResult(
                    success = true,
                    outcome = PriceDbOutcome.Stranded(today, inserted),
                    latestDate = if (inserted > 0) today else latestDate,
                    newRecords = inserted,
                    writeSummary = writes.toSummary(),
                    strandedWindowDate = today,
                    nextAdjustment = nextAdjustment,
                )
            }
            return OilPriceSyncResult(
                success = true,
                outcome = PriceDbOutcome.Unchanged(today),
                latestDate = latestDate,
                writeSummary = writes.toSummary(),
                nextAdjustment = nextAdjustment,
            )
        }

        // Skip only when today already has a **real adjustment** record.
        // Note that checking the date alone is not enough: a past build wrote a "stranded" record on the effective day, and skipping on
        // `latestDate == today` would leave that wrong holding price uncorrected forever (the price would stay stuck on the old value).
        if (hasTodayAdjustment(latestDate, latestRow?.isStranded, today)) {
            // Usually nothing was done here; but the cross-day repair may just have turned the wrong stranded record into a real adjustment,
            // and still reporting "skipped" would make users think nothing happened (while 4 records were actually fixed) and the settings page's "last update" would not advance.
            return OilPriceSyncResult(
                success = true,
                outcome = if (repaired > 0) PriceDbOutcome.RepairedOnly(repaired)
                else PriceDbOutcome.AlreadyAdjusted,
                newRecords = repaired,
                writeSummary = writes.toSummary(),
                latestDate = today,
                nextAdjustment = nextAdjustment,
            )
        }

        // Change detected: with a live source's change the sampled data is written directly (saving a duplicate request);
        // with change null (the youjia fallback) verifyProvince's curve check still runs.
        // The effective date always goes through "window merge + 1 day" rather than the source's date:
        // the youjia curve lags 1–2 days, and a later back-fill hitting the same idempotency key (province|grade|effective date) aligns naturally instead of writing two rows.
        val verifyResult = if (sampledChange != null) {
            val adjustDates = calendar.getAdjustDates()
            val eff = if (adjustDates.isEmpty()) today else addOneDay(adjustToWindow(today, adjustDates))
            val inserted = if (eff == today) {
                writeLiveRows(sampleProvince, sampleLive.data, eff, stranded = false, writes = writes).total
            } else 0
            VerifyProvinceResult(inserted = inserted)
        } else {
            verifyProvince(defaultProvince(), today, writes)
        }
        val verifiedRecords = verifyResult.inserted
        val summary = writes.toSummary()
        val failedProvinces = summary.failedProvinces.size

        // The cross-day repair already wrote what it had to before this check, so writing here usually skips everything as idempotent (inserted=0);
        // the collector records each row key once, so its summary is the net set of rows written this run.
        val hasNew = summary.total > 0
        return OilPriceSyncResult(
            success = true,
            outcome = if (hasNew) PriceDbOutcome.Updated(
                added = summary.added,
                fixed = summary.fixed,
                holding = summary.holding,
                failedProvinces = failedProvinces,
            )
            else PriceDbOutcome.NoNewRecords,
            newAdjustments = if (hasNew) 1 else 0,
            newRecords = summary.total,
            writeSummary = summary,
            // The effective date must match what was actually written (B8 discipline): checkAndUpdate writes
            // priceDbLastUpdateDate/LastWindowChecked from it, and a wrong value pollutes the version label and the "price held since" date.
            // - verifiedRecords > 0: this run wrote under "today's effective date" → today
            // - only repaired > 0: the repaired effective date is the live source's date (possibly an earlier window's effective date,
            //   e.g. 11-14 repairing 11-13), and it must be used, otherwise "last update" says today while the database has no today record
            // - neither: keep the previous value
            latestDate = when {
                verifiedRecords > 0 -> today
                recon.repaired > 0 -> recon.effectiveDate ?: getLastUpdatedAt().ifBlank { null }
                else -> getLastUpdatedAt().ifBlank { null }
            },
            nextAdjustment = nextAdjustment,
        )
    }

    // ===== Deviation pre-check (aligned with the web checkPriceDeviation: the day's historical reference price) ====

    /**
     * The historical reference price for the day not later than [date], with exactly the same price basis as [checkDeviation].
     * The entry page also uses it to compute the payable amount when "amount paid" is empty, avoiding one set of numbers for display (current price) and another for validation (historical reference).
     * Returns null when there is no record or the price is invalid.
     */
    suspend fun referencePrice(province: String, grade: String, date: String): Double? =
        PriceLookup.referencePrice(priceDao, province, grade, date)

    suspend fun checkDeviation(
        province: String,
        grade: String,
        date: String,
        oilAmount: Double,
        actualAmount: Double,
    ): DeviationCheckResult {
        val threshold = settings.deviationThreshold.first()
        val actualUnitPrice = if (oilAmount > 0) actualAmount / oilAmount else 0.0

        if (province.isBlank() || grade.isBlank() || date.isBlank() || oilAmount <= 0 || actualAmount <= 0) {
            return DeviationCheckResult(
                hasDeviation = false,
                actualUnitPrice = actualUnitPrice,
                thresholdPercent = threshold,
            )
        }

        val gradeCode = PriceLookup.gradeCode(grade)
        // Historical reference price not later than the entry date (aligned with the web getHistoryPrice lte date)
        val history = priceDao.getLatestPrice(province, gradeCode, date) ?: return DeviationCheckResult(
            hasDeviation = false,
            actualUnitPrice = actualUnitPrice,
            thresholdPercent = threshold,
        )
        val referencePrice = history.price
        if (referencePrice <= 0) {
            return DeviationCheckResult(
                hasDeviation = false,
                actualUnitPrice = actualUnitPrice,
                referencePrice = referencePrice,
                referenceDate = history.effectiveDate,
                thresholdPercent = threshold,
            )
        }

        val latest = priceDao.getNewest(province, gradeCode)
        val isLatestVerified = latest?.effectiveDate == history.effectiveDate
        val pendingAfter = latest != null && date > latest.effectiveDate

        val deviationPercent = kotlin.math.abs((actualUnitPrice - referencePrice) / referencePrice) * 100
        val hasDeviation = deviationPercent > threshold

        return DeviationCheckResult(
            hasDeviation = hasDeviation,
            actualUnitPrice = actualUnitPrice,
            referencePrice = referencePrice,
            referenceDate = history.effectiveDate,
            deviationPercent = deviationPercent,
            thresholdPercent = threshold,
            pendingAfter = pendingAfter,
            isLatestVerified = isLatestVerified,
        )
    }

    /**
     * Aligns the database records of "the most recent effective date" with the live source (cross-day repair, idempotent).
     *
     * Three cases: (1) that day's record is a misjudged stranded row and the live source's change≠0 → delete and rebuild it as a real adjustment;
     * (2) the database has no record for that day → write it from the live source (change≈0 is written as stranded; non-default provinces are left to the seeder's whole-year seeding,
     * never contended here); (3) the day is already a real adjustment → skip, never overwrite.
     *
     * **Nationwide**: one xxapi response already covers 31 provinces, and fixing only the default province would leave users who switch province on the old price
     * (it once wrote all 31 provinces for the day as "stranded + old price"). [OilPriceResponse.siblings] is iterated nationwide,
     * adding no network requests.
     *
     * Only the database's latest day is handled: when the database's latest date is newer than the live source's date it gives up, so a database already advanced to the next window is never moved back.
     */
    private enum class SyncWriteKind { ADDED, FIXED, HOLDING }

    private data class SyncWriteDelta(
        val added: Int = 0,
        val fixed: Int = 0,
        val holding: Int = 0,
    ) {
        val total: Int get() = added + fixed + holding
    }

    /**
     * Collects per-row writes across one check so the final history summary reflects the net effect of the run.
     *
     * A row key may be touched twice in the same run (for example reconcile writes a holding row and the normal
     * path immediately replaces it with a real adjustment). The first touch records whether a row already existed
     * before the run, while later touches only update the final row kind; each key is counted once.
     */
    private class SyncWriteCollector {
        private data class RowKey(val province: String, val grade: String, val date: String)
        private data class Pending(val originExistedBeforeRun: Boolean, var wroteReal: Boolean)

        private val rows = LinkedHashMap<RowKey, Pending>()
        private val failures = mutableListOf<PriceDbFailedProvince>()

        fun record(
            province: String,
            grade: String,
            date: String,
            hadExistingRow: Boolean,
            wroteReal: Boolean,
        ) {
            val key = RowKey(province, grade, date)
            val pending = rows[key]
            if (pending == null) {
                rows[key] = Pending(hadExistingRow, wroteReal)
            } else {
                pending.wroteReal = wroteReal
            }
        }

        fun recordFailure(province: String, reason: String) {
            if (failures.none { it.province == province && it.reason == reason }) {
                failures.add(PriceDbFailedProvince(province, reason))
            }
        }

        fun toSummary(): PriceDbWriteSummary {
            var added = 0
            var fixed = 0
            var holding = 0
            val byProvince = LinkedHashMap<String, IntArray>()
            val byGrade = LinkedHashMap<String, IntArray>()
            for ((key, pending) in rows) {
                val kind = when {
                    pending.originExistedBeforeRun -> SyncWriteKind.FIXED
                    pending.wroteReal -> SyncWriteKind.ADDED
                    else -> SyncWriteKind.HOLDING
                }
                val provinceCounts = byProvince.getOrPut(key.province) { IntArray(3) }
                val gradeCounts = byGrade.getOrPut(key.grade) { IntArray(3) }
                when (kind) {
                    SyncWriteKind.ADDED -> {
                        added++
                        provinceCounts[0]++
                        gradeCounts[0]++
                    }
                    SyncWriteKind.FIXED -> {
                        fixed++
                        provinceCounts[1]++
                        gradeCounts[1]++
                    }
                    SyncWriteKind.HOLDING -> {
                        holding++
                        provinceCounts[2]++
                        gradeCounts[2]++
                    }
                }
            }
            return PriceDbWriteSummary(
                added = added,
                fixed = fixed,
                holding = holding,
                failedProvinces = failures.toList(),
                byProvince = byProvince.map { (province, counts) ->
                    PriceDbProvinceBreakdown(province, counts[0], counts[1], counts[2])
                },
                byGrade = byGrade.map { (grade, counts) ->
                    PriceDbGradeBreakdown(grade, counts[0], counts[1], counts[2])
                },
            )
        }
    }

    /** Cross-day repair result: [repaired] the number actually written; [effectiveDate] the effective date written (the max across same-source provinces, reported back to the caller) */
    private data class ReconcileResult(val repaired: Int, val effectiveDate: String?)

    private suspend fun reconcileLatestWindow(
        province: String,
        live: OilPriceResponse,
        writes: SyncWriteCollector,
    ): ReconcileResult {
        val targets: List<Pair<String, List<OilPriceInfo>>> =
            if (live.siblings.isNotEmpty()) live.siblings.entries.map { it.key to it.value }
            else listOf(province to live.data)
        var repaired = 0
        var effectiveDate: String? = null
        for ((name, rows) in targets) {
            val change = rows.firstOrNull { it.grade == GRADE_92_GRADE }?.change ?: continue
            val date = rows.firstOrNull()?.updateDate?.ifBlank { null } ?: continue
            val latest = priceDao.getNewest(name, GRADE_92_CODE)
            // Leave a non-default province alone while it has no data: first install / missed seeding is the seeder's whole-year job, avoiding two writers racing
            if (latest == null && name != province) continue
            if (!shouldReconcileWindow(latest?.effectiveDate, date)) continue
            val stranded = kotlin.math.abs(change) < STRANDED_EPSILON
            val written = writeLiveRows(name, rows, date, stranded, writes)
            if (written.total > 0) {
                repaired += written.total
                // Report back the effective date actually persisted by the repair (not today): the caller advances "last update" from it
                if (effectiveDate == null || date > effectiveDate) effectiveDate = date
            }
        }
        return ReconcileResult(repaired, effectiveDate)
    }

    /**
     * Writes the live source straight into the database (both adjustment and stranded).
     *
     * - [eff] must be the window-merged real effective date, and the caller guarantees `eff == today` before calling (otherwise nothing is written).
     * - Idempotent: a same-province same-grade same-effective-date **real adjustment** record is always skipped, never overwritten -
     *   a lagging youjia back-fill hits the same key, takes the "existing record" branch and adds no extra row.
     * - **Repair**: when the existing record is **stranded** (`isStranded=true`) and the live source now reports a real adjustment, delete and rebuild it.
     *   Otherwise an already stored "11-13 stranded 8.91" row would survive forever through idempotency and the price would stay stuck on the old value.
     * - A stranded record's price = that day's holding price (= the previous window's price), consistent with the seeder's stranded back-fill basis.
     */
    private suspend fun writeLiveRows(
        province: String,
        rows: List<OilPriceInfo>,
        eff: String,
        stranded: Boolean,
        writes: SyncWriteCollector,
    ): SyncWriteDelta = db.withTransaction {
        var added = 0
        var fixed = 0
        var holding = 0
        for (item in rows) {
            val label = FuelGrades.normalize(item.grade) ?: continue
            val existing = priceDao.getPrice(province, label, eff)
            // A real adjustment record already exists -> idempotent skip; a stranded record with a real adjustment now -> delete and rebuild
            if (existing != null && !(existing.isStranded && !stranded)) continue
            if (existing != null) priceDao.deleteByKey(province, label, eff)
            priceDao.insertAll(
                listOf(
                    KOiLPriceEntity(
                        province = province,
                        grade = label,
                        effectiveDate = eff,
                        price = item.price,
                        source = "${item.source} live ${if (stranded) "stranded" else "adjusted"} ${item.change ?: 0.0}",
                        isVerified = true,
                        isStranded = stranded,
                    ),
                ),
            )
            val wroteReal = !stranded
            writes.record(
                province = province,
                grade = label,
                date = eff,
                hadExistingRow = existing != null,
                wroteReal = wroteReal,
            )
            when {
                existing != null -> fixed++
                wroteReal -> added++
                else -> holding++
            }
        }
        SyncWriteDelta(added = added, fixed = fixed, holding = holding)
    }

    private data class VerifyProvinceResult(
        val inserted: Int,
        val failed: PriceDbFailedProvince? = null,
    )

    private suspend fun verifyProvince(
        province: String,
        today: String,
        writes: SyncWriteCollector,
    ): VerifyProvinceResult {
        return try {
            val (primary, _) = network.fetchBothSources(province)
            val primaryMap = primary.data.associateBy { it.grade }
            if (primaryMap.isEmpty()) {
                writes.recordFailure(province, PriceDbWriteFailureReason.EMPTY_SOURCE)
                return VerifyProvinceResult(
                    inserted = 0,
                    failed = PriceDbFailedProvince(province, PriceDbWriteFailureReason.EMPTY_SOURCE),
                )
            }
            // Effective date = merged window day + 1; when the window calendar is not ready (never successfully projected) this incremental write is skipped
            // (better to omit than to approximate, leaving it to seedProvince's idempotent main path, and ruling out the degraded fake record "window day with today as effective date")
            val adjustDates = calendar.getAdjustDates()
            if (adjustDates.isEmpty()) return VerifyProvinceResult(inserted = 0)
            val eff = addOneDay(adjustToWindow(today, adjustDates))
            // The incremental write is allowed only when "today == the day after the window day (the real effective date)" -
            // price jitter on non-window days (source rounding / fluctuation) must not write a fake change point under "the previous window's effective date" and pollute
            // the adjustment history / rise-fall comparison / historical prices; the window day itself (eff > today, B8) and other days (eff < today) are all skipped,
            // and real adjustments are written naturally by the next day's checkAndUpdate / seeding.
            if (eff != today) return VerifyProvinceResult(inserted = 0)

            val toInsert = mutableListOf<KOiLPriceEntity>()

            for ((grade, pItem) in primaryMap) {
                // The write path accepts only known grades: on a source switch / new grade it skips rather than passing an unknown product off as 92#
                val gradeCode = PriceLookup.gradeCodeOrNull(grade) ?: continue
                val pPrice = pItem.price
                val pSource = pItem.source.ifBlank { "youjia.abapi.cn" }
                // A price from a single source is written automatically (a real adjustment must change the price; an equal-price non-stranded fake point is purged); pPrice is already guaranteed non-null by PrimaryPrice
                val latest = priceDao.getLatestPrice(province, gradeCode, eff)
                if ((latest == null || kotlin.math.abs(latest.price - pPrice) > 1e-9) &&
                    priceDao.getPrice(province, gradeCode, eff) == null
                ) {
                    toInsert.add(KOiLPriceEntity(province, gradeCode, eff, pPrice, pSource, true))
                }
            }

            if (toInsert.isNotEmpty()) priceDao.insertAll(toInsert)
            toInsert.forEach { row ->
                writes.record(
                    province = row.province,
                    grade = row.grade,
                    date = row.effectiveDate,
                    hadExistingRow = false,
                    wroteReal = true,
                )
            }
            // Report only the genuinely inserted count: the number iterated for the check is not the number inserted,
            // and 0 inserts would return 4, making the result page claim "4 records saved" and writing lastUpdateDate as the check date.
            VerifyProvinceResult(inserted = toInsert.size)
        } catch (e: CancellationException) {
            // This is a suspend function: cancellation must propagate as is and must not be swallowed by the generic catch below and keep running
            throw e
        } catch (e: Exception) {
            // The result page only says "failed", the cause stays in the log
            Log.w("KOiL", "verify window insert failed: ${e.javaClass.simpleName} ${e.message}")
            writes.recordFailure(province, PriceDbWriteFailureReason.EXCEPTION)
            VerifyProvinceResult(
                inserted = 0,
                failed = PriceDbFailedProvince(province, PriceDbWriteFailureReason.EXCEPTION),
            )
        }
    }

    // ===== Price-change notifications and window reminders (implementation moved to OilPriceChangeNotifier, public API unchanged) =====

    /** The three reminder kinds — adjustment effective / day before the window / the window day itself (shared by the Worker and the settings page's update now) */
    suspend fun notifyPriceChanges(context: Context) = notifier.notifyPriceChanges(context)

    /** Schedules a one-off reminder Worker at "00:05 on the day" for the next upcoming window day */
    suspend fun scheduleWindowDayReminder(context: Context) = notifier.scheduleWindowDayReminder(context)
}
