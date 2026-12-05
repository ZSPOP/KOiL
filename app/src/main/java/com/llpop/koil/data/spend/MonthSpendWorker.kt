package com.llpop.koil.data.spend

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import org.koin.core.context.GlobalContext

/**
 * 每月 1 日 08:00「上月加油花费」月报 Worker。
 * 由 [MonthSpendNotifier.scheduleNext] 一次性精准调度；执行完自己把下个月的排上（链式续期），
 * 所以哪怕 App 长期不打开、只在系统里跑 Worker，月报也不会断。
 *
 * 失败口径与 OilPriceWindowDayWorker 一致：一次性任务失败即 retry 会叠加指数退避无限唤醒，
 * 连续 3 次直接收尾，等下个 1 号重新排期；启动链的补发会把漏掉的月份补上。
 */
class MonthSpendWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val notifier = GlobalContext.get().get<MonthSpendNotifier>()
            notifier.notifyLastMonthSpend(applicationContext)
            notifier.scheduleNext(applicationContext)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (runAttemptCount >= MAX_RETRY) Result.success() else Result.retry()
        }
    }

    private companion object {
        const val MAX_RETRY = 3
    }
}
