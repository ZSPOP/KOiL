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
 * 提醒闹钟的落点，同时兼顾"重启/升级后重排"。
 *
 * 两类入口：
 * ① 自定义 action（[KOiLReminderAlarm]）——闹钟到点时由系统投递，跑一次对应提醒并续排下一次；
 * ② `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED`——AlarmManager 的闹钟在重启和 App 升级后会被清空，
 *    必须在这里重排，否则用户装完新版本就再也收不到（这是闹钟方案唯一必须补的坑）。
 *
 * 广播只能活 10 秒，所以一律 `goAsync()` + IO 协程做数据库查询，做完再 `finish()`。
 * 没 Koin 容器（进程刚起、Application 还没跑完）时静默退出——下次启动的补发会接上。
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
                        // 先判定要不要发，再排下一个月——顺序反了会在补发失败时丢掉整月排期
                        notifier.notifyLastMonthSpend(appContext)
                        notifier.scheduleNext(appContext)
                    }

                    KOiLReminderAlarm.ACTION_PRICE_WINDOW_DAY,
                    KOiLReminderAlarm.ACTION_PRICE_WINDOW_PREV -> {
                        val syncer = GlobalContext.get().get<OilPriceDbSyncer>()
                        // notifyPriceChanges 内部按日期+去重标记判断该发哪条，多触发不会重复弹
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
