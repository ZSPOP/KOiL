package com.llpop.koil.data.spend

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.llpop.koil.MainActivity
import com.llpop.koil.R
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.reminder.KOiLReminderAlarm
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.domain.logic.NumberFormat
import com.llpop.koil.util.AppClock
import com.llpop.koil.util.NotificationGate
import com.llpop.koil.util.bestEffort
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * The fuel-cost monthly report: notifies "how much the previous month's fuel cost" on the 1st at 08:00.
 *
 * The basis matches the home page's two columns: only actualAmount is counted, the previous month is the whole calendar month (1st to month end), and payable is ignored.
 *
 * Three design constraints:
 * (1) controlled by the "system notifications" master switch ([AppSettings.notifyEnabled]) — off means nothing is sent;
 * (2) idempotency relies on the "yyyy-MM" month marker in [AppSettings.monthSpendLastNotified], not timestamps —
 *    the same month rings at most once no matter how often the Worker, the boot catch-up or the launch catch-up triggers it;
 * (3) **no disturbance** when the previous month has no records at all (no "¥0.00" push), but the month marker is still written,
 *    otherwise a later back-entry of the previous month would be dug up and pushed again on the next launch.
 *
 * The monthly report uses its own channel (IMPORTANCE_DEFAULT): users can silence just the report in system settings
 * without turning off the price-change reminders too.
 */
