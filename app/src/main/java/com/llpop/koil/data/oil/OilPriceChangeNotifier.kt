package com.llpop.koil.data.oil

import android.content.Context
import com.llpop.koil.R
import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.reminder.KOiLReminderAlarm
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.AppClock
import kotlinx.coroutines.flow.first
import java.time.LocalDate

/**
 * Fuel-price database notifier (split out of OilPriceDbSyncer, M-09, behaviour unchanged).
 * Shared by the Worker and the settings page's "update now"; independent of sync success — window reminders survive a dead network.
 * Mechanism details in docs/fuel-price-database.md.
 */
internal class OilPriceChangeNotifier(
    private val settings: AppSettings,
    private val priceDao: KOiLPriceDao,
) {

    suspend fun notifyPriceChanges(context: Context) {
        if (!settings.notifyEnabled.first()) return

        // 1) Adjustment-effective notification: the latest effective date of the default province + default grade changed.
        // It fires only when the price really changed (prev == null or prev.price != newest.price) —
        // a stranded window (kept price) must not send an "adjusted to the same price" notice; an unchanged price only re-anchors lastNotified
        // so a later real adjustment still fires normally (no interference from a stale anchor).
        val province = settings.koilDefaultProvince()
        // The database stores grade codes; the label is only for the notification text
        val grade = settings.defaultOilGrade.first().let { FuelGrades.normalize(it) } ?: FuelGrades.GAS92
        val newest = priceDao.getLatestPrice(province, grade, AppClock.todayIn(CN_ZONE).format(KOIL_DATE_FMT))
        if (newest != null) {
            val lastNotified = settings.priceLastNotifiedDate.first()
            if (lastNotified.isBlank()) {
                // First activation: silently anchor the current effective date, no disturbance
                settings.setPriceLastNotifiedDate(newest.effectiveDate)
            } else if (newest.effectiveDate != lastNotified) {
                val today = AppClock.todayIn(CN_ZONE).format(KOIL_DATE_FMT)
                val prev = priceDao.getPrevious(province, grade, today)
                val priceChanged = prev == null || prev.price != newest.price
                // Two different reasons not to post, and they must not be folded into one flag: "nothing to announce"
                // is a normal outcome and still advances the anchor, while "blocked by the system" must not, or the
                // adjustment is consumed without ever being seen and no later check can replay it.
                if (shouldNotifyPriceChange(lastNotified, newest.effectiveDate, priceChanged)) {
                    val gradeDisplay = context.getString(FuelGrades.labelRes(grade))
                    val provinceLabel = context.getString(Provinces.labelRes(province))
                    val title = context.getString(R.string.koil_noti_title_price_adjust)
                    val message = if (prev != null && prev.effectiveDate < newest.effectiveDate) {
                        context.getString(
                            R.string.koil_noti_msg_price_adjust,
                            provinceLabel, gradeDisplay, prev.price, newest.price,
                        )
                    } else {
                        // Without a trustworthy previous adjustment date, "¥8.63 → ¥8.63" must not be shown; fall back to the single latest price
                        context.getString(
                            R.string.koil_noti_msg_price_latest,
                            provinceLabel, gradeDisplay, newest.price,
                        )
                    }
                    if (OilPriceNotifier.notify(context, title, message)) {
                        settings.setPriceLastNotifiedDate(newest.effectiveDate)
                    }
                } else {
                    // Nothing to announce: the anchor still moves, otherwise the same effective date would be judged
                    // again on every check. This is not "delivered" - it is "nothing was owed".
                    settings.setPriceLastNotifiedDate(newest.effectiveDate)
                }
            }
        }

        // 2) Reminder on the day before the window: the next unexpired window == tomorrow.
        // The rolling next archive can contain a cross-year date absent from the current annual list.
        val today = AppClock.todayIn(CN_ZONE)
        val todayStr = today.toString()
        val annualDates = settings.priceDbAdjustDates.first()
            .split(",").map { it.trim() }.filter { it.isNotBlank() }
        val adjustDates = mergeKnownWindowDates(
            annualDates = annualDates,
            archivedNextRaw = settings.priceDbNextAdjustment.first(),
        )
        if (adjustDates.isNotEmpty()) {
            val tomorrow = today.plusDays(1).toString()
            // Collapse to a non-empty string before judging: the criterion lives in the pure function, so no reliance on smart-cast of String?
            val next = adjustDates.firstOrNull { it >= today.toString() }.orEmpty()
            val reminded = settings.priceLastWindowReminded.first()
            if (shouldRemindWindowTomorrow(next, tomorrow, reminded)) {
                // Anchored only when it really went out: a blocked reminder stays due, so the next check after the
                // permission is granted delivers it instead of silently skipping the window
                if (OilPriceNotifier.notify(
                        context,
                        context.getString(R.string.koil_noti_title_window_tomorrow),
                        context.getString(R.string.koil_noti_msg_window_tomorrow, next),
                        OilPriceNotifier.NOTIFICATION_ID_WINDOW_REMINDER,   // dedicated id, never overwrites the adjustment notice
                    )
                ) {
                    settings.setPriceLastWindowReminded(next)
                }
            }

            // 3) Reminder on the window day itself: today == window day → "takes effect tonight at 24:00"
            // Trigger points: one-off Worker (exactly 00:05 on the window day) plus startup / 8-hour periodic fallback (notifyPriceChanges is idempotent and de-duplicated)
            if (adjustDates.contains(todayStr)) {
                val remindedDay = settings.priceLastWindowDayReminded.first()
                if (shouldRemindWindowToday(adjustDates, todayStr, remindedDay)) {
                    if (OilPriceNotifier.notify(
                            context,
                            context.getString(R.string.koil_noti_title_window_today),
                            context.getString(R.string.koil_noti_msg_window_today, todayStr),
                            OilPriceNotifier.NOTIFICATION_ID_WINDOW_DAY,   // dedicated id
                        )
                    ) {
                        settings.setPriceLastWindowDayReminded(todayStr)
                    }
                }
            }
        }
    }

    /**
     * Schedules a one-off "00:05 on the day" reminder Worker for the **next window day that has not arrived yet** (REPLACE: a calendar update or repeated scheduling overwrites the old task).
     * If today is itself a window day, the `> today` filter pushes the target to the following window — today's "takes effect at 24:00 tonight" reminder
     * is handled by [notifyPriceChanges] (called by the startup chain and the periodic Worker, idempotent via priceLastWindowDayReminded).
     * An empty calendar (never synced successfully) skips — the startup chain / periodic Worker reschedules after the first successful sync.
     */
    suspend fun scheduleWindowDayReminder(context: Context) {
        val todayStr = AppClock.todayIn(CN_ZONE).format(KOIL_DATE_FMT)
        val annualDates = settings.priceDbAdjustDates.first()
            .split(",").map { it.trim() }.filter { it.isNotBlank() }
        val next = mergeKnownWindowDates(
            annualDates = annualDates,
            archivedNextRaw = settings.priceDbNextAdjustment.first(),
        ).firstOrNull { it > todayStr } ?: return
        val dayAt = runCatching {
            LocalDate.parse(next).atTime(0, 5).atZone(CN_ZONE).toInstant().toEpochMilli()
        }.getOrNull() ?: return
        val delayMs = (dayAt - AppClock.millis()).coerceAtLeast(0L)

        // Alarm main chain (no permission needed, also wakes under Doze): "takes effect at 24:00 tonight" at 00:05 on the window day,
        // "tomorrow is a window day" at 09:00 the day before — the latter previously had to wait for an 8-hour periodic Worker to happen to run in daylight,
        // so a whole night without a run missed it; now it has a fixed point. Both go through notifyPriceChanges' date + de-duplication check,
        // so an early or repeated trigger at worst does nothing and never sends extra notifications.
        KOiLReminderAlarm.schedule(
            context,
            KOiLReminderAlarm.ACTION_PRICE_WINDOW_DAY,
            KOiLReminderAlarm.RC_PRICE_WINDOW_DAY,
            dayAt,
        )
        runCatching {
            LocalDate.parse(next).minusDays(1).atTime(9, 0).atZone(CN_ZONE).toInstant().toEpochMilli()
        }.getOrNull()?.takeIf { it > AppClock.millis() }?.let { prevAt ->
            KOiLReminderAlarm.schedule(
                context,
                KOiLReminderAlarm.ACTION_PRICE_WINDOW_PREV,
                KOiLReminderAlarm.RC_PRICE_WINDOW_PREV,
                prevAt,
            )
        }

        val request = androidx.work.OneTimeWorkRequestBuilder<OilPriceWindowDayWorker>()
            .setInitialDelay(delayMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()
        androidx.work.WorkManager.getInstance(context).enqueueUniqueWork(
            "KOiL_window_day_reminder",
            androidx.work.ExistingWorkPolicy.REPLACE,
            request,
        )
    }
}

/*
 * The three decisions below are top-level functions so they can be unit-tested: a wrong de-duplication decision either spams the user with the same window
 * or never delivers that reminder at all — both are issues "only a full real-device day would reveal".
 * The decisions depend on strings/booleans only and never touch DataStore or notification channels, so every combination runs on the JVM.
 */

/**
 * Whether the adjustment-effective notification should fire.
 *
 * @param lastNotified The last notified effective date (empty = first activation, anchor only, no disturbance)
 * @param newestDate The newest effective date in the database
 * @param priceChanged Whether the price really differs from the previous one (a stranded window's kept price does not count)
 */
internal fun shouldNotifyPriceChange(
    lastNotified: String,
    newestDate: String,
    priceChanged: Boolean,
): Boolean = lastNotified.isNotBlank() && newestDate != lastNotified && priceChanged

/** Whether the day-before reminder should fire: the next unexpired window is exactly tomorrow and it was never reminded */
internal fun shouldRemindWindowTomorrow(
    nextWindow: String,
    tomorrow: String,
    reminded: String,
): Boolean = nextWindow == tomorrow && reminded != nextWindow

/** Whether the window-day reminder should fire: today is a window day and it was not reminded yet today */
internal fun shouldRemindWindowToday(
    adjustDates: List<String>,
    today: String,
    remindedDay: String,
): Boolean = adjustDates.contains(today) && remindedDay != today
