package com.llpop.koil.data.oil

import android.util.Log
import androidx.room.withTransaction
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.local.entity.KOiLPriceEntity
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.AppClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate

/** Maximum sensible span between two adjacent window days: normally about 14 days, at most about 24 around long holidays; beyond that the holiday set counts as broken */
private const val MAX_WINDOW_SPAN_DAYS = 30L

/** Spacing of one adjustment window: 10 workdays */
private const val WORKDAYS_PER_WINDOW = 10

/**
 * Most recent prior-year windows kept when projecting the current year.
 * Across the New Year the first rounds still carry the last round of the previous year as their baseline;
 * dropping those tail windows left the estimator / status engine with no real previous-window anchor and fell back to a guessed date.
 */
private const val TAIL_PRIOR_YEAR_WINDOWS = 2

/** Upper bound for catching up from a stale anchor to the first upcoming cross-year window. */
private const val MAX_FORWARD_WINDOWS_UNTIL_TODAY = 26

/** Holiday and make-up-workday rules used by window projection. */
internal class WorkdayCalendar(
    private val holidaySet: Set<String>,
    private val workdaySet: Set<String>,
) {
    fun isWorkday(date: LocalDate): Boolean {
        val s = date.toString()
        if (s in workdaySet) return true
        if (date.dayOfWeek.value >= 6) return false
        return s !in holidaySet
    }

    /** Returns the [workdayCount]-th workday after [from], or null when the guard or span gate rejects the calendar. */
    fun nthWorkdayAfter(
        from: LocalDate,
        workdayCount: Int = WORKDAYS_PER_WINDOW,
        maxSpanDays: Long = MAX_WINDOW_SPAN_DAYS,
    ): LocalDate? {
        var d = from.plusDays(1)
        var n = 0
        var guard = 0
        while (guard++ < 400) {
            if (isWorkday(d)) n++
            if (n == workdayCount) {
                return if (java.time.temporal.ChronoUnit.DAYS.between(from, d) <= maxSpanDays) d else null
            }
            d = d.plusDays(1)
        }
        return null
    }

    /** Returns the [workdayCount]-th workday before [from], with the same safety gates as forward projection. */
    fun nthWorkdayBefore(
        from: LocalDate,
        workdayCount: Int = WORKDAYS_PER_WINDOW,
        maxSpanDays: Long = MAX_WINDOW_SPAN_DAYS,
    ): LocalDate? {
        var d = from.minusDays(1)
        var n = 0
        var guard = 0
        while (guard++ < 400) {
            if (isWorkday(d)) n++
            if (n == workdayCount) {
                return if (java.time.temporal.ChronoUnit.DAYS.between(d, from) <= maxSpanDays) d else null
            }
            d = d.minusDays(1)
        }
        return null
    }
}

/**
 * Projects exactly one window after [anchor]. Unlike [calculateAdjustWindowDates], the result is allowed to cross a calendar-year boundary.
 * Returns null for an invalid anchor or an untrustworthy holiday span; callers must not substitute a fixed 14-day date.
 */
internal fun calculateNextAdjustWindowDate(
    anchor: String,
    holidaySet: Set<String>,
    workdaySet: Set<String>,
): String? {
    val anchorDate = try {
        LocalDate.parse(anchor)
    } catch (e: Exception) {
        return null
    }
    return WorkdayCalendar(holidaySet, workdaySet)
        .nthWorkdayAfter(anchorDate)
        ?.toString()
}

/**
 * Projects the window days of [year] from an anchor (ascending, past and future).
 *
 * Rule: one window every 10 workdays, effective at 24:00, postponed at holidays, make-up workdays count as workdays.
 * Pure function, never touches network/storage/clock (the year is passed in), so it can be unit-tested directly.
 *
 * The result is **strictly year-scoped**: every returned date belongs to [year], so a projection can be archived under
 * that year as-is. The anchor only seeds the projection chain; it joins the result only when it falls inside [year]
 * (a late-December anchor kept in a next-year projection would otherwise leak into the archived previous-year list).
 * Callers that also need the last prior-year windows as a baseline use [withPriorYearTail] explicitly.
 *
 * @param anchor A known window day (from a data source)
 * @param year Target year: only windows inside that year are returned
 * @return Ascending window days; an empty list when the anchor is invalid or the holiday set is untrustworthy (the guard bound is exhausted),
 *   and the caller degrades to the data source's original date as "calendar not ready", **never** substituting a fallback value for a window day
 */
