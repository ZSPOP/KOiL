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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * 月度花费报告：每月 1 日 08:00 推送「上月加油共花了多少钱」。
 *
 * 口径与首页双栏一致：只统计实付 actualAmount，上月按整自然月（1 日 ~ 月末），不看应付。
 *
 * 三个设计约束：
 * ① 受「系统消息推送」总开关（[AppSettings.notifyEnabled]）控制，关掉就完全不发；
 * ② 幂等靠 [AppSettings.monthSpendLastNotified] 里的 "yyyy-MM" 月标记，不看时间戳——
 *    同一个月无论被 Worker、开机补跑还是启动补发触发多少次，最多响一次；
 * ③ 上月没有任何记录时**不打扰**（不推「¥0.00」），但照样写月标记，
 *    否则用户以后补录上月记录、下次启动又被翻出来补发一遍。
 *
 * 月报走独立通道（IMPORTANCE_DEFAULT）：用户可以在系统设置里单独静音月报，
 * 不必连调价提醒一起关掉。
 */
internal class MonthSpendNotifier(
    private val settings: AppSettings,
    private val recordDao: KOiLRecordDao,
) {
    /**
     * 闹钟与 WorkManager 两条链可能在同一秒撞上，两边都会读到"未发过"然后各发一条。
     * 进程内互斥一次，代价可以忽略，省掉一条重复通知。
     */
    private val gate = Mutex()

    /** 应用启动/Worker 收尾时调用：补发上月月报（若已到点且未发过），再排出下一个 1 日 08:00。 */
    suspend fun syncOnLaunch(context: Context) {
        runCatching { notifyLastMonthSpend(context) }
        scheduleNext(context)
    }

    /** 到点且未发过就发上月月报；任何前置条件不满足都静默返回。 */
    suspend fun notifyLastMonthSpend(context: Context) = gate.withLock {
        if (!settings.notifyEnabled.first()) return@withLock

        val now = AppClock.nowZoned()
        val lastNotified = settings.monthSpendLastNotified.first()
        if (!isMonthReportDue(now, lastNotified)) return@withLock

        val lastMonth = now.toLocalDate().minusMonths(1)
        // 左闭右开：1 日 00:00 ~ 本月 1 日 00:00，正好整自然月，跨年也不用特判
        val start = lastMonth.withDayOfMonth(1).toString()
        val end = lastMonth.plusMonths(1).withDayOfMonth(1).toString()
        val total = recordDao.sumActual(start, end) ?: 0.0

        // 无论发不发都标记"这个月的月报处理过了"，避免以后补录数据又触发一次
        settings.setMonthSpendLastNotified(monthKey(lastMonth))
        if (total <= 0.0) return@withLock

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
        notify(context, title, message, monthKey(lastMonth))
    }

    /**
     * 排出「下一个月 1 日 08:00」，双轨并行：
     * ① AlarmManager（[KOiLReminderAlarm]，免权限、Doze 下也会唤醒，误差分钟级）——主链；
     * ② WorkManager（一次性，REPLACE 语义）——兜底，闹钟被系统掐掉时还能补。
     * 两条链共用 [AppSettings.monthSpendLastNotified] 去重，撞车也只响一次。
     */
    suspend fun scheduleNext(context: Context) {
        val now = AppClock.nowZoned()
        val today = now.toLocalDate()
        // 1 号但还没到 08:00 时 target 就是今天 08:00；过了 08:00 才顺延到下月 1 号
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

    private fun notify(context: Context, title: String, message: String, monthKey: String) {
        // minSdk 33 起 POST_NOTIFICATIONS 恒存在（与 OilPriceNotifier 同口径）
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannel(context)
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            // 点通知直接落在「上月油费」明细页；只有月份 key，不传记录内容
            putExtra(EXTRA_OPEN_MONTH, monthKey)
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            0,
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
        /** 通知通道（独立于调价提醒，可被单独静音） */
        const val CHANNEL_ID = "month_spend_report"
        /** 点击月报通知时携带的月份键（yyyy-MM），MainActivity 据此直接打开该月明细 */
        const val EXTRA_OPEN_MONTH = "com.llpop.koil.extra.OPEN_MONTH"
        /** 月报通知 ID——避开调价 1001~1003 三个 ID */
        const val NOTIFICATION_ID = 1004
        /** 唯一工作名（REPLACE 语义，全局只保留一个待执行任务） */
        const val WORK_NAME = "KOiL_month_spend_report"
        /** 每月 1 日几点推送 */
        const val REPORT_HOUR = 8
    }
}

/** "yyyy-MM" 月标记：跨年也单调，直接按字符串相等判重即可 */
internal fun monthKey(date: LocalDate): String = "%04d-%02d".format(date.year, date.monthValue)

/**
 * 现在该不该发「上月花费」月报。
 *
 * 抽成纯函数是为了能钉住时钟跑边界：1 日 07:59 不该发、08:00 该发、
 * 同月已发过不再发、跨年时算的是去年 12 月。
 *
 * @param lastNotified 上次发过的月标记（"yyyy-MM"，空串表示从未发过）
 */
internal fun isMonthReportDue(now: ZonedDateTime, lastNotified: String): Boolean {
    val today = now.toLocalDate()
    val dueAt = today.withDayOfMonth(1).atTime(MonthSpendNotifier.REPORT_HOUR, 0).atZone(now.zone)
    if (now.isBefore(dueAt)) return false
    return lastNotified != monthKey(today.minusMonths(1))
}
