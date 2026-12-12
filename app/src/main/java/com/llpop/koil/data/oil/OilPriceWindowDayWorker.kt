package com.llpop.koil.data.oil

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import org.koin.core.context.GlobalContext

/**
 * Window-day "takes effect at 24:00 tonight" reminder Worker.
 * Scheduled exactly at 00:05 on the window day by OilPriceDbSyncer.scheduleWindowDayReminder (one-off);
 * execution reuses notifyPriceChanges (idempotent: already reminded today → skip, no repeat disturbance).
 */
class OilPriceWindowDayWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val syncer = GlobalContext.get().get<OilPriceDbSyncer>()
            syncer.notifyPriceChanges(applicationContext)
            Result.success()
        } catch (e: CancellationException) {
            // Do not turn cancellation/replacement by the system into a retry, otherwise it re-queues and wakes repeatedly (same policy as OilPriceSyncWorker)
            throw e
        } catch (e: Exception) {
            // Retry cap: retrying a failed one-off task stacks exponential backoff into endless wake-ups;
            // this is a "takes effect at 24:00 tonight" reminder, retrying after the window is meaningless, so 3 consecutive failures stop it
            // and the next window day is scheduled precisely again. Same policy as OilPriceSyncWorker's retryOrGiveUp.
            if (runAttemptCount >= MAX_RETRY) Result.success() else Result.retry()
        }
    }

    private companion object {
        const val MAX_RETRY = 3
    }
}
