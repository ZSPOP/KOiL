package com.llpop.koil.data.update

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import org.koin.core.context.GlobalContext

/**
 * Periodic update check: the only other triggers are a cold start and a return to the foreground
 * ([com.llpop.koil.KOiLApplication] lines around the two `checkIfDue` calls), so a phone the app is not opened on
 * for a week hears about a release a week late — and the notification is the whole point of checking.
 *
 * No decision of its own: whether a request may go out is [UpdateChecker.checkIfDue]'s 45-minute throttle
 * (it advances only on success), and whether a notification appears is [UpdateNotifier.notifyIfNeeded], which reads the
 * master switch and dedupes by tag through the tested `shouldNotifyUpdate`. That is why this class adds no pure function
 * to test — there is nothing here to get wrong except the wiring, and it is the same wiring the app already uses:
 * on a throttle hit fall back to the tag already in storage, otherwise the About page can show a red dot while the shade
 * has nothing.
 *
 * Runs even with notifications switched off: the check still refreshes the stored tag, which is what the in-app red dot
 * reads. Skipping the check there would leave the dot stale for exactly the users who turned the notification off.
 */
class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val checker = GlobalContext.get().get<UpdateChecker>()
            val notifier = GlobalContext.get().get<UpdateNotifier>()
            (checker.checkIfDue() ?: checker.storedNewerTarget())?.let { target ->
                notifier.notifyIfNeeded(target)
            }
            Result.success()
        } catch (e: CancellationException) {
            // A system stop or replacement must not become a retry loop
            throw e
        } catch (e: Exception) {
            // Offline / rate limit / parse failure: the stored tag is kept as-is, no fake state, next cycle tries again
            Log.w("KOiL", "update check worker failed: ${e.javaClass.simpleName} ${e.message}")
            Result.success()
        }
    }

    companion object {
        /** Unique work name; [androidx.work.ExistingPeriodicWorkPolicy.UPDATE] keeps one schedule across launches */
        const val WORK_NAME = "KOiL_update_check"

        /**
         * Six hours: foreground usage already covers the "app is open every day" case through the 45-minute throttle,
         * so this only fills the gap of a phone that stays closed. Four requests a day is far below the anonymous
         * GitHub quota of 60 per hour, and a twelve-hour window would only delay the notification by half a day.
         */
        const val INTERVAL_MS = 6L * 60 * 60 * 1000
    }
}
