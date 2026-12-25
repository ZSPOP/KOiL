package com.llpop.koil.data.spend

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import org.koin.core.context.GlobalContext

/**
 * The monthly-report Worker for "previous month's fuel cost" on the 1st at 08:00.
 * Scheduled one-off precisely by [MonthSpendNotifier.scheduleNext]; on finishing it schedules the next month itself (chained renewal),
 * so the report never breaks even if the app is not opened for a long time and only the Worker runs in the system.
 *
 * The failure basis matches OilPriceWindowDayWorker: a one-off task retrying forever stacks exponential backoff and endless wake-ups,
 * so after 3 consecutive failures it finishes and waits for the next 1st to be scheduled again; the launch chain's catch-up covers any missed month.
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