internal fun calculateAdjustWindowDates(
    anchor: String,
    year: Int,
    holidaySet: Set<String>,
    workdaySet: Set<String>,
): List<String> {
    val yearStart = LocalDate.of(year, 1, 1)
    val yearEnd = LocalDate.of(year, 12, 31)
    val anchorDate = try { LocalDate.parse(anchor) } catch (e: Exception) { return emptyList() }
    val workdayCalendar = WorkdayCalendar(holidaySet, workdaySet)
    // Reaching the guard bound means the holiday set is no longer trustworthy (a whole year marked as holiday, or workdaySet empty
    // and holidaySet covering the whole year). Here **no** ±14-day style value may stand in for a window day:
    // the returned value would be written into the DataStore cache and used as the legal-date whitelist of purgeIllegalEffectiveDates,
    // so the whole year's calendar degrades into "one window every 14 days" and both the adjustment count and the legal effective-date set go wrong.
    // Returning null voids the whole calendar and the upper layer degrades to the data source's original date as "calendar not ready".
    val result = sortedSetOf<String>()
    // The anchor is a real window day by definition; it joins this year's list only when it belongs to the target year.
    if (!anchorDate.isBefore(yearStart) && !anchorDate.isAfter(yearEnd)) result.add(anchorDate.toString())
    // Forward projection (later windows inside the target year)
    var cur = anchorDate
    while (true) {
        cur = workdayCalendar.nthWorkdayAfter(cur) ?: return emptyList()
        if (cur.isAfter(yearEnd)) break
        if (!cur.isBefore(yearStart)) result.add(cur.toString())
    }
    // Backward projection stops at the year boundary: earlier windows of the target year join the list, the prior year is out of scope.
    cur = anchorDate
    while (true) {
        cur = workdayCalendar.nthWorkdayBefore(cur) ?: return emptyList()
        if (cur.isBefore(yearStart)) break
        result.add(cur.toString())
    }
    return result.toList()
}

/**
 * Prepends the at most [TAIL_PRIOR_YEAR_WINDOWS] most recent windows before [year] to a year-scoped calendar ([yearDates]
 * as returned by [calculateAdjustWindowDates]).
 *
 * Only the **active** calendar carries this tail: right after New Year the estimator and the status engine resolve
 * "the last window < today" from it, and without the tail that anchor came back null at the year boundary and the
 * chain fell back to a guessed "next − 14 days" date. Archived per-year calendars and statistics stay year-scoped.
 */
internal fun withPriorYearTail(
    yearDates: List<String>,
    year: Int,
    holidaySet: Set<String>,
    workdaySet: Set<String>,
): List<String> {
    if (yearDates.isEmpty()) return yearDates
    val yearStart = LocalDate.of(year, 1, 1)
    val workdayCalendar = WorkdayCalendar(holidaySet, workdaySet)
    val tail = mutableListOf<String>()
    var cur = try { LocalDate.parse(yearDates.first()) } catch (e: Exception) { return yearDates }
    repeat(TAIL_PRIOR_YEAR_WINDOWS) {
        // An untrustworthy holiday set yields no tail rather than a guessed one; the year list itself is already valid.
        val prev = workdayCalendar.nthWorkdayBefore(cur) ?: return yearDates
        if (!prev.isBefore(yearStart)) return yearDates
        tail.add(0, prev.toString())
        cur = prev
    }
    return tail + yearDates
}

/**
 * Fuel-price database window-calendar engine (split out of OilPriceDbSyncer, M-09, behaviour unchanged):
 * - anchor chain (the apizero API is gone, 4 levels):
 *   ① xxapi date−1 →
 *   ③ the abapi yearly curve's latest adjustment date (effective date − 3) → ④ calculateAdjustDates locally projecting the yearly window calendar
 * - in-memory + persisted cache reuse (a restart never degrades to empty); a cache hit still purges fake dates as usual
 * - idempotent purge of fake effective dates (purgeIllegalEffectiveDates)
 *
 * Mechanism details in docs/fuel-price-database.md.
 */
