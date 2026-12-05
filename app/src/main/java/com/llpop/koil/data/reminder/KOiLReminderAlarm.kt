package com.llpop.koil.data.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/**
 * 本地提醒的闹钟调度（免权限方案）。
 *
 * 为什么不是 `setExactAndAllowWhileIdle`：那需要 `SCHEDULE_EXACT_ALARM`，而 Android 13+ 新装默认关闭，
 * 只能跳系统设置让用户手动拨开关——对记账 App 来说打扰成本高于收益，所以不用。
 *
 * 用 `setAndAllowWhileIdle` 的实测行为：
 * - **不需要任何权限**，装完即生效；
 * - Doze 休眠时系统仍会唤醒执行（这就是 `AllowWhileIdle` 的含义），不会像 WorkManager 那样一路推迟；
 * - 非 Doze 时系统允许把它和其他闹钟批量对齐，误差在分钟级；
 * - 有"每 App 每 9 分钟最多一次"的频率限制——月报一个月一次、窗口提醒一天最多一次，完全碰不到。
 *
 * 结论：拿不到"秒级精确"，但拿得到"不会等到用户打开 App 才补"。
 * WorkManager 那条链保留作兜底，两边共用去重标记，撞车也只响一次。
 */
object KOiLReminderAlarm {

    const val ACTION_MONTH_SPEND = "com.llpop.koil.action.MONTH_SPEND_REPORT"
    const val ACTION_PRICE_WINDOW_PREV = "com.llpop.koil.action.PRICE_WINDOW_PREV"
    const val ACTION_PRICE_WINDOW_DAY = "com.llpop.koil.action.PRICE_WINDOW_DAY"

    const val RC_MONTH_SPEND = 2101
    const val RC_PRICE_WINDOW_PREV = 2102
    const val RC_PRICE_WINDOW_DAY = 2103

    /** 排一个闹钟；同 requestCode 重复调用是覆盖语义（FLAG_UPDATE_CURRENT），不会叠出多个。 */
    fun schedule(context: Context, action: String, requestCode: Int, triggerAtMillis: Long) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = pendingIntent(context, action, requestCode) ?: return
        runCatching {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
        }
    }

    fun cancel(context: Context, action: String, requestCode: Int) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = pendingIntent(context, action, requestCode) ?: return
        runCatching { am.cancel(pi) }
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
