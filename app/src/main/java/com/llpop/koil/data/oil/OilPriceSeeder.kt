package com.llpop.koil.data.oil

import android.util.Log
import androidx.room.withTransaction
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.local.entity.KOiLPriceEntity
import com.llpop.koil.data.oil.OilPriceDbSyncer.SeedState
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.AppClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Price-database seeder (split out of OilPriceDbSyncer, behaviour unchanged): `initPriceDb` first-fetches the current province's whole-year curve
 * (only when the database is empty), `seedRemainingProvinces` idempotently back-fills 31 provinces (4 in parallel + failures recorded per province),
 * and `runSeedRetryLoop` / `resumeSeedingIfNeeded` provide the launch and foreground-fallback retries.
 *
 * Seeding rules (seedProvince): idempotent (province|grade|effective-date key); only price change points are stored (abapi's lagging date is merged to
 * window day + 1); stranded back-fill — when a past window has no effective record, insert a holding-price record with isStranded=true, the holding price being
 * abapi's last price ≤ the window day among points allowed by the province's seeding lower bound (the first stranded window can
 * fall back to the reversed opening change); equal-price fake-record purge — a historical fake point with isStranded=false and
 * the same price as the previous one is deleted first (letting the stranded idempotency key through).
 *
 * Back-fill state is exposed to the settings page by the OilPriceDbSyncer facade; mechanics: docs/fuel-price-database.md.
 */
