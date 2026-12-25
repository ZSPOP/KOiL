package com.llpop.koil.data.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.data.spend.MonthSpendNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/**
 * The landing point for the reminder alarms, also covering "reschedule after reboot/upgrade".
 *
 * Two kinds of entry:
 * (1) a custom action ([KOiLReminderAlarm]) — delivered by the system when the alarm fires, runs that reminder once and schedules the next;
 * (2) `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` — AlarmManager alarms are cleared on reboot and app upgrade,
 *    and must be rescheduled here, otherwise users stop receiving them right after installing a new version (the only pit this alarm plan must cover).
 *
 * A broadcast lives only 10 seconds, so it always uses `goAsync()` + an IO coroutine for the database query and then `finish()`.
 * With no Koin container (the process just started, Application has not finished) it exits silently — the next launch's catch-up picks it up.
 */
class KOiLAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            try {
                when (action) {
                    KOiLReminderAlarm.ACTION_MONTH_SPEND -> {
                        val notifier = GlobalContext.get().get<MonthSpendNotifier>()
                        // Decide whether to send first, then schedule next month — reversed, a failed catch-up would lose the whole month's schedule
                        notifier.notifyLastMonthSpend(appContext)
                        notifier.scheduleNext(appContext)
                    }

                    KOiLReminderAlarm.ACTION_PRICE_WINDOW_DAY,
                    KOiLReminderAlarm.ACTION_PRICE_WINDOW_PREV -> {
                        val syncer = GlobalContext.get().get<OilPriceDbSyncer>()
                        // notifyPriceChanges decides internally by date + dedup marker which one to send, so extra triggers never double-pop
                        syncer.notifyPriceChanges(appContext)
                        syncer.scheduleWindowDayReminder(appContext)
                    }

                    Intent.ACTION_BOOT_COMPLETED,
                    Intent.ACTION_MY_PACKAGE_REPLACED -> {
                        GlobalContext.get().get<MonthSpendNotifier>().syncOnLaunch(appContext)
                        GlobalContext.get().get<OilPriceDbSyncer>()
                            .scheduleWindowDayReminder(appContext)
                    }
                }
            } catch (t: Throwable) {
                Log.e("KOiL", "Reminder alarm handling failed: $action", t)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
