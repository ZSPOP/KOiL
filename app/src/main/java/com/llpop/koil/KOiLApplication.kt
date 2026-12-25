@file:OptIn(kotlinx.coroutines.FlowPreview::class)


package com.llpop.koil

import android.app.Activity
import android.app.Application
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.glance.appwidget.updateAll
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.data.oil.OilPriceSyncWorker
import com.llpop.koil.data.oil.decideForceCheckOnLaunch
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.data.spend.MonthSpendNotifier
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.sync.CloudSyncManager
import com.llpop.koil.data.sync.CloudSyncWorker
import com.llpop.koil.data.update.UpdateChecker
import com.llpop.koil.data.update.UpdateCheckWorker
import com.llpop.koil.data.update.UpdateNotifier
import com.llpop.koil.di.appModule
import com.llpop.koil.util.CrashReporter
import com.llpop.koil.util.SystemLocaleCleanup
import com.llpop.koil.util.bestEffort
import com.llpop.koil.widget.MonthSpendWidget
import com.llpop.koil.widget.ShortcutPublisher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.context.GlobalContext
import java.util.concurrent.TimeUnit

/** Delay before the startup side effects that the first frame does not need (see [KOiLApplication.settleForFirstFrame]) */
private const val STARTUP_SETTLE_MS = 600L

class KOiLApplication : Application() {

    /**
     * Whether this launch should bypass the 8-hour throttle and force a check.
     *
     * The decision itself lives in [decideForceCheckOnLaunch] (a pure function with unit tests):
     * - a versionCode was recorded and differs from the current one -> upgraded from that recorded version
     * - nothing recorded (lastVer = 0) but the database has check history -> upgraded from an older build that never wrote this field
     * - a fresh install meets neither condition and goes through the normal flow (the first seeding pulls everything anyway)
     * - **auto-update switch off -> never force**: turning it off means the user does not want it going online by itself,
     *   and an upgrade must not change settings for them (force = true bypasses the switch check too, so it must stop here)
     */
    /**
     * How long a deferred startup side effect waits before it starts.
     *
     * Cold start is judged from the first frame, and every coroutine launched in [onCreate] competes with it for the
     * CPU and the disk even though the user cannot see any of them yet: publishing the launcher shortcut, scheduling the
     * three periodic workers (each first touch of WorkManager opens its own Room database), the monthly report schedule,
     * the nationwide price seeding retry loop, the cloud-sync wiring and the widget refresh.
     *
     * 600 ms is deliberately not "as late as possible": the shortcut must exist before the user long-presses the icon
     * (that is seconds away, not milliseconds), and a WorkManager enqueue skipped because the process died in that window
     * is simply done on the next launch. A plain delay rather than `ProcessLifecycleOwner`: the latter needs a new
     * dependency and never fires for a process that WorkManager starts in the background, where these registrations
     * matter just as much.
     */
    private suspend fun settleForFirstFrame() = delay(STARTUP_SETTLE_MS)

    private suspend fun shouldForceCheckOnLaunch(): Boolean {
        val settings = GlobalContext.get().get<AppSettings>()
        val cur = BuildConfig.VERSION_CODE.toLong()
        val lastVer = runCatching { settings.lastRunVersionCode.first() }.getOrDefault(0L)
        val lastCheck = runCatching { settings.priceDbLastCheckAt.first() }.getOrDefault(0L)
        // Record the versionCode first, then decide: users who switched the toggle off should not see "just upgraded" again on the next launch
        if (lastVer != cur) {
            bestEffort { settings.setLastRunVersionCode(cur) }
        }
        val autoOn = runCatching { settings.priceDbAutoUpdate.first() }.getOrDefault(true)
        return decideForceCheckOnLaunch(lastVer, cur, lastCheck, autoOn)
    }