internal class OilPriceAdjustCalendar(
    private val network: OilPriceNetwork,
    private val settings: AppSettings,
    private val priceDao: KOiLPriceDao,
    private val db: AppDatabase,
) {

    companion object {
        /** Total budget for the whole window-calendar chain: NDRC pagination + holiday CDN may stack even in parallel, and a timeout degrades */
        private const val ADJUST_DATES_TOTAL_TIMEOUT_MS = 20_000L

        /**
         * Automatically purges fake effective dates (deletes only "same-price isolated days").
         *
         * Safety gate: before deleting, confirm row by row that isStranded=false and the price is exactly equal to the previous non-stranded
         * record of the same province and grade; a real adjustment always changes the price, and a same-price adjustment is stranded and never written as non-stranded.
         * Any calendar offset only makes more dates suspicious; it never misjudges a "price-changing record" as deletable;
         * before deletion the dates / province count / row count / kept row count go to the log for verification.
         */
        private const val AUTO_PURGE_ENABLED = true
    }

    /** Cache of the projected authoritative window days for the year (anchor = the secondary source's next_adjust_date + chinese-days holiday projection; empty on failure → degrade) */
    @Volatile
    private var cachedAdjustDates: List<String>? = null

    /**
     * The year that owns a projected active calendar. The active list may carry a few prior-year tail windows at its head,
     * so the year is identified by the last entry (the forward projection runs to the end of the target year), never the first.
     */
    private fun projectedYearOf(dates: List<String>): String? = dates.lastOrNull()?.take(4)

    /**
     * Primary source abapi yearly curve → latest price-change day (effective date) − 3 days = the real adjustment window day.
     * Measured (2026): all 18 price changes matched an NDRC announcement window (offset 1–4 days, the latest 4 all 3 days);
     * returns null when the curve fails / has no change (the caller keeps degrading).
     */
    private suspend fun abapiAnchor(): String? {
        val points = network.fetchYoujiaHistory(settings.koilDefaultProvince())
        var last: Double? = null
        var change: String? = null
        points.forEach { pt ->
            val p = pt.p92
            if (p != null) {
                if (last != null && kotlin.math.abs(p - last) > 1e-9) change = pt.date
                last = p
            }
        }
        return change?.let { runCatching { LocalDate.parse(it).minusDays(3).toString() }.getOrNull() }
    }

    /**
     * Returns the year's authoritative window days (ascending, past and future).
     * Anchor = the secondary source's next_adjust_date; holidays = chinese-days (holidays + make-up workdays);
     * rule: one window every 10 workdays, effective at 24:00, postponed at holidays, make-up workdays count as workdays.
     * It back-projects from the anchor to the year's first adjustment and forward-projects to the year's end. Cache reuse; emptyList on failure (degrade to abapi's original date).
     */
    suspend fun getAdjustDates(): List<String> =
        // Total budget 20s: a timeout returns empty and the caller degrades as "calendar not ready" (abapi's original date / WAITING retry),
        // never letting the first screen wait forever on a weak network. A cache hit is near-instant and unaffected.
        withTimeoutOrNull(ADJUST_DATES_TOTAL_TIMEOUT_MS) { getAdjustDatesInner() } ?: emptyList()

    private suspend fun getAdjustDatesInner(): List<String> {
        val currentYear = AppClock.todayIn(CN_ZONE).year.toString()
        // 1) In-memory cache first (also invalidated across a year boundary — an app that does not restart across New Year — cleared to go to persistence/recompute)
        cachedAdjustDates?.let { dates ->
            if (projectedYearOf(dates) == currentYear) return dates
            cachedAdjustDates = null
        }
        // 2) Persisted cache (reuse the last projected window days after a restart, ruling out an empty degrade from a temporary secondary-source failure → fake effective dates)
        val persisted = settings.priceDbAdjustDates.first().let { s ->
            if (s.isBlank()) emptyList() else s.split(",").map { it.trim() }.filter { it.isNotBlank() }
        }
        // Calendar of the previous year kept across a year boundary: used only as a fallback when this projection fails, never written into the cache, never used for purging
        var staleFromLastYear: List<String>? = null
        if (persisted.isNotEmpty()) {
            // Format check: a calendar written before the persisted schema marker cannot be reused — the year check alone cannot
            // tell an older one-year-scoped projection apart from a current one, so a stale list would otherwise keep bypassing recompute after an upgrade.
            val persistedFormat = settings.priceDbCalendarFormat.first()
            if (persistedFormat != AppSettings.PRICE_DB_CALENDAR_FORMAT) {
                cachedAdjustDates = null
                staleFromLastYear = persisted
            } else {
                // Year-boundary check: the cached calendar's year ≠ this year → void and recompute (after New Year it rolls to the new calendar automatically,
                // the yearly adjustment count restarts from zero and new windows are stored incrementally, no clearing or reinstall needed)
                val yearOfCache = projectedYearOf(persisted)
                if (yearOfCache != currentYear) {
                    // Only the in-memory cache is voided, **the persisted one is not deleted**: if it were cleared first on a weak-network first launch on 1 January,
                    // a failed projection for that year would leave no calendar at all — the settings page's "next adjustment" row disappears
                    // and the adjustment count falls back to a DISTINCT count polluted by fake effective dates.
                    // The new calendar overwrites the old value when computed and written, so no up-front cleanup is needed.
                    cachedAdjustDates = null
                    staleFromLastYear = persisted
                } else {
                    cachedAdjustDates = persisted
                    // Cache reads do no full-table DISTINCT / delete: getAdjustDates is called frequently by sync, seed decisions and
                    // settings status refreshes, and a read path that writes is both slower and harder to reason about.
                    // Cleanup moved to the maintenance entry triggered when the settings page opens; only same-price isolated days are deleted (see AUTO_PURGE_ENABLED).
                    return persisted
                }
            }
        }
        // 3) Fetch and project (only when there is no cache at all)
        // Anchor fallback chain (the apizero API is gone; same-source backup with xxapi first):
        // ① xxapi date−1 → ② the primary abapi yearly curve's latest adjustment date (effective date − 3 days,
        // measured 18/18 matching NDRC announcements) → ④ NDRC announcements (title year + month/day = authoritative window day,
        // including stranded windows; but it is a web scrape, and any change in the announcement format yields an empty fetch → skipped automatically, never affecting the main anchor)
        // Anchor-hit source recording (multi-source consistency display) — the source follows the node actually hit
        var anchorSource = ""
        val anchor = network.fetchAnchorWindowDate()?.also { anchorSource = it.source }?.date
            ?: abapiAnchor().also { if (it != null) anchorSource = "abapi" }
            ?: runCatching { network.fetchNdrcAdjustDates() }.getOrNull()
                ?.lastOrNull()?.also { anchorSource = "ndrc" }
        if (anchor == null) {
            // Never projected successfully and the secondary source failed → degrade (seedProvince uses abapi's original date).
            // Across a year boundary the previous-year calendar can still decide "the latest window", better than coming away empty-handed, but it is not used for purging.
            settings.setPriceDbLastAnchorSource("none")
            return staleFromLastYear ?: emptyList()
        }
        settings.setPriceDbLastAnchorSource(anchorSource)
        val todayYear = AppClock.todayIn(CN_ZONE).year
        // Fetch holidays for this year plus one either side (back/forward projection may cross a year; a missing year is empty → that year is projected on plain workdays)
        val holidaySet = mutableSetOf<String>()
        val workdaySet = mutableSetOf<String>()
        // Three years fetched in parallel: serially on a weak network, 3 years × 3 CDNs timing out level by level drags the first screen to minutes
        coroutineScope {
            val results = listOf(todayYear - 1, todayYear, todayYear + 1)
                .map { y -> async { network.fetchChinaHolidays(y) } }
                .awaitAll()
            results.forEach { h ->
                holidaySet.addAll(h.holidayDates)
                workdaySet.addAll(h.workdayDates)
            }
        }
        val yearDates = calculateAdjustWindowDates(anchor, todayYear, holidaySet, workdaySet)
        if (yearDates.isNotEmpty()) {
            // The active calendar prepends the short prior-year tail as the latest real round's baseline; the tail never enters
            // an archived year list (archives come from the year-scoped projection below).
            val dates = withPriorYearTail(yearDates, todayYear, holidaySet, workdaySet)
            cachedAdjustDates = dates
            // Prior-year full projection for the archived alignment calendar: the upstream yearly curve still carries last year's
            // history right after New Year, and those points must snap to last year's real windows. Same anchor + same holiday rules,
            // strictly scoped to that year so the archive never mixes in the anchor's year or the year before.
            val priorYear = calculateAdjustWindowDates(anchor, todayYear - 1, holidaySet, workdaySet)
            // Persist the current-year main calendar; the prior-year full projection goes into the per-year archive so the
            // statistics / record page can resolve last year's windows after the annual projection rolls over.
            settings.setPriceDbAdjustDates(dates, mapOf((todayYear - 1).toString() to priorYear))
            purgeIllegalEffectiveDates(dates)
            return dates
        }
        // Projection failed (bad anchor / untrustworthy holiday set): the previous-year calendar is a read-only fallback, neither cached nor used for purging
        return staleFromLastYear ?: emptyList()
    }

    /**
     * The last successfully projected current-year calendar, or empty when projection has not succeeded this session.
     * The degraded previous-year fallback is deliberately excluded: seeding and the estimator must not treat a non-ready
     * projection as an authoritative window grid.
     */
    suspend fun getActiveAdjustDates(): List<String> {
        getAdjustDates() // populate caches; on failure cachedAdjustDates stays null
        return cachedAdjustDates?.takeIf { it.isNotEmpty() } ?: emptyList()
    }

    /**
     * Seeder-only alignment calendar: the active projection merged with the archived full previous-year list, sorted.
     * Right after New Year the upstream rolling curve still carries last year's history; those points must snap to last year's
     * real windows. Both lists are filtered to real calendar years, so one stray date never pulls the seeder's range start
     * into a year with no authoritative windows. Returns empty when the active calendar is not ready, so callers keep the
     * WAITING / degrade discipline.
     */
    suspend fun getAlignmentWindowDates(): List<String> {
        val active = getActiveAdjustDates()
        if (active.isEmpty()) return emptyList()
        val prevYear = (AppClock.todayIn(CN_ZONE).year - 1).toString()
        val archived = settings.priceDbWindowCalendars.first()[prevYear].orEmpty()
            .filter { it.startsWith(prevYear) }
        return (active + archived).distinct().sorted()
    }

    /**
     * Resolves the next window even when the strict annual projection ends at 12-31.
     *
     * The annual list remains year-scoped for statistics and effective-date purging. This method is deliberately limited to
     * the upcoming rolling window: first use an in-year future date, then a persisted future API/calendar archive, and only
     * extend from the latest known past window when the adjacent holiday years were fetched successfully. Missing holiday
     * data returns null instead of treating an unknown statutory holiday as an ordinary weekday.
     */
    suspend fun getUpcomingWindowDate(
        today: LocalDate = AppClock.todayIn(CN_ZONE),
    ): LocalDate? = withTimeoutOrNull(ADJUST_DATES_TOTAL_TIMEOUT_MS) {
        getUpcomingWindowDateInner(today)
    }

    private suspend fun getUpcomingWindowDateInner(today: LocalDate): LocalDate? {
        fun parseDate(raw: String?): LocalDate? =
            raw?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

        val annualDates = getAdjustDates().mapNotNull(::parseDate)
        annualDates.firstOrNull { !it.isBefore(today) }?.let { return it }

        val archivedNext = parseDate(OilPriceDateUtil.normalize(settings.priceDbNextAdjustment.first()))
        if (archivedNext != null && !archivedNext.isBefore(today)) return archivedNext

        var current = annualDates.lastOrNull { it.isBefore(today) }
            ?: archivedNext?.takeIf { it.isBefore(today) }
            ?: parseDate(OilPriceDateUtil.normalize(settings.priceDbPrevNextAdjustment.first()))
            ?: return null

        // A stale anchor older than the previous annual calendar is not safe to roll forward through many windows.
        if (current.year < today.year - 1) return null

        val holidaysByYear = mutableMapOf<Int, OilPriceNetwork.ChinaHolidays?>()

        suspend fun holidaySetsAround(date: LocalDate): Pair<Set<String>, Set<String>>? {
            val years = buildList {
                add(date.year)
                // The span gate allows at most 30 days, so a December window can only cross into the next calendar year.
                if (date.plusDays(MAX_WINDOW_SPAN_DAYS).year != date.year) add(date.year + 1)
            }.distinct()

            val missingYears = years.filterNot { holidaysByYear.containsKey(it) }
            if (missingYears.isNotEmpty()) {
                coroutineScope {
                    missingYears
                        .map { year -> async { year to network.fetchChinaHolidaysOrNull(year) } }
                        .awaitAll()
                        .forEach { (year, holidays) -> holidaysByYear[year] = holidays }
                }
            }

            if (years.any { holidaysByYear[it] == null }) return null

            val holidays = years.mapNotNull { holidaysByYear[it]?.holidayDates }.flatten().toSet()
            val workdays = years.mapNotNull { holidaysByYear[it]?.workdayDates }.flatten().toSet()
            return holidays to workdays
        }

        repeat(MAX_FORWARD_WINDOWS_UNTIL_TODAY) {
            val (holidays, workdays) = holidaySetsAround(current) ?: return null
            val next = calculateNextAdjustWindowDate(current.toString(), holidays, workdays)
                ?.let(::parseDate)
                ?: return null
            if (!next.isAfter(current)) return null
            if (!next.isBefore(today)) return next
            current = next
        }
        return null
    }

    /**
     * Idempotently purges fake effective dates: deletes isolated records whose effectiveDate is not any "window day + 1".
     * Origin: the degraded path when the window calendar is empty writes "data source's original date + 1" as the effective date
     * (e.g. abapi 09-26 → 09-27); left alone it pollutes both the latest effective date and the DISTINCT date count.
     */
    suspend fun purgeIllegalEffectiveDates(dates: List<String>) {
        val legal = dates.map { addOneDay(it) }.toSet()
        // Only "fake dates inside the current year's window-calendar range" are purged: effective dates from 1-1 to 12-31 of this year outside the legal window+1 set
        // (e.g. 09-27 written by a degraded seed); dates of past years are all kept — seeding is a one-off start plus an incremental model,
        // and after the 2026 start no reseed or clear happens in 2027, history keeps accumulating.
        val yearStart = "${AppClock.todayIn(CN_ZONE).year}-01-01"
        val yearEnd = "${AppClock.todayIn(CN_ZONE).year}-12-31"
        val badDates = priceDao.distinctEffectiveDates().filter {
            it in yearStart..yearEnd && it !in legal
        }
        if (badDates.isEmpty()) return

        // Fetch all rows of the suspicious dates first; a query failure is only logged and nothing is deleted (cancellation must keep propagating)
        val rows = try {
            priceDao.getByEffectiveDates(badDates)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("KOiL", "purge detail query failed: ${e.javaClass.simpleName} ${e.message}")
            return
        }
        if (rows.isEmpty()) return

        // Safety gate: delete only "non-stranded + same price as the previous non-stranded record of the same province and grade" isolated fake points.
        // A real adjustment always changes the price; a same-price adjustment is stranded (isStranded=true) and is never deleted here.
        // A calendar offset only makes more dates suspicious; it never misjudges a "price-changing record" as a same-price fake point.
        val suspicious = mutableListOf<KOiLPriceEntity>()
        for (row in rows) {
            if (row.isStranded) continue
            val prev = try {
                priceDao.getPriceBefore(row.province, row.grade, row.effectiveDate)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("KOiL", "purge prev query failed for ${row.province}/${row.grade}/${row.effectiveDate}: ${e.javaClass.simpleName}")
                null
            }
            if (prev != null && kotlin.math.abs(prev.price - row.price) <= 1e-9) {
                suspicious.add(row)
            }
        }

        val detail = badDates.sorted().map { date ->
            val dayRows = rows.filter { it.effectiveDate == date }
            val daySuspicious = suspicious.count { it.effectiveDate == date }
            "$date=${dayRows.map { it.province }.distinct().size} provinces/${dayRows.size} rows (purgeable $daySuspicious)"
        }.joinToString(", ")

        if (!AUTO_PURGE_ENABLED) {
            Log.w(
                "KOiL",
                "purge skipped (AUTO_PURGE_ENABLED=false): ${badDates.size} suspicious effective dates, " +
                    "total ${rows.size} rows, detail=[${detail.take(400)}]",
            )
            return
        }

        try {
            db.withTransaction {
                suspicious.forEach { row ->
                    priceDao.deleteByKey(row.province, row.grade, row.effectiveDate)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("KOiL", "purge failed: ${e.javaClass.simpleName} ${e.message}; detail=[${detail.take(400)}]")
            return
        }
        Log.w(
            "KOiL",
            "purge applied: ${badDates.size} dates, ${rows.size} rows scanned, " +
                "${suspicious.size} same-price isolated rows deleted, detail=[${detail.take(400)}]",
        )
    }

    /** Public entry: purge isolated fake effective dates using the cached authoritative window calendar (idempotent; skipped when the calendar is empty).
     *  Called immediately when the settings page opens or refreshes its status, so leftover fake dates do not skew the "price-held days" and record counts. */
    suspend fun purgeIllegalEffectiveDatesIfReady() {
        val dates = settings.priceDbAdjustDates.first()
            .split(",").map { it.trim() }.filter { it.isNotBlank() }
        // Year-boundary gate: when the persisted calendar is still last year's, all its "legal effective dates" fall in last year,
        // and using it as the whitelist would judge every effective date of this year illegal (only the safety gate kept it from deleting everything).
        // Once the new calendar is written this passes naturally. The active list may carry prior-year tail windows at its head, so check the last entry;
        // only current-year windows form this year's legal whitelist.
        val currentYear = AppClock.todayIn(CN_ZONE).year.toString()
        if (dates.isNotEmpty() && dates.last().take(4) == currentYear) {
            purgeIllegalEffectiveDates(dates.filter { it.take(4) == currentYear })
        }
    }
}
