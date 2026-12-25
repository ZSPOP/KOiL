package com.llpop.koil.data.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.llpop.koil.util.bestEffort

/**
 * Alarm scheduling for local reminders (a permission-free plan).
 *
 * Why not `setExactAndAllowWhileIdle`: that needs `SCHEDULE_EXACT_ALARM`, which is off by default for fresh installs on Android 13+,
 * forcing a jump to system settings for the user to flip it — for an expense-tracking app the intrusion outweighs the benefit, so it is not used.
 *
 * Measured behaviour of `setAndAllowWhileIdle`:
 * - **no permission needed at all**, effective right after install;
 * - the system still wakes and runs it in Doze (that is what `AllowWhileIdle` means), unlike WorkManager which keeps deferring;
 * - outside Doze the system may batch it with other alarms, with minute-level error;
 * - there is a "at most once per app per 9 minutes" rate limit — a monthly report is once a month and a window reminder at most once a day, so it is never hit.
 *
 * Conclusion: no second-level accuracy, but we do get "it never waits for the user to open the app".
 * The WorkManager chain is kept as a fallback, both share the dedup marker, and a collision still rings only once.
 */
object KOiLReminderAlarm {

    const val ACTION_MONTH_SPEND = "com.llpop.koil.action.MONTH_SPEND_REPORT"
    const val ACTION_PRICE_WINDOW_PREV = "com.llpop.koil.action.PRICE_WINDOW_PREV"
    const val ACTION_PRICE_WINDOW_DAY = "com.llpop.koil.action.PRICE_WINDOW_DAY"

    const val RC_MONTH_SPEND = 2101
    const val RC_PRICE_WINDOW_PREV = 2102
    const val RC_PRICE_WINDOW_DAY = 2103

    /** Schedules one alarm; a repeated call with the same requestCode is an overwrite (FLAG_UPDATE_CURRENT) and never stacks duplicates. */
    fun schedule(context: Context, action: String, requestCode: Int, triggerAtMillis: Long) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = pendingIntent(context, action, requestCode) ?: return
        bestEffort {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
        }
    }

    fun cancel(context: Context, action: String, requestCode: Int) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = pendingIntent(context, action, requestCode) ?: return
        bestEffort { am.cancel(pi) }
    }

    private fun pendingIntent(context: Context, action: String, requestCode: Int): PendingIntent? =
        runCatching {
            PendingIntent.getBroadcast(
                context,
                requestCode,
                Intent(context, KOiLAlarmReceiver::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }.getOrNull()
}
