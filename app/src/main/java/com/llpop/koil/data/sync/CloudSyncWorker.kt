package com.llpop.koil.data.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.AppClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.koin.core.context.GlobalContext

/**
 * Periodic cloud push: with the app closed for weeks the records written on this device would otherwise never reach the cloud,
 * because every existing push path is tied to the app being alive (startup check, the 30 s change throttle, the panel's back-up button).
 *
 * The worker only pushes — it never merges or overwrites in the other direction. The push it calls
 * ([CloudSyncManager.pushNow] with `force = false`) already downloads the cloud snapshot, merges the records other devices
 * pushed, and writes back the union; going through the same entry keeps one writer path, one conflict rule.
 *
 * Deliberately not [Result.retry]: [CloudSyncManager.pushNow] returns false both when the 30 s throttle skipped the push and when
 * the in-process retries were exhausted, so the worker cannot tell "did nothing" from "failed". Retrying on that ambiguity would
 * only buy wake-ups, and the next cycle six hours later is the natural retry. Nothing here is worth a wake-up storm on a phone
 * that is offline in a drawer for a day.
 */
class CloudSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val manager = GlobalContext.get().get<CloudSyncManager>()
            val settings = GlobalContext.get().get<AppSettings>()
            val allowed = shouldWorkerPush(
                configured = manager.isConfigured(),
                firstPairDone = settings.syncFirstPairDone.first(),
                lastStatus = settings.syncLastStatus.first(),
                lastPushAt = settings.syncLastPushAt.first(),
                now = AppClock.millis(),
            )
            if (allowed) {
                // force = false: obeys the same rate gate as a change-triggered push, so a worker firing right after the user
                // opened the app does not upload a second time. allowOverwriteCorrupt stays false: overwriting an unreadable
                // cloud file needs the user's explicit decision on the panel, never a timer.
                manager.pushNow(force = false, allowOverwriteCorrupt = false)
            }
            Result.success()
        } catch (e: CancellationException) {
            // The system replacing or stopping the task must not be turned into a retry loop
            throw e
        } catch (e: Exception) {
            // Storage / DI failure: log and let the next cycle try; the status line is written by the push path itself
            Log.w("KOiL", "cloud push worker failed: ${e.javaClass.simpleName} ${e.message}")
            Result.success()
        }
    }

    companion object {
        /** Unique work name; [androidx.work.ExistingPeriodicWorkPolicy.UPDATE] keeps one schedule across launches */
        const val WORK_NAME = "KOiL_cloud_push"

        /**
         * Six hours: a phone in a drawer for a month still pushes four times a day, and each run is one download plus one upload
         * of the whole snapshot, which at the current record count is a few hundred kilobytes. Shorter buys nothing —
         * the foreground paths already cover the "app is open" case.
         */
        const val INTERVAL_MS = 6L * 60 * 60 * 1000
    }
}