internal class OilPriceSeeder(
    private val db: AppDatabase,
    private val priceDao: KOiLPriceDao,
    private val settings: AppSettings,
    private val network: OilPriceNetwork,
    private val calendar: OilPriceAdjustCalendar,
) {

    companion object {
        private val PROVINCES = Provinces.ALL

        /** Launch back-fill retry backoff (about 6.7 minutes total): a fixed 30s × 6 ≈ 3 minutes spent the budget on a weak-network first install before the calendar arrived */
        internal val DEFAULT_SEED_RETRY_MS = listOf(3_000L, 10_000L, 30_000L, 60_000L, 120_000L, 180_000L)
        /** Short foreground-fallback retry (the user is present when switching back, so no minute-scale wait) */
        private val FOREGROUND_SEED_RETRY_MS = listOf(5_000L, 20_000L, 60_000L)
    }

    private val seedLock = AtomicBoolean(false)
    /** Retry-loop mutex: the launch and foreground fallbacks can fire at the same time, and only one may run */
    private val seedLoopLock = AtomicBoolean(false)

    /**
     * Nationwide back-fill state.
     * The settings page uses it to tell "actually running" from "already gave up" — with only a constant "back-filling in the background, refreshes when done",
     * a spent retry budget that runs nothing would mislead users into waiting.
     */
    @Volatile
    var seedState: SeedState = SeedState.IDLE
        private set

    /** Provinces handled successfully this round (including those already covered and skipped), driving the settings page's N/31 progress */
    private val seedDoneCounter = AtomicInteger(0)
    val seedDone: Int get() = seedDoneCounter.get()

    /**
     * Provinces that failed this round. A weak-network first install is easily swallowed as "31/31 complete": a per-province catch only logs,
     * the counter still increments, the state still goes IDLE, the retry loop thinks it finished and exits, and the gap is never auto-filled again.
     * Failed provinces must be separately visible, and [seedRemainingProvinces] must return false so the retry continues.
     */
    private val seedFailedProvinces: MutableSet<String> =
        java.util.concurrent.ConcurrentHashMap.newKeySet()
    val seedFailedCount: Int get() = seedFailedProvinces.size
    val seedFailed: List<String> get() = seedFailedProvinces.toSortedSet().toList()

    @Volatile
    var seedTotal: Int = 0
        private set

    /** Wall-clock time of the last initiated back-fill (for the foreground fallback, preventing frequent foreground switches from hammering the network) */
    @Volatile
    private var lastSeedAttemptAt: Long = 0L

    /**
     * First fetch of the current province's whole-year curve into the database (runs only when koil_prices is empty, never overwriting an existing user's data).
     * The remaining provinces are completed in the background by [seedRemainingProvinces]. Silently skipped when offline or when the API fails.
     */
    suspend fun initPriceDb() {
        if (priceDao.count() > 0) return
        val home = settings.koilDefaultProvince()
        // Alignment calendar keeps last year's full windows too: right after New Year the upstream curve still carries
        // last year's history, which must snap to last year's real windows. Without it the retry loop waits; writing raw
        // lagging source dates would create the fake effective dates this pipeline later has to purge.
        val adjustDates = calendar.getAlignmentWindowDates()
        if (adjustDates.isEmpty()) return
        seedProvince(home, adjustDates)
    }

    /**
     * Completes window-day coverage for every province (idempotent, REPLACE).
     * Criterion: **re-seed a province when its covered window-day count < the expected count**, not "is the province already in the database" —
     * after fake effective dates are purged a province may keep only scattered records yet still be judged "covered", leaving the gap permanently unfilled.
     * Skipped while the window calendar is not ready (avoiding degraded abapi dates that create fake dates); a single province failing only leaves a gap without blocking others.
     *
     * @return whether a back-fill actually ran. An empty database, an unready calendar or another running path all return false —
     *         the caller's retry loop uses this to decide "done" vs "keep waiting" and must not treat it as blanket success.
     */
    suspend fun seedRemainingProvinces(): Boolean {
        if (priceDao.count() == 0) {
            initPriceDb()
            if (priceDao.count() == 0) return false
        }
        // Mutex: the launch fallback and the tail of checkAndUpdate may fire together, and only one may run
        if (!seedLock.compareAndSet(false, true)) return false
        try {
            val todayDate = AppClock.todayIn(CN_ZONE)
            val yearStart = "${todayDate.year}-01-01"
            // Alignment calendar keeps last year's full windows for the rolling-year history; it must never map a new
            // current-year source point onto an old effective-date key on its own. Seeding waits for a ready calendar.
            val adjustDates = calendar.getAlignmentWindowDates()
            if (adjustDates.isEmpty()) {
                // No seeding while the calendar is not ready (fake effective dates), but the state must be reported —
                // otherwise both the retry loop and the user think "back-fill is done", which is exactly the most common first-install / weak-network blocker.
                seedState = SeedState.WAITING
                return false
            }
            // Expected coverage = the number of past window days in the current policy year (including stranded windows,
            // which should have holding records after seeding). Archived prior-year windows stay alignment-only: the
            // rolling-year source cannot reach all of them, so counting them would trap fresh installs in GAVE_UP.
            // Each province is fetched independently and a failure does not affect the others.
            // A window day is not past before 24:00 → strictly < today (a window day that is today is not counted in the expected coverage)
            val coverageDates = seedingCoverageWindows(adjustDates, yearStart)
            val threshold = coverageDates.count { it < todayDate.format(KOIL_DATE_FMT) }
            lastSeedAttemptAt = AppClock.millis()
            seedState = SeedState.RUNNING
            seedTotal = PROVINCES.size
            seedDoneCounter.set(0)
            seedFailedProvinces.clear()
            // Concurrent back-fill: 4 in parallel (no serial wait across 31 provinces; 200ms between groups eases abapi rate limiting)
            coroutineScope {
                PROVINCES.chunked(4).forEach { chunk ->
                    chunk.map { province ->
                        async {
                            // The whole per-province block is wrapped in try/catch. Wrapping only countDatesForProvince would contradict the
                            // comment "a single province failing only leaves a gap", because seedProvince throwing would make awaitAll fail the whole round
                            // and rethrow to terminate the launch retry loop — one blow-up here on a weak-network first install skips the other 30 provinces.
                            // Cancellation must not be swallowed: swallowing would keep the whole back-fill running after the user leaves (async gets no cancellation signal).
                            try {
                                // Opening state (whole library has at most one effective date: empty, or the live check wrote
                                // only its first round) must still seed last year's reachable history; right after New Year
                                // the current-year threshold can be 0, so without this check an empty or one-round province
                                // would be skipped. A province stuck at one effective date keeps retrying on every check and
                                // counts as failed when it writes nothing; no persisted flag suppresses that retry.
                                val opening = priceDao.countDatesForProvince(province) <= 1
                                // Current-year coverage uses the same basis as threshold (strictly after January 1, so a
                                // 12-31 window's 01-01 effective row stays with the prior window year). A stranded gap
                                // (no record / a same-price fake record occupying window day + 1) also triggers the back-fill,
                                // preventing a same-price fake record inserted by verifyProvince from reaching coverage and
                                // losing the stranding forever.
                                val coveredThisYear = priceDao.countDatesForProvinceSince(province, yearStart)
                                if (opening || coveredThisYear < threshold || hasStrandedGap(province, coverageDates)) {
                                    // seedProvince returns 0 and **throws nothing** when "the network works but there is no data"
                                    // (an empty fetchYoujiaHistory → return 0); ignoring the return value would let an empty-data province
                                    // increment successfully → seedState goes IDLE, seedRemainingProvinces stays true forever,
                                    // and the gap is never retried. A return of 0 is always recorded as a failed province.
                                    val inserted = seedProvince(province, adjustDates)
                                    if (inserted > 0) {
                                        seedDoneCounter.incrementAndGet()
                                    } else {
                                        seedFailedProvinces.add(province)
                                        Log.w(
                                            "KOiL",
                                            "seedProvince($province) inserted 0 rows " +
                                                "(fetch empty or nothing to write)",
                                        )
                                    }
                                } else {
                                    // The province is already covered and skipped: still counted as success
                                    seedDoneCounter.incrementAndGet()
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                // Failed provinces are recorded separately: not counted in the progress and not merged into "done"
                                seedFailedProvinces.add(province)
                                Log.w("KOiL", "seedProvince($province) failed: ${e.javaClass.simpleName} ${e.message}")
                            }
                        }
                    }.awaitAll()
                    delay(200)
                }
            }
            // Any failed province means not done: return false so runSeedRetryLoop runs another round,
            // and seedState turns GAVE_UP so the settings page moves from "back-filling" to "N provinces failed, tap update now to retry".
            if (seedFailedProvinces.isNotEmpty()) {
                seedState = SeedState.GAVE_UP
                Log.w("KOiL", "seed finished with ${seedFailedProvinces.size} failed: ${seedFailed}")
                return false
            }
            seedState = SeedState.IDLE
            return true
        } finally {
            // The exception path must not leave the state stuck in RUNNING forever (otherwise the settings page says "back-filling" while nothing runs)
            if (seedState == SeedState.RUNNING) seedState = SeedState.IDLE
            seedLock.set(false)
        }
    }

    /**
     * Runs the nationwide back-fill when the window calendar is ready, returning whether it ran.
     * Used by the launch-fallback retry loop — on a reinstall / weak network the anchor chain (xxapi→abapi→NDRC) fails at launch, so
     * getAdjustDates() is empty → seedRemainingProvinces silently skips, the back-fill waits forever and only "update now" (force) bypasses it.
     * This method turns "calendar not ready" into an observable state so the launch task can poll and retry every 30s until ready (keeping the no-fake-date discipline: no seeding before ready).
     *
     * The return value must pass through [seedRemainingProvinces]'s actual result: with an empty database it returns immediately,
     * and hardcoding true here would make the retry loop think "already ran" and exit early, parking the back-fill in the waiting state forever.
     */
    suspend fun fillRemainingProvincesIfCalendarReady(): Boolean {
        // Alignment readiness, not the degraded previous-year fallback: seeding must wait until the active projection exists.
        if (calendar.getAlignmentWindowDates().isEmpty()) {
            seedState = SeedState.WAITING
            return false
        }
        return seedRemainingProvinces()
    }

    /**
     * Back-fill retry loop (shared by the launch and foreground fallbacks).
     * Increasing backoff: a fixed 30s × 6 budget of about 3 minutes is too short, and a weak-network first install often spends it before the window calendar arrives,
     * leaving no further trigger point, which shows up as "seeding only continues after a cold start of the app".
     * Each round has its own try/catch — an exception in any round does not stop later retries.
     */
    suspend fun runSeedRetryLoop(scheduleMs: List<Long> = DEFAULT_SEED_RETRY_MS) {
        if (!seedLoopLock.compareAndSet(false, true)) return
        try {
            for (wait in scheduleMs) {
                delay(wait)
                val done = runCatching { fillRemainingProvincesIfCalendarReady() }
                    .onFailure { Log.w("KOiL", "seed retry round failed: ${it.message}") }
                    .getOrDefault(false)
                if (done) return
            }
            markSeedGaveUp()
        } finally {
            seedLoopLock.set(false)
        }
    }

    /** Budget spent: switch to GAVE_UP so the settings page moves from "back-filling" to "tap update now to retry" */
    fun markSeedGaveUp() {
        if (seedState != SeedState.RUNNING) seedState = SeedState.GAVE_UP
    }

    /**
     * Foreground fallback — retry one round when the user returns to the app in GAVE_UP / WAITING.
     * Throttled (60s by default) to prevent rapid foreground/background switches from hammering the network; the 31-province COUNT query is purely local and negligible.
     */
    suspend fun resumeSeedingIfNeeded(minIntervalMs: Long = 60_000L) {
        if (seedState == SeedState.RUNNING) return
        if (seedState != SeedState.GAVE_UP && seedState != SeedState.WAITING) return
        val now = AppClock.millis()
        if (now - lastSeedAttemptAt < minIntervalMs) return
        lastSeedAttemptAt = now
        runSeedRetryLoop(FOREGROUND_SEED_RETRY_MS)
    }

    /**
     * Whether the province has a "stranded gap": a past window day + 1 with no effective record, or a same-price fake record
     * (isStranded=false with the same price as **the previous window** — a real adjustment must change the price, so equal price and not stranded = a fake record).
     * Used by the back-fill trigger so a stranded window is not permanently lost behind a fake record once covered reaches the threshold.
     */
    private suspend fun hasStrandedGap(province: String, adjustDates: List<String>): Boolean {
        val today = AppClock.todayIn(CN_ZONE).format(KOIL_DATE_FMT)
        val grades = FuelGrades.ALL
        // All of this province's prices are read at once and the gap is judged in memory: "4 grades × all past windows" queried row by row
        // (about 25 windows × 4 × 2 SQL statements) would be tens of thousands of queries while back-filling 31 provinces and visibly slow the nationwide fill.
        val rows = runCatching { priceDao.getByProvince(province) }.getOrDefault(emptyList())
        if (rows.isEmpty()) return true
        // Within a province and grade, ordered ascending by effectiveDate (the SQL already sorts), used to take "the latest row < eff"
        val byGrade = rows.groupBy { it.grade }
        val byKey = rows.associateBy { it.grade to it.effectiveDate }
        val storedWindowsByGrade = byGrade.mapValues { (_, gradeRows) ->
            storedWindowDates(gradeRows.map { it.effectiveDate }, adjustDates)
        }
        // A window day is not past before 24:00 → strictly < today (today's window is not judged as a gap, avoiding a spurious back-fill)
        return adjustDates.filter { it < today }.any { w ->
            val eff = runCatching { LocalDate.parse(w).plusDays(1).toString() }.getOrNull() ?: return@any false
            grades.any { key ->
                val e = byKey[key to eff]
                when {
                    e == null -> w !in storedWindowsByGrade[key].orEmpty()
                    !e.isStranded -> {
                        // Compare with "the previous window's price" rather than "the latest price ≤ eff": the latter (getLatestPrice) would return e itself,
                        // the primary key guarantees one row per day → the difference is always 0 → every real adjustment is misjudged as a gap and all 31 provinces are re-seeded over and over.
                        val prev = byGrade[key]?.lastOrNull { it.effectiveDate < eff }
                        prev != null && kotlin.math.abs(prev.price - e.price) < 1e-9
                    }
                    else -> false
                }
            }
        }
    }

    /**
     * Fetches one province's current-year (1 January to today) curve into koil_prices (primary key province+grade+effectiveDate, REPLACE), returning the number written.
     * Dedup compression: only the points where "the price changes" (adjustment days) are stored. The deviation pre-check getLatestPrice (latest price ≤ date) falls back to the latest adjustment day's price,
     * so carrying the previous price forward on non-adjustment days is semantically the same as storing every day — skipping repeats shrinks about 90% with no behaviour change.
     * Effective-date correction: when [adjustDates] (NDRC's authoritative window days) is passed, the lagging abapi date is merged into "the latest window day ≤ it",
     * aligning the database's effective date with the real adjustment day (9-27→9-24); an empty [adjustDates] degrades to abapi's original date.
     */
    private suspend fun seedProvince(province: String, adjustDates: List<String> = emptyList()): Int {
        val points = network.fetchYoujiaHistory(province)
        if (points.isEmpty()) return 0
        // The network request sits outside the transaction: delete, build and insert are atomic as a whole, so a mid-way exception leaves no half-seeded province
        return db.withTransaction {
        // Equal-price fake-record purge: an isStranded=false equal-price record produced by window archiving (e.g. 10-16 ¥8.63 identical to
        // 09-25 — a real adjustment must change the price, so equal price and not stranded = a fake change point) → delete it, letting the stranded idempotency key through.
        // Idempotent: a fake record is gone after one delete and a repeated back-fill does not delete again.
            try {
                priceDao.getNonStrandedByProvince(province)
                    .groupBy { it.grade }
                    .forEach { (_, list) ->
                        list.zipWithNext().forEach { (a, b) ->
                            if (kotlin.math.abs(b.price - a.price) < 1e-9) {
                                priceDao.deleteByKey(b.province, b.grade, b.effectiveDate)
                            }
                        }
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("KOiL", "same-price cleanup failed", e)
            }

            val today = AppClock.todayIn(CN_ZONE).format(KOIL_DATE_FMT)
            val yearStart = "${AppClock.todayIn(CN_ZONE).year}-01-01"
            // Rolling-year curve lower bound for an opening province: follow the earliest past window in the alignment
            // calendar rather than the natural-year New Year. Right after New Year the upstream range=year curve still covers
            // last year, so its earliest points predate this year's 1-1; anchoring the range to the calendar's earliest past
            // window keeps them, and the calendar still bounds the span. An established province keeps the natural-year start
            // (see [inSeedDateRange]), so stale history is never back-filled into it incrementally.
            val earliestPastWindow = adjustDates.filter { it < today }.minOrNull()
            val rangeStart = earliestPastWindow ?: yearStart
            // Idempotency key: province|grade|effective date (no duplicate insert on a repeated re-seed / back-fill); mutable: a change point removes the key when it overrides a stranded row
            val existing = priceDao.keysForProvince(province).toMutableSet()
            // Fresh/opening province: before seeding ran the live check may have written only the current round (one effective
            // date) into this province, so it still lacks a prior-year history basis and accepts last year's opening points.
            // A province already holding several rounds keeps the current-year-only basis so stale history is never back-filled
            // incrementally. The current-round-only single date is not enough to count as an established history.
            val existingEffDates = existing.mapNotNull {
                it.substringAfterLast("|").takeIf { d -> d.isNotBlank() }
            }
            val isFreshProvince = isOpeningProvince(existingEffDates)
            val writeLowerBound = seedWriteLowerBound(yearStart, rangeStart, isFreshProvince)
            val entities = mutableListOf<KOiLPriceEntity>()
            // The last seen price per grade: the key is the grade (92/95/98/0), and the first sighting also writes a row
            val lastPriceByGrade = mutableMapOf<String, Double>()
            val orderedPoints = points.sortedBy { it.date }
            // Only source points allowed by the province's lower bound participate in seeding and holding-price recovery.
            // An established province must not use a prior-year point to back-fill stranded rows into the previous year.
            val seededPoints = orderedPoints.filter { pt ->
                !pt.date.isBlank() && inSeedDateRange(pt.date, today, yearStart, rangeStart, isFreshProvince)
            }
            val firstPoint = seededPoints.firstOrNull()
            val openingPriceByGrade = mapOf(
                FuelGrades.GAS92 to reverseOpeningHeldPrice(firstPoint?.p92, firstPoint?.change92),
                FuelGrades.GAS95 to reverseOpeningHeldPrice(firstPoint?.p95, firstPoint?.change95),
                FuelGrades.GAS98 to reverseOpeningHeldPrice(firstPoint?.p98, firstPoint?.change98),
                FuelGrades.DIESEL0 to reverseOpeningHeldPrice(firstPoint?.p0, firstPoint?.change0),
            )
            val openingRecoveryWindows = leadingOpeningRecoveryWindows(adjustDates, firstPoint?.date)
            seededPoints.forEach { pt ->
                val eff = if (adjustDates.isEmpty()) pt.date else addOneDay(adjustToWindow(pt.date, adjustDates))
                // Write gate: an effective date > today (a source releasing next-day prices early on the window day) is always skipped,
                // waiting for the next day's merge to write it naturally — a "future effective" record never appears in the database
                if (eff > today) return@forEach
                pt.p92?.let { v -> if (lastPriceByGrade["92"] == null || kotlin.math.abs(v - lastPriceByGrade["92"]!!) > 1e-9) {
                    val key = "$province|${FuelGrades.GAS92}|$eff"
                    if (key !in existing) entities.add(KOiLPriceEntity(province, FuelGrades.GAS92, eff, v, "youjia.abapi.cn range=year merged-into-ndrc-window", false))
                    else {
                        // That effective date holds a stranded record (isStranded=true) but abapi shows a change in that window
                        // → delete the stranded row + insert the change point (restoring an adjustment wrongly replaced by stranding)
                        val row = priceDao.getPrice(province, FuelGrades.GAS92, eff)
                        if (row != null && row.isStranded) { priceDao.deleteByKey(province, FuelGrades.GAS92, eff); existing.remove(key); entities.add(KOiLPriceEntity(province, FuelGrades.GAS92, eff, v, "youjia.abapi.cn range=year merged-into-ndrc-window", false)) }
                    }
                    lastPriceByGrade["92"] = v
                } }
                pt.p95?.let { v -> if (lastPriceByGrade["95"] == null || kotlin.math.abs(v - lastPriceByGrade["95"]!!) > 1e-9) {
                    val key = "$province|${FuelGrades.GAS95}|$eff"
                    if (key !in existing) entities.add(KOiLPriceEntity(province, FuelGrades.GAS95, eff, v, "youjia.abapi.cn range=year merged-into-ndrc-window", false))
                    else {
                        val row = priceDao.getPrice(province, FuelGrades.GAS95, eff)
                        if (row != null && row.isStranded) { priceDao.deleteByKey(province, FuelGrades.GAS95, eff); existing.remove(key); entities.add(KOiLPriceEntity(province, FuelGrades.GAS95, eff, v, "youjia.abapi.cn range=year merged-into-ndrc-window", false)) }
                    }
                    lastPriceByGrade["95"] = v
                } }
                pt.p98?.let { v -> if (lastPriceByGrade["98"] == null || kotlin.math.abs(v - lastPriceByGrade["98"]!!) > 1e-9) {
                    val key = "$province|${FuelGrades.GAS98}|$eff"
                    if (key !in existing) entities.add(KOiLPriceEntity(province, FuelGrades.GAS98, eff, v, "youjia.abapi.cn range=year merged-into-ndrc-window", false))
                    else {
                        val row = priceDao.getPrice(province, FuelGrades.GAS98, eff)
                        if (row != null && row.isStranded) { priceDao.deleteByKey(province, FuelGrades.GAS98, eff); existing.remove(key); entities.add(KOiLPriceEntity(province, FuelGrades.GAS98, eff, v, "youjia.abapi.cn range=year merged-into-ndrc-window", false)) }
                    }
                    lastPriceByGrade["98"] = v
                } }
                pt.p0?.let { v -> if (lastPriceByGrade["0"] == null || kotlin.math.abs(v - lastPriceByGrade["0"]!!) > 1e-9) {
                    val key = "$province|${FuelGrades.DIESEL0}|$eff"
                    if (key !in existing) entities.add(KOiLPriceEntity(province, FuelGrades.DIESEL0, eff, v, "youjia.abapi.cn range=year merged-into-ndrc-window", false))
                    else {
                        val row = priceDao.getPrice(province, FuelGrades.DIESEL0, eff)
                        if (row != null && row.isStranded) { priceDao.deleteByKey(province, FuelGrades.DIESEL0, eff); existing.remove(key); entities.add(KOiLPriceEntity(province, FuelGrades.DIESEL0, eff, v, "youjia.abapi.cn range=year merged-into-ndrc-window", false)) }
                    }
                    lastPriceByGrade["0"] = v
                } }
            }
            // —— Back-filling stranded windows (stranding seeding) ——
            // A past window with no effective record in that window = stranded: insert a holding-price record (isStranded=true).
            // The holding price comes from the last source point at or before the window, the first point's reversible change,
            // or an already stored prior-year/prior-window row. Idempotent: existing rows and this run's pending rows are skipped.
            // A window day is not past before 24:00 → strictly < today (today's window is not back-filled early,
            // otherwise a stranded "effective next day" record would appear during the window day itself, treating the window day as effective from 00:00)
            fun hasChange(g: String, eff: String) = entities.any {
                !it.isStranded && it.province == province && it.grade == g && it.effectiveDate == eff
            }
            suspend fun storedHeldPrice(g: String, window: String): Double? =
                try {
                    priceDao.getLatestPrice(province, g, window)?.price?.takeIf { it > 0.0 }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("KOiL", "opening held-price lookup failed for $province/$g/$window: ${e.message}")
                    null
                }
            // Only windows whose "effective date has passed" are back-filled (window day + 1 < today). The effective day itself is not: youjia lags 1–2 days and
            // a window taking effect today still shows the previous round's price in its curve, so back-filling would write a wrong holding-price record
            // (past case: the 11-12 window took effect on 11-13, the site still showed 8.91 → the database ended up with "11-13 stranded 8.91").
            // The effective day's verdict is instead written directly by OilPriceDbSyncer after judging the live source's change, so the two bases never overlap.
            adjustDates.filter { w ->
                w >= writeLowerBound &&
                    runCatching { LocalDate.parse(w).plusDays(1).toString() < today }.getOrDefault(false)
            }.forEach { w ->
                val eff = runCatching { LocalDate.parse(w).plusDays(1).toString() }.getOrNull() ?: return@forEach
                // The holding price is abapi's last price ≤ the window day. When the yearly curve starts after an early
                // stranded window, reverse the first point's source-provided change to recover the price carried into it.
                // Without either basis the window stays missing instead of inventing a price.
                val keptPoint = seededPoints.lastOrNull { it.date <= w && !it.date.isBlank() }
                val canRecoverOpening = keptPoint == null && w in openingRecoveryWindows
                val opening92 = if (canRecoverOpening) openingPriceByGrade[FuelGrades.GAS92] else null
                val opening95 = if (canRecoverOpening) openingPriceByGrade[FuelGrades.GAS95] else null
                val opening98 = if (canRecoverOpening) openingPriceByGrade[FuelGrades.GAS98] else null
                val opening0 = if (canRecoverOpening) openingPriceByGrade[FuelGrades.DIESEL0] else null
                val held92 = firstValidHeldPrice(keptPoint?.p92, opening92) ?: storedHeldPrice(FuelGrades.GAS92, w)
                val held95 = firstValidHeldPrice(keptPoint?.p95, opening95) ?: storedHeldPrice(FuelGrades.GAS95, w)
                val held98 = firstValidHeldPrice(keptPoint?.p98, opening98) ?: storedHeldPrice(FuelGrades.GAS98, w)
                val held0 = firstValidHeldPrice(keptPoint?.p0, opening0) ?: storedHeldPrice(FuelGrades.DIESEL0, w)
                // Stranding back-fill: only past windows "not present in the database" (hasChange prevents duplicating this run's new change points);
                // existing rows (adjustment or stranded) are never deleted or touched — deleting an existing adjustment record would strand everything.
                if (held92 != null && !hasChange(FuelGrades.GAS92, eff) && ("$province|${FuelGrades.GAS92}|$eff") !in existing) {
                    entities.add(KOiLPriceEntity(province, FuelGrades.GAS92, eff, held92, "ndrc-window stranded hold (abapi)", false, true))
                }
                if (held95 != null && !hasChange(FuelGrades.GAS95, eff) && ("$province|${FuelGrades.GAS95}|$eff") !in existing) {
                    entities.add(KOiLPriceEntity(province, FuelGrades.GAS95, eff, held95, "ndrc-window stranded hold (abapi)", false, true))
                }
                if (held98 != null && !hasChange(FuelGrades.GAS98, eff) && ("$province|${FuelGrades.GAS98}|$eff") !in existing) {
                    entities.add(KOiLPriceEntity(province, FuelGrades.GAS98, eff, held98, "ndrc-window stranded hold (abapi)", false, true))
                }
                if (held0 != null && !hasChange(FuelGrades.DIESEL0, eff) && ("$province|${FuelGrades.DIESEL0}|$eff") !in existing) {
                    entities.add(KOiLPriceEntity(province, FuelGrades.DIESEL0, eff, held0, "ndrc-window stranded hold (abapi)", false, true))
                }
            }
            if (entities.isEmpty()) return@withTransaction 0
            entities.chunked(500).forEach { priceDao.insertAll(it) }
            return@withTransaction entities.size
        }
    }
}
