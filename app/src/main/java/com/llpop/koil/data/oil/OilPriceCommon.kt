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

/** Normalization: corrects abapi's lagging date to "the nearest authoritative window day ≤ it"; keeps the original date when the window is empty or not found (degradation) */
internal fun adjustToWindow(date: String, adjustDates: List<String>): String {
    if (adjustDates.isEmpty()) return date
    var target: String? = null
    for (w in adjustDates) {
        if (w <= date) target = w else break
    }
    return target ?: date
}

/** Actual effective trading date = the authoritative window day at 24:00 → the next day (window day + 1) */
internal fun addOneDay(date: String): String {
    return try { LocalDate.parse(date).plusDays(1).toString() } catch (e: Exception) { date }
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
 * A date-only check misses corrections: V1.1.13 writes a "stranded" kept-price record on the effective date itself (e.g. 11-13 stranded at 8.91);
 * counting that as "today already has a record" would make the real adjustment later reported by the live source (8.39) impossible to write,
 * and the user would keep seeing the old price. So stranded records **do not count** and must let the live source correct them.
 */
internal fun hasTodayAdjustment(latestDate: String?, latestIsStranded: Boolean?, today: String): Boolean =
    latestDate == today && latestIsStranded != true

/**
 * Whether this round produced "no price change" (the stranded criterion).
 *
 * - When a live source (xxapi / ruseo) provides this round's [change], that wins: only `|change| ≈ 0` is stranded.
 *   A lagging source cannot fool it — this is the core fix of the V1.1.13 incident: youjia pushed the date to 11-13 while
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