internal class MonthSpendNotifier(
    private val settings: AppSettings,
    private val recordDao: KOiLRecordDao,
) {
    /**
     * The alarm and the WorkManager chains can collide within the same second, both read "not sent yet" and each send one.
     * One in-process mutex costs nothing and saves a duplicate notification.
     */
    private val gate = Mutex()

    /** Called on app start / Worker completion: catch up the previous month's report (if due and not yet sent), then schedule the next 1st at 08:00. */
    suspend fun syncOnLaunch(context: Context) {
        bestEffort { notifyLastMonthSpend(context) }
        scheduleNext(context)
    }

    /** Sends the previous month's report if due and not yet sent; silently returns when any precondition fails. */
    suspend fun notifyLastMonthSpend(context: Context) = gate.withLock {
        if (!settings.notifyEnabled.first()) return@withLock

        val now = AppClock.nowZoned()
        val lastNotified = settings.monthSpendLastNotified.first()
        if (!isMonthReportDue(now, lastNotified)) return@withLock

        val lastMonth = now.toLocalDate().minusMonths(1)
        // Left-closed, right-open: 1st 00:00 ~ this month's 1st 00:00, exactly the calendar month, needing no special case across the new year
        val start = lastMonth.withDayOfMonth(1).toString()
        val end = lastMonth.plusMonths(1).withDayOfMonth(1).toString()
        val total = recordDao.sumActual(start, end) ?: 0.0

        // A month with no records is still marked as handled, but nothing was sent: a later back-entry of that month
        // must not dig it up and push a report of a month the user already lived through
        if (total <= 0.0) {
            settings.setMonthSpendLastNotified(monthKey(lastMonth))
            return@withLock
        }

        val title = if (lastMonth.year == now.year) {
            context.getString(R.string.koil_noti_title_month_spend, lastMonth.monthValue)
        } else {
            context.getString(
                R.string.koil_noti_title_month_spend_year,
                lastMonth.year,
                lastMonth.monthValue,
            )
        }
        val message = context.getString(R.string.koil_noti_msg_month_spend, NumberFormat.moneyGrouped(total))
        // Only a report that really reached the system consumes the month. Marking it while the permission is missing
        // would lose it for good: granting the permission later would find the month already handled, and the next
        // attempt only comes with the following month.
        if (notify(context, title, message, monthKey(lastMonth))) {
            settings.setMonthSpendLastNotified(monthKey(lastMonth))
        }
    }

    /**
     * Schedules "the next month's 1st at 08:00" on two tracks:
     * (1) AlarmManager ([KOiLReminderAlarm], permission-free, wakes in Doze too, minute-level error) — the main chain;
     * (2) WorkManager (one-off, REPLACE semantics) — the fallback that still runs if the system kills the alarm.
     * Both chains share [AppSettings.monthSpendLastNotified] for dedup, so a collision still rings only once.
     */
    suspend fun scheduleNext(context: Context) {
        val now = AppClock.nowZoned()
        val today = now.toLocalDate()
        // On the 1st before 08:00 the target is today 08:00; past 08:00 it rolls to next month's 1st
        var target = today.withDayOfMonth(1).atTime(REPORT_HOUR, 0).atZone(now.zone)
        if (!target.isAfter(now)) {
            target = today.plusMonths(1).withDayOfMonth(1).atTime(REPORT_HOUR, 0).atZone(now.zone)
        }
        val triggerAt = target.toInstant().toEpochMilli()
        KOiLReminderAlarm.schedule(
            context,
            KOiLReminderAlarm.ACTION_MONTH_SPEND,
            KOiLReminderAlarm.RC_MONTH_SPEND,
            triggerAt,
        )
        val delayMs = (triggerAt - AppClock.millis()).coerceAtLeast(0L)
        val request = OneTimeWorkRequestBuilder<MonthSpendWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    /** Posts the report and reports whether it reached the system, so the month marker is only written for a delivered notice. */
    private fun notify(context: Context, title: String, message: String, monthKey: String): Boolean {
        // Since minSdk 33 POST_NOTIFICATIONS always exists (the same basis as OilPriceNotifier). The check stays in this
        // function: lint only accepts it where the posting happens.
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        ensureChannel(context)
        if (!NotificationGate.canPost(context, CHANNEL_ID)) return false
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            // A tap lands directly on the previous month's fuel-cost detail page; only the month key is passed, no record content
            putExtra(EXTRA_OPEN_MONTH, monthKey)
        }
        // requestCode = this notification's own id (1004), never 0: all notifications target MainActivity and
        // PendingIntent identity ignores extras, so a shared requestCode would let the price/update notifications
        // overwrite the month key carried here and a tap would land somewhere else
        val contentIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_noti_spend)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(contentIntent)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        return true
    }

    private fun ensureChannel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.koil_noti_spend_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.koil_noti_spend_channel_desc)
            }
            nm.createNotificationChannel(channel)
        }
    }

    companion object {
        /** The notification channel (independent of the price-change reminders, silenceable on its own) */
        const val CHANNEL_ID = "month_spend_report"
        /** The month key (yyyy-MM) carried when the report notification is tapped, so MainActivity opens that month's detail directly */
        const val EXTRA_OPEN_MONTH = "com.llpop.koil.extra.OPEN_MONTH"
        /** The report notification ID — avoiding the price-change IDs 1001~1003 */
        const val NOTIFICATION_ID = 1004
        /** The unique work name (REPLACE semantics, only one pending task globally) */
        const val WORK_NAME = "KOiL_month_spend_report"
        /** At what hour on the 1st of each month to notify */
        const val REPORT_HOUR = 8
    }
}

/** The "yyyy-MM" month marker: monotonic across the new year, so plain string equality is enough for dedup */
internal fun monthKey(date: LocalDate): String = "%04d-%02d".format(date.year, date.monthValue)

/**
 * Whether the "previous month's fuel cost" report should be sent now.
 *
 * A pure function so the clock boundaries can be pinned: 07:59 on the 1st must not send, 08:00 must,
 * an already-sent month does not send again, and across the new year it counts last December.
 *
 * @param lastNotified the month marker last sent ("yyyy-MM", empty means never)
 */
internal fun isMonthReportDue(now: ZonedDateTime, lastNotified: String): Boolean {
    val today = now.toLocalDate()
    val dueAt = today.withDayOfMonth(1).atTime(MonthSpendNotifier.REPORT_HOUR, 0).atZone(now.zone)
    if (now.isBefore(dueAt)) return false
    return lastNotified != monthKey(today.minusMonths(1))
}
