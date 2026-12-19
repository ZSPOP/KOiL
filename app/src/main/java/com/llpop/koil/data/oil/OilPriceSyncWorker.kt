package com.llpop.koil.data.oil

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import org.koin.core.context.GlobalContext

/**
 * Periodic auto-check Worker for the fuel-price database (mirrors the Web koil_price_auto_sync scheduled task).
 * Runs every 8 hours; bounded by the auto-update switch plus the 8-hour throttle (handled inside checkAndUpdate(false)).
 * Notifications (adjustment effective / day-before reminder) are handled by OilPriceDbSyncer.notifyPriceChanges
 * and run independently of the sync result — window reminders survive a failed sync (dead network); the settings page's "update now" shares this entry point.
 */
class OilPriceSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val syncer = GlobalContext.get().get<OilPriceDbSyncer>()
            val result = syncer.checkAndUpdate(force = false)
            // Notifications do not depend on this sync succeeding (idempotent logic: no push when the price is unchanged, no repeat when already reminded)
            syncer.notifyPriceChanges(applicationContext)
            // Reschedule the window-day reminder after every periodic check (an app running across a window day is still covered)
            syncer.scheduleWindowDayReminder(applicationContext)
            if (result.success) {
                Result.success()
            } else {
                retryOrGiveUp()
            }
        } catch (e: CancellationException) {
            // Do not turn cancellation/replacement by the system into a retry, otherwise it re-queues and wakes repeatedly
            throw e
        } catch (e: Exception) {
            retryOrGiveUp()
        }
    }

    /**
     * Retry cap: prevents failing straight into Result.retry() with exponential backoff and waking repeatedly for a long time;
     * the 8-hour periodic task comes again anyway, so after 3 consecutive failures it stops and waits for the next cycle instead of wasting power.
     */
    private fun retryOrGiveUp(): Result =
        if (shouldRetrySync(runAttemptCount)) Result.retry() else Result.success()
}

/** After this many consecutive failures it stops and waits for the next cycle (the periodic task runs every 8 hours, no need to burn power within one run) */
internal const val MAX_SYNC_RETRY = 3

/**
 * Whether to return Result.retry() after a failure.
 *
 * It is a top-level function: the Worker itself needs a WorkManager environment and cannot run in a JVM unit test, while "how many retries before giving up"
 * is the only thing here that can be computed wrong — a wrong decision shows up as "repeated wake-ups draining power" or "giving up after one failure".
 * `runAttemptCount` is this task's attempt number (from 0); once it reaches [MAX_SYNC_RETRY] no retry happens.
 */
internal fun shouldRetrySync(runAttemptCount: Int): Boolean = runAttemptCount < MAX_SYNC_RETRY