    private val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, throwable ->
            Log.e("KOiL", "AppScope uncaught exception", throwable)
        }
    )

    /**
     * Predictive back (the Android 14+ back-preview animation) switch.
     * ApplicationInfo has no public setter for this flag, so reflection is the only way;
     * after the change the Activity must be recreated for the window system to pick the new value for the back animation.
     */
    fun setPredictiveBack(enabled: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        runCatching {
            val method = ApplicationInfo::class.java.getDeclaredMethod(
                "setEnableOnBackInvokedCallback",
                Boolean::class.javaPrimitiveType,
            )
            method.isAccessible = true
            method.invoke(applicationInfo, enabled)
        }.onFailure { Log.w("KOiLApplication", "setEnableOnBackInvokedCallback failed", it) }
    }

    /**
     * Startup side effects, split by one question: does the first frame need it?
     *
     * Undelayed -- crash capture (it has to cover the earliest possible crash), the system-locale residue cleanup (must
     * run before any Activity reads the configuration), Koin, the predictive-back flag (the first back gesture reads it),
     * the activity lifecycle callbacks (the first `onStart` is the single entry point for the foreground checks), the
     * update channel (it must exist before any check can post) and the price database's first load plus its startup check
     * (the price card is on the first screen).
     *
     * Deferred by [STARTUP_SETTLE_MS] -- see [settleForFirstFrame]: shortcut publishing, the widget's first refresh,
     * the monthly report schedule, the nationwide seeding retry loop, the cloud-sync wiring and all three periodic worker
     * registrations. None of them is observable in the first frame, and together they are the launch's CPU/IO burst.
     */
    override fun onCreate() {
        super.onCreate()
        // Global crash capture is installed first thing in Application (covers crashes during startup);
        // only one handler is installed, so several install sites cannot each write their own file.
        CrashReporter.install(this)
        // Residue from older builds that mirrored the in-app language into the system per-app locale: clear it once, before any
        // Activity exists, so the framework stops overriding "follow system" with a stale value. Later launches are a no-op.
        SystemLocaleCleanup.clearResidueOnce(this)
        // The crash site appends once to the local file, and log trimming is deferred to an IO thread so the main thread never blocks
        appScope.launch { bestEffort { CrashReporter.trim(this@KOiLApplication) } }

        startKoin {
            androidContext(this@KOiLApplication)
            modules(appModule)
        }

        // Predictive back (Android 14+) switch: ApplicationInfo is process-level, so aligning it once at process start is enough.
        // It used to live in MainActivity.onCreate, where activity recreation read the old value back and overwrote the flag just set on the settings page --
        // "the toggle was switched but the back animation stayed old". It is now read once at process start and no longer touched on recreation.
        appScope.launch {
            val enabled = runCatching {
                GlobalContext.get().get<AppSettings>().predictiveBack.first()
            }.getOrNull()
            if (enabled != null) setPredictiveBack(enabled)
        }

        // Long-press the icon's "Log fill-up" shortcut: registered dynamically, with the package name following the variant (see the ShortcutPublisher comment).
        // Deferred: the launcher reads shortcuts when the long-press menu opens, which cannot happen within the first few
        // hundred milliseconds of the process, and the publish touches the shortcut manager's disk state.
        appScope.launch {
            settleForFirstFrame()
            bestEffort { ShortcutPublisher.publish(this@KOiLApplication) }
        }

        // Home screen widget: refreshed once at process start, then on record-table changes (a new record shows up on the home screen as the new number).
        // Price-database updates are not watched separately -- the widget reads the stored same-day price, and an adjustment is picked up by the next launch or the next record,
        // so a permanent subscription for one unit price that changes at most once a day is not worth it.
        // Deferred: the widget draws from the database on its own schedule too, and this first refresh is only there so a
        // launch shows the newest number immediately -- 600 ms later is imperceptible on the home screen it is drawn on.
        appScope.launch {
            settleForFirstFrame()
            try {
                val widget = MonthSpendWidget()
                widget.updateAll(this@KOiLApplication)
                GlobalContext.get().get<KOiLRecordDao>().observeAll()
                    .debounce(800)
                    .collect { bestEffort { widget.updateAll(this@KOiLApplication) } }
            } catch (t: Throwable) {
                Log.e("KOiL", "Widget refresh failed", t)
            }
        }

        // Monthly fuel-cost report: on the 1st of each month at 08:00 it pushes "how much last month's fuel cost in total".
        // Unrelated to the network, so it has its own launch chain -- a network failure must not delay the local monthly report schedule.
        // syncOnLaunch first sends any pending one (last month's report that was due but never sent), then schedules the next 1st at 08:00 (idempotent, restarts do not duplicate it).
        // Deferred: scheduling "next 1st at 08:00" has no bearing on this launch.
        appScope.launch {
            settleForFirstFrame()
            try {
                GlobalContext.get().get<MonthSpendNotifier>().syncOnLaunch(this@KOiLApplication)
            } catch (t: Throwable) {
                Log.e("KOiL", "Month spend report schedule failed", t)
            }
        }

        // Option X: the first networked seeding of the price database -- seed the current province's full year first (usable immediately), and seedRemainingProvinces fills in the rest in the background.
        // Chained execution: the startup adjustment check runs after seeding completes (so the two network tasks do not compete for bandwidth and push back first-screen readiness).
        appScope.launch {
            try {
                val syncer = GlobalContext.get().get<OilPriceDbSyncer>()
                syncer.initPriceDb()
                // One non-forced check at startup (the 8-hour throttle and the auto-update switch are judged inside the service).
                // Exception: a build that just upgraded bypasses the throttle and forces a check -- a new version may change the window or price basis,
                // and reusing the timestamp left by the old version keeps the first screen on the previous round's prices (an earlier build still showed the pre-upgrade price after installing).
                syncer.checkAndUpdate(force = shouldForceCheckOnLaunch())
                // On the window day, the "takes effect tonight at 24:00" reminder -- after a successful sync, reschedule the one-off Worker (00:05 exactly),
                // then run notifyPriceChanges once more as a fallback (it reminds as soon as the day starts or the calendar is ready; idempotent, an existing reminder is not repeated)
                syncer.scheduleWindowDayReminder(this@KOiLApplication)
                syncer.notifyPriceChanges(this@KOiLApplication)
            } catch (t: Throwable) {
                Log.e("KOiL", "Startup price sync failed", t)
            }
        }
        // Deferred: a nationwide seeding pass is the most network-hungry thing in this file, and it must not compete with
        // the first frame or with the province seeding that already feeds the price card.
        appScope.launch {
            settleForFirstFrame()
            try {
                // Nationwide seeding retry:
                // backoff grows (3s->10s->30s->60s->120s->180s) with fault tolerance per round, instead of a fixed 30s x 6 (about 3 minutes)
                // budget in which any single round's exception ends all later retries -- a weak network on first install often exhausts the budget before the window calendar arrives,
                // after which no trigger remains and only a cold start continues seeding. An exhausted budget becomes GAVE_UP, the settings page says so and offers "tap update now to retry",
                // and the foreground fallback below takes over.
                val syncer = GlobalContext.get().get<OilPriceDbSyncer>()
                syncer.runSeedRetryLoop()
            } catch (t: Throwable) {
                Log.e("KOiL", "PriceDb fill remaining failed", t)
            }
        }

        // Foreground fallback -- after seeding gave up (GAVE_UP) or while it is still waiting for the calendar (WAITING),
        // switching back to the app retries one round and recovers, with no cold start required.
        registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            private var startedActivities = 0

            override fun onActivityStarted(activity: Activity) {
                // 0->1 counts as a real foreground switch (moving between activities does not trigger it)
                if (startedActivities++ != 0) return
                appScope.launch {
                    runCatching {
                        GlobalContext.get().get<OilPriceDbSyncer>().resumeSeedingIfNeeded()
                    }.onFailure { Log.w("KOiL", "Foreground seeding retry failed: ${it.message}") }
                }
                // The single update-check entry point: 0->1 covers both cold start and returning to the foreground,
                // under the 45-minute throttle, so an app kept in the background for days does not miss a new version
                appScope.launch {
                    runCatching {
                        // A newer version found means one system notification (deduplicated by tag and subject to the settings page's master "system notifications" switch).
                        // The order is fixed: store it first, then notify -- when the notification is opened, the about page builds its capsule from that stored tag.
                        // When the throttle hits (checkIfDue returns null), fall back to the newer version already stored:
                        // otherwise the about page dot or capsule already claims a new version while the notification bar waits for the next 45-minute window.
                        val checker = GlobalContext.get().get<UpdateChecker>()
                        (checker.checkIfDue() ?: checker.storedNewerTarget())?.let { target ->
                            GlobalContext.get().get<UpdateNotifier>().notifyIfNeeded(target)
                        }
                    }.onFailure { Log.w("KOiL", "Foreground update check failed: ${it.message}") }
                }
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })

        // Channels are prepared before the update check and regardless of its result: legacy channels on upgraded devices must be cleared on every launch,
        // or an old channel keeps sitting in system settings next to the new one of the same name (the root cause of the early banner incident).
        appScope.launch {
            runCatching { GlobalContext.get().get<UpdateNotifier>().prepareChannel() }
                .onFailure { Log.w("KOiL", "prepare update channel failed: ${it.message}") }
        }

        // The silent update check on cold start is not launched here: the first Activity's onStart (registered above,
        // 0 -> 1) always fires right after this, and the two coroutines used to race the 45-minute throttle in
        // checkIfDue() -- both read the same old timestamp and both went to the network. One entry point, not two.

        // Cloud sync (Nutstore WebDAV, docs/cloud-sync-design.md): startup wiring --
        // automatic restore into an empty database / retry of the last failed push / push subscription on record and settings changes (idempotent inside, does not affect the main flow)
        // Deferred: pairing reconciliation runs a network round trip in the worst case; the first frame never waits for it.
        appScope.launch {
            settleForFirstFrame()
            runCatching {
                GlobalContext.get().get<CloudSyncManager>().init(appScope)
            }.onFailure { Log.e("KOiL", "CloudSync init failed", it) }
        }

        // The price database is checked every 8 hours (mirroring the web koil_price_auto_sync; subject to the switch and the throttle)
        // with a network constraint and exponential backoff -- with no network it is never woken to spin (Result.retry inside the Worker also retries indefinitely)
        // The whole block runs on IO -- the first WorkManager.getInstance() call initialises the singleton and opens its own Room database,
        // so on the onCreate main thread it would cost the first frame several to a dozen milliseconds for nothing.
        // Deferred: the first WorkManager.getInstance() initialises its singleton and opens its own database (~ms, but on
        // the same IO pool the first frame's work is queued on). A periodic registration has no deadline.
        appScope.launch {
            settleForFirstFrame()
            val syncRequest = PeriodicWorkRequestBuilder<OilPriceSyncWorker>(
                OilPriceDbSyncer.CHECK_INTERVAL_MS, TimeUnit.MILLISECONDS
            )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            bestEffort {
                WorkManager.getInstance(this@KOiLApplication).enqueueUniquePeriodicWork(
                    "KOiL_price_auto_sync",
                    ExistingPeriodicWorkPolicy.UPDATE,
                    syncRequest,
                )
            }
        }

        // Cloud push every 6 hours: the existing push paths all need the app to be alive, so a phone that stays closed for
        // weeks never uploads what was recorded on it. Registered unconditionally (same as the price worker) -- the worker
        // itself decides whether this run may push (configured, first pairing settled, cloud readable, not inside the 30 s gate),
        // so an app with sync off is only woken to walk out again, without touching the network.
        appScope.launch {
            settleForFirstFrame()
            val pushRequest = PeriodicWorkRequestBuilder<CloudSyncWorker>(
                CloudSyncWorker.INTERVAL_MS, TimeUnit.MILLISECONDS
            )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            runCatching {
                WorkManager.getInstance(this@KOiLApplication).enqueueUniquePeriodicWork(
                    CloudSyncWorker.WORK_NAME,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    pushRequest,
                )
            }.onFailure { Log.w("KOiL", "cloud push worker not scheduled: ${it.javaClass.simpleName} ${it.message}") }
        }

        // Update check every 6 hours: the only other triggers are a cold start and a return to the foreground, so an app
        // that is not opened for a week announces a release a week late. Runs even with notifications switched off --
        // the check still refreshes the stored tag the in-app red dot reads; the notification itself is gated inside
        // UpdateNotifier.notifyIfNeeded, and the request by UpdateChecker.checkIfDue's 45-minute throttle.
        appScope.launch {
            settleForFirstFrame()
            val updateRequest = PeriodicWorkRequestBuilder<UpdateCheckWorker>(
                UpdateCheckWorker.INTERVAL_MS, TimeUnit.MILLISECONDS
            )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            runCatching {
                WorkManager.getInstance(this@KOiLApplication).enqueueUniquePeriodicWork(
                    UpdateCheckWorker.WORK_NAME,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    updateRequest,
                )
            }.onFailure { Log.w("KOiL", "update check worker not scheduled: ${it.javaClass.simpleName} ${it.message}") }
        }
    }
}
