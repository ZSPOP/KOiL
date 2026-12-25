package com.llpop.koil.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.llpop.koil.BuildConfig
import com.llpop.koil.data.update.AboutUpdateStatus
import com.llpop.koil.data.update.ApkUpdater
import com.llpop.koil.data.update.RefreshOutcome
import com.llpop.koil.data.update.UpdateChecker
import com.llpop.koil.data.update.UpdateNotifier
import com.llpop.koil.data.update.UpdateTarget
import com.llpop.koil.data.update.isNewerRelease
import com.llpop.koil.data.update.normalizeVersion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The About page's update flow, kept out of the composable: which status the page is in, whether a
 * request is in flight, and the three entry points (check / download / resume).
 *
 * The state lives here rather than in remember slots so a recomposition cannot reset it and the flow
 * can be exercised without a composition. One instance per page visit: a cold start returns to Idle.
 */
internal class AboutUpdateController(
    val checker: UpdateChecker,
    val updater: ApkUpdater,
    private val notifier: UpdateNotifier,
    private val scope: CoroutineScope,
) {
    /** Valid only within this run: a cold start returns to Idle. */
    var status by mutableStateOf<AboutUpdateStatus>(AboutUpdateStatus.Idle)
        private set

    /**
     * A download-side failure "the direct link is not ready yet, and a re-check did not get it either":
     * the version really exists, so the capsule must not vanish.
     */
    var downloadFailed by mutableStateOf(false)
        private set

    /**
     * Request in flight: blocks double taps (the auto check on entering plus the user tapping the
     * "app version" row immediately would become two real requests), and the same for fast page switching.
     */
    var isChecking by mutableStateOf(false)
        private set

    private fun applyOutcome(outcome: RefreshOutcome): AboutUpdateStatus = when (outcome) {
        is RefreshOutcome.Newer -> AboutUpdateStatus.Newer(
            outcome.target.tag,
            normalizeVersion(outcome.target.tag),
            outcome.target.apkUrl,
            outcome.target.altUrl,
        )
        RefreshOutcome.Latest -> AboutUpdateStatus.Latest
        RefreshOutcome.Failed -> AboutUpdateStatus.Failed
    }

    /**
     * Shared by the manual check and the check on entering: one real request, and the "newer version detected" fact
     * is also handed to ApkUpdater (old-package cleanup happens there; disk contents are managed only by it).
     */
    suspend fun runCheck(): AboutUpdateStatus {
        val next = applyOutcome(checker.refresh())
        // The manual check is as much a "new version found" outlet as the one on entering: the notification must not hang only on the background path throttled
        // to 45 minutes, or the capsule / red dot say a new version exists while the notification shade has none.
        // The same notifyIfNeeded is used, with its own tag dedup and "system notifications" master switch check, so it never becomes two.
        if (next is AboutUpdateStatus.Newer) {
            runCatching { notifier.notifyIfNeeded(UpdateTarget(next.tag, next.apkUrl)) }
                .onFailure { android.util.Log.w("KOiL", "notify on manual check failed: ${it.message}") }
        }
        // The old package is **not** dropped here: deletion is deferred until "the new package really lands" (ApkUpdater downloads to a temp file
        // and atomically replaces it only after verification). Otherwise "one downloaded but not installed → another new version 2.5 → download fails" loses both.
        return next
    }

    /**
     * The manual check uses refresh(): it is itself a real request (the 45-minute throttle only exists in checkIfDue).
     *
     * [isChecking] blocks double taps: the auto check on entering plus the user tapping the "app version" row immediately would become two real requests;
     * the same for fast page switching. The old version blocked it with a Checking state; the same semantics are kept here.
     */
    fun check() {
        if (isChecking) return
        scope.launch {
            isChecking = true
            downloadFailed = false
            try {
                status = runCheck()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // There used to be no try/finally: any exception left isChecking permanently true,
                // after which tapping the hero area (check) and the auto check on entering both returned silently on the first line, looking like "tapping does nothing".
                android.util.Log.w("KOiL", "manual update check failed: ${e.message}")
                status = AboutUpdateStatus.Failed
            } finally {
                isChecking = false
            }
        }
    }

    /** Check once automatically on entering the about page: this page is the only place that can start a check, so entering should give the conclusion. */
    suspend fun autoCheck() {
        isChecking = true
        try {
            status = runCheck()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("KOiL", "auto update check failed: ${e.message}")
            status = AboutUpdateStatus.Failed
        } finally {
            isChecking = false
        }
    }

    /** A version already found by the silent cold-start check: raise the capsule from the stored value first, no need to wait for this request. */
    fun seedFromStored(target: UpdateTarget?) {
        if (target == null) return
        if (status == AboutUpdateStatus.Idle && isNewerRelease(target.tag, BuildConfig.VERSION_NAME)) {
            status = AboutUpdateStatus.Newer(
                target.tag,
                normalizeVersion(target.tag),
                target.apkUrl,
                target.altUrl,
            )
        }
    }

    /** The capsule's retry: drop the failure flag before asking again. */
    fun retry() {
        downloadFailed = false
        downloadOrRecheck()
    }

    /** Tap the capsule: download if the direct link is ready; with an empty direct link (mirror window: attachments not fully uploaded) re-check in place first, then download. */
    fun downloadOrRecheck() {
        val target = (status as? AboutUpdateStatus.Newer) ?: return
        if (target.apkUrl.isNotBlank()) {
            downloadFailed = false
            updater.download(target.tag, target.apkUrl, target.altUrl)
            return
        }
        scope.launch {
            val next = applyOutcome(checker.refresh())
            status = next
            val target = next as? AboutUpdateStatus.Newer
            val url = target?.apkUrl.orEmpty()
            if (target != null && url.isNotBlank()) {
                downloadFailed = false
                updater.download(target.tag, url, target.altUrl)
            } else {
                // The re-check still gets nothing: only then is "download failed" not misleading (the network is fine, the mirror just has not caught up)
                downloadFailed = true
            }
        }
    }

    /**
     * Capsule tap while paused: continue from the bytes on disk.
     *
     * Nothing extra is done here on purpose. A resume used to fan out into "check again → learn the alternate link → continue there",
     * and that is where the capsule froze: the check took seconds, the alternate served at a crawl, and later taps were swallowed by
     * the still-running job. Now the tap is one call: the same source either honours the range (continues) or restarts at once.
     */
    fun resumeDownload(storedTarget: UpdateTarget?) {
        val newer = status as? AboutUpdateStatus.Newer
        val target = storedTarget?.takeIf { newer != null && it.tag == newer.tag } ?: run {
            downloadOrRecheck()
            return
        }
        updater.resume(target.tag, target.apkUrl)
    }
}

/**
 * Install permission: tapping "install latest" without "install unknown apps" enabled → the system jumps to the permission page,
 * and once the user grants it and returns to this page (ON_RESUME) the flow resumes automatically, no second tap needed.
 */
@Composable
internal fun AboutInstallPermissionEffect(controller: AboutUpdateController) {
    val context = LocalContext.current
    LifecycleResumeEffect(Unit) {
        // The user may have deleted the package in a file manager, or the system cleaned external storage: correct it with the disk facts first,
        // otherwise the page keeps saying "installer ready" and tapping "install latest" does nothing.
        controller.updater.verifyReady()
        val tag = (controller.status as? AboutUpdateStatus.Newer)?.tag
        // Install tapped and interrupted by the "install unknown apps" permission page: once granted, the install resumes automatically, no second tap.
        // No longer relying on the Failed state — a missing grant is already classified as "flow interrupted", not a download / install failure.
        if (tag != null &&
            controller.updater.pendingPermission.value &&
            context.packageManager.canRequestPackageInstalls()
        ) {
            controller.updater.installReady(tag)
        }
        onPauseOrDispose { }
    }
}
