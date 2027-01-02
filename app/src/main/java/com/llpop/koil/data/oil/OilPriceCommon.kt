package com.llpop.koil.data.oil

import com.llpop.koil.data.settings.AppSettings
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Shared fuel-price database utilities (split out of OilPriceDbSyncer, M-09):
 * window-date normalization, effective-date conversion and default-province resolution — shared by the window calendar, the seeder and the syncer,
 * pulled to file level so they no longer reference each other's private implementations. Pure functions / pure parsing, no behaviour change.
 */

/**
 * Time zone of the fuel-price window: **fixed to Beijing time**, never the device time zone.
 *
 * The adjustment window is a policy moment opening at 24:00 China time; a phone travelling abroad that switches to UTC-5 does not move it.
 * `systemDefault()` was used once, and every window inference shifted by a day on devices outside UTC+8.
 */
internal val CN_ZONE: java.time.ZoneId = java.time.ZoneId.of("Asia/Shanghai")

/** One date format for the whole chain (formerly OilPriceDbSyncer.DATE_FMT) */
internal val KOIL_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

/** Maximum plausible lag for a legacy stored date after the final window in an archived calendar. */
private const val LEGACY_LAST_WINDOW_GRACE_DAYS = 7L

/** Normalization: corrects abapi's lagging date to "the nearest authoritative window day ≤ it"; keeps the original date when the window is empty or not found (degradation) */
internal fun adjustToWindow(date: String, adjustDates: List<String>): String {
    if (adjustDates.isEmpty()) return date
    var target: String? = null
    for (w in adjustDates) {
        if (w <= date) target = w else break
    }
    return target ?: date
}

/**
 * Whether a province still lacks an established history and should accept prior-year opening points on seeding.
 * The live check may have written only the current round (one effective date) before seeding ran; that single date is not
 * enough to count as an established history. A province already holding several distinct rounds keeps the current-year-only basis.
 */
internal fun isOpeningProvince(existingEffDates: Collection<String>): Boolean =
    existingEffDates.distinct().size <= 1

/** Actual effective trading date = the authoritative window day at 24:00 → the next day (window day + 1) */
internal fun addOneDay(date: String): String {
    return try { LocalDate.parse(date).plusDays(1).toString() } catch (e: Exception) { date }
}

/**
 * Whether an upstream curve point falls inside the seeding date range.
 *
 * A fresh (opening) province accepts points back to [rangeStart] — the earliest past window in the alignment calendar,
 * which sits in the prior year right after New Year — as its opening held-price basis. An already-populated province
 * keeps the current-year-only basis, starting at [yearStart], whatever the alignment calendar reaches back to.
 * A future point (later than today) is always rejected, whichever basis.
 */
internal fun inSeedDateRange(
    ptDate: String,
    today: String,
    yearStart: String,
    rangeStart: String,
    isFreshProvince: Boolean,
): Boolean {
    if (ptDate > today) return false
    return ptDate >= seedWriteLowerBound(yearStart, rangeStart, isFreshProvince)
}

/**
 * Earliest date a province is allowed to write while seeding: a fresh province may open last year's history,
 * while an established province keeps the current-year-only basis.
 */
internal fun seedWriteLowerBound(yearStart: String, rangeStart: String, isFreshProvince: Boolean): String =
    if (isFreshProvince) minOf(rangeStart, yearStart) else yearStart

/**
 * Alignment windows that the coverage verdict is responsible for: the current policy year only.
 * The archived full previous-year calendar stays in the alignment list for mapping source points to real windows,
 * but the upstream `range=year` curve covers a rolling twelve months; requiring an unreachable early prior-year
 * window would keep a freshly seeded province permanently uncovered and stuck in GAVE_UP.
 */
internal fun seedingCoverageWindows(alignmentWindows: Collection<String>, yearStart: String): List<String> =
    alignmentWindows.filter { it >= yearStart }

/** Recovers the held price before a source point when the source supplies that point's signed adjustment. */
internal fun reverseOpeningHeldPrice(price: Double?, change: Double?): Double? {
    if (price == null || change == null || !price.isFinite() || !change.isFinite()) return null
    val held = price - change
    return held.takeIf { it > 0.0 && kotlin.math.abs(change) < price }
}

/** First usable positive finite held price among source, reversed-opening and local-database candidates. */
internal fun firstValidHeldPrice(vararg candidates: Double?): Double? =
    candidates.firstNotNullOfOrNull { candidate ->
        candidate?.takeIf { it.isFinite() && it > 0.0 }
    }

/** Authoritative window day recovered from the stored effective trading day (effective day - 1). */
internal fun windowDateFromEffective(effectiveDate: String): String? =
    try { LocalDate.parse(effectiveDate).minusDays(1).toString() } catch (e: Exception) { null }

/** Policy year that owns a stored effective date. A window on 12-31 takes effect on 01-01 but belongs to the previous window year. */
internal fun windowYearFromEffective(effectiveDate: String): String? =
    windowDateFromEffective(effectiveDate)?.take(4)

/**
 * Leading windows whose missing hold row may use the price reversed from the first source change.
 *
 * The reversed pre-change price describes the holding price immediately before the first observed source point.
 * The source date lags the policy window, so its mapped window is eligible as a candidate until the real change row
 * occupies the same effective-date key; the immediately preceding window is the last earlier window that can share
 * that holding price. The caller still checks the primary key and the grade-specific recovered value. The price must
 * never be copied across an unknown number of earlier windows.
 */
internal fun leadingOpeningRecoveryWindows(
    windowDates: List<String>,
    firstSourceDate: String?,
): Set<String> {
    if (firstSourceDate.isNullOrBlank() || windowDates.isEmpty()) return emptySet()
    val mappedWindow = adjustToWindow(firstSourceDate, windowDates)
    val index = windowDates.indexOf(mappedWindow)
    if (index < 0) return emptySet()
    return buildSet {
        add(mappedWindow)
        if (index > 0) add(windowDates[index - 1])
    }
}

/** Window days whose policy moment (24:00 at the end of the window day) has already passed on [today]. */
internal fun occurredWindowDates(
    windowDates: Collection<String>,
    today: LocalDate,
): List<String> = windowDates.filter { window ->
    runCatching { LocalDate.parse(window) }.getOrNull()?.isBefore(today) == true
}

/**
 * Maps stored effective dates back to authoritative window days.
 *
 * Current rows use window day + 1, while older degraded builds could store the window day itself or a lagging source
 * date. Mapping through the authoritative calendar prevents those offset-but-real rows from being treated as missing.
 * Dates before the first window, or implausibly late dates after the final archived window, are ignored.
 */
internal fun storedWindowDates(
    storedEffectiveDates: Collection<String>,
    windowDates: Collection<String>,
): Set<String> {
    if (windowDates.isEmpty()) return emptySet()
    val sortedWindows = windowDates.toList().sorted()
    val authoritative = sortedWindows.toSet()
    return storedEffectiveDates.mapNotNull { effectiveDate ->
        // Canonical rows use window day + 1, while legacy source dates can be the window day itself or lag by a few days.
        // Snapping the stored date directly to the latest policy window <= it covers both representations.
        val mappedWindow = adjustToWindow(effectiveDate, sortedWindows)
        if (mappedWindow !in authoritative) return@mapNotNull null
        val mappedIndex = sortedWindows.binarySearch(mappedWindow)
        val nextWindow = sortedWindows.getOrNull(mappedIndex + 1)
        // The last archived window has no next boundary. Reject implausibly late dirty dates instead of letting them
        // prove that the final window was collected; normal source lag and the New Year effective day fit this grace.
        val upperBound = nextWindow ?: runCatching {
            LocalDate.parse(mappedWindow).plusDays(LEGACY_LAST_WINDOW_GRACE_DAYS).toString()
        }.getOrNull()
        if (upperBound != null && effectiveDate > upperBound) null else mappedWindow
    }.toSet()
}

/** Effective dates whose effective day is before [today] and whose window has no stored row. */
internal fun missingSettledWindowEffectiveDates(
    windowDates: Collection<String>,
    storedEffectiveDates: Collection<String>,
    today: LocalDate,
): List<String> {
    val storedWindows = storedWindowDates(storedEffectiveDates, windowDates)
    return windowDates.mapNotNull { window ->
        val effective = addOneDay(window)
        val effectiveDate = try { LocalDate.parse(effective) } catch (e: Exception) { return@mapNotNull null }
        if (effectiveDate.isBefore(today) && window !in storedWindows) effective else null
    }
}

/**
 * Whether the live source may correct the database's "latest effective date".
 *
 * When the newest date in the database is already newer than the live source's date (the database advanced to a later window), it is not moved back,
 * otherwise one stale source snapshot would overwrite existing records with an earlier price.
 */
internal fun shouldReconcileWindow(latestDate: String?, liveDate: String): Boolean =
    latestDate == null || latestDate <= liveDate

/**
 * Whether the database already has a **real adjustment** record for today (if so this verification can be skipped).
 *
 * A date-only check misses corrections: a stranded kept-price record is written on the effective date itself (e.g. 11-13 stranded at 8.91);
 * counting that as "today already has a record" would make the real adjustment later reported by the live source (8.39) impossible to write,
 * and the user would keep seeing the old price. So stranded records **do not count** and must let the live source correct them.
 */
internal fun hasTodayAdjustment(latestDate: String?, latestIsStranded: Boolean?, today: String): Boolean =
    latestDate == today && latestIsStranded != true

/**
 * Whether this round produced "no price change" (the stranded criterion).
 *
 * - When the live source (xxapi) provides this round's [change], that wins: only `|change| ≈ 0` is stranded.
 *   A lagging source cannot fool it — this is the core fix of a past incident: the site pushed the date to 11-13 while
 *   the price stayed at the previous round's 8.91, so a price-difference check calls it "stranded" although the official price actually dropped 645 CNY/tonne.
 * - With only a historical-curve source (youjia), [change] is null and the check falls back to "sampled price vs latest price in the database".
 *   That cannot separate "really stranded" from "source not updated", so callers **must not conclude stranded from it**.
 */
internal fun priceUnchanged(
    change: Double?,
    sampledPrice: Double,
    latestPrice: Double?,
    eps: Double = 0.005,
): Boolean = if (change != null) {
    kotlin.math.abs(change) < eps
} else {
    latestPrice != null && kotlin.math.abs(latestPrice - sampledPrice) < eps
}

/**
 * Default-province resolution shared by sampling / seeding / notifications:
 * the user setting wins when valid, otherwise the first entry of the province list (formerly OilPriceDbSyncer.defaultProvince).
 */
internal suspend fun AppSettings.koilDefaultProvince(): String =
    defaultProvince.first().takeIf { it in Provinces.ALL } ?: Provinces.ALL[0]

/**
 * Whether startup should bypass the throttle and force one verification (pure decision; the caller writes the versionCode).
 *
 * Covers both shapes of "just upgraded": a versionCode was recorded and differs from the current one (upgraded from a build that recorded it);
 * no record (lastVer = 0) but a verification history exists (upgraded from a build that did not write this field yet). A fresh install meets neither
 * condition and follows the normal flow.
 *
 * **The auto-update switch wins**: when the user turned auto update off, an upgrade must not go online on their behalf — that would silently change their setting.
 * With the switch off it returns false; once the user turns it on, the 8-hour throttle and the window-expiry criterion take over.
 */
internal fun decideForceCheckOnLaunch(
    lastVer: Long,
    cur: Long,
    lastCheck: Long,
    autoOn: Boolean,
): Boolean {
    if (!autoOn) return false
    return if (lastVer == 0L) lastCheck > 0L else lastVer != cur
}

/**
 * Whether the last successful check is earlier than the effective moment of the most recent past window — if so the database price is definitely stale.
 *
 * Effective moment = 00:00 the day after the window day (the window takes effect at "24:00"), the same policy as the database's effectiveDate = window day + 1.
 * [prevWindow] is "the most recent past window day" (normalized yyyy-MM-dd); when empty or unparseable it
 * returns false and falls back to the 8-hour throttle — the conservative direction, never going online endlessly just because an archive is missing.
 * [lastCheck] of 0 (never checked successfully) returns true: the sooner the verification, the better.
 */
internal fun isPastLastEffectiveWindow(lastCheck: Long, prevWindow: String?): Boolean {
    if (lastCheck <= 0L) return true
    val prev = prevWindow?.takeIf { it.isNotBlank() } ?: return false
    val effectiveAt = runCatching {
        LocalDate.parse(prev).plusDays(1).atStartOfDay()
            .atZone(CN_ZONE).toInstant().toEpochMilli()
    }.getOrNull() ?: return false
    return lastCheck < effectiveAt
}
