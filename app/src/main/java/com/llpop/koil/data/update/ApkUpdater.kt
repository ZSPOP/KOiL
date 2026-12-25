package com.llpop.koil.data.update

import com.llpop.koil.BuildConfig
import android.app.Application
import com.llpop.koil.data.settings.AppSettings
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.net.toUri
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import com.llpop.koil.util.bestEffort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Failure reasons are given by type and the UI renders the copy from string resources: no Chinese may be hardcoded here — the project ships three languages. */
enum class UpdateFailure { DOWNLOAD, SIGNATURE, NO_PERMISSION, LAUNCH, NO_SPACE }

/** The update-package download / install state machine. The UI reads this single Flow and never decides "can it install" itself. */
sealed interface UpdateDownloadState {
    data object Idle : UpdateDownloadState

    data class Downloading(
        val received: Long,
        val total: Long,
        /**
         * The source is still being asked whether it can continue from the bytes on disk, so no byte of this transfer has landed yet.
         * [total] is kept for the paused bookkeeping, but the percentage is withheld: showing the disk figure would freeze the capsule
         * at the pause point for the whole handshake and then drop it to 0 when the source answers 200 (Gitee's attach link, measured),
         * which reads as a dead button that suddenly restarts.
         */
        val probing: Boolean = false,
    ) : UpdateDownloadState {
        /** Returns -1 when total is unknown (no Content-Length) or while probing, and the UI shows an indeterminate progress */
        val percent: Int
            get() = if (!probing && total > 0) ((received * 100) / total).toInt().coerceIn(0, 100) else -1
    }

    /**
     * Held by the user: the bytes already on disk stay there and a resume asks the source for the remaining range.
     *
     * Kept as its own state rather than a flag on [Downloading]: the screen must tell "still running" from "stopped where it is"
     * (the capsule copy switches between downloaded / paused) and only a state can carry that through the single flow.
     */
    data class Paused(val received: Long, val total: Long) : UpdateDownloadState {
        val percent: Int
            get() = if (total > 0) ((received * 100) / total).toInt().coerceIn(0, 100) else -1
    }

    data class Ready(val tag: String) : UpdateDownloadState

    /** [detail] goes only to logs/diagnostics; everything shown to users is the localized copy for [reason] */
    data class Failed(val reason: UpdateFailure, val detail: String? = null) : UpdateDownloadState
}

internal sealed interface FetchResult {
    class Ok(val file: File) : FetchResult
    class Bad(val reason: UpdateFailure, val detail: String) : FetchResult
}

/**
 * Downloads the APK in-app and launches the system installer (replacing "jump to the browser"). Not using the browser because: (1) a browser download lands in a public
 * directory, the system installer cannot read our private directory, and it takes another "pick a file" round; (2) the signature cannot be checked before installing, and on a mismatch the system just
 * says "app not installed", so users think the package is broken.
 *
 * All three checks must pass before launching the installer (missing one, better to redownload): (1) bytes — with a Content-Length the value must match the bytes actually
 * written (a truncated APK installs as INVALID_APK); (2) the PK magic — the first two bytes must be 0x50 0x4B (a proxy or carrier error page usually still returns 200);
 * (3) the signature — install only when it matches this device (GitHub and Gitee publish packages signed with the same keystore, so a mismatch can only mean the package was replaced
 * or this device has an older package with another signature).
 *
 * The download runs on the application-level scope: when the user taps the banner and switches away, a page scope would be cancelled and a download of tens of seconds would die silently.
 */
/**
 * Where landed packages live.
 *
 * Shared with [UpdateInstallReceiver] so the two cannot drift: the receiver deletes what this class wrote, and a private `apkDir()`
 * would have meant a second copy of the path that keeps compiling while quietly pointing somewhere else.
 */
/** Redirect targets this app accepts: the two release channels and their CDNs, nothing else. https only, never a downgrade */
internal val TRUSTED_REDIRECT_HOSTS = setOf("gitee.com", "github.com", "githubusercontent.com")

/** https only, and only to the hosts the two release channels redirect to: everything else is not this app's download */
internal fun isTrustedRedirectTarget(target: String): Boolean {
    val parsed = runCatching { URL(target) }.getOrNull() ?: return false
    if (parsed.protocol != "https") return false
    val host = parsed.host.orEmpty().lowercase()
    return TRUSTED_REDIRECT_HOSTS.any { host == it || host.endsWith(".$it") }
}

internal fun updateDirOf(context: android.content.Context): File =
    File(context.getExternalFilesDir(null) ?: context.cacheDir, "updates")

/** One host's answer: a whole body written, or a hard failure */
internal sealed interface Transfer {
    data class Done(val received: Long, val total: Long) : Transfer

    /**
     * [wroteAny] distinguishes "died before touching the disk" (safe to try another host) from "mid-body" (must not).
     * [stalled] marks "the body stopped making progress": the offset in the file is no longer trustworthy.
     */
    data class Failed(
        val result: FetchResult.Bad,
        val wroteAny: Boolean = false,
        val stalled: Boolean = false,
    ) : Transfer
}

/**
 * Walks the candidate sources for one download attempt, and decides when to move on, restart, or give up.
 *
 * The rules, in the order they are checked:
 * (1) a stalled body (or a range the source rejected) burns the single "start over from zero" voucher: the partial bytes go,
 *     the offset becomes 0 and the walk jumps to the last candidate — the same host for a resume, the fast domestic link for a fresh download;
 * (2) a source that died before writing a byte may be skipped, and the next one starts from the same offset;
 * (3) once bytes have landed, a fallback would append a second range onto the first and no check could prove the two halves belong
 *     to the same asset, so the attempt fails honestly instead.
 *
 * [attempt] and [onPartialDiscarded] are parameters rather than direct calls so that sequencing tests can drive
 * "stall, then restart succeeds" and "stall twice, then give up" without a network or real time.
 */
internal suspend fun runCandidates(
    candidates: List<String>,
    startAt: Long,
    onPartialDiscarded: () -> Unit,
    attempt: suspend (url: String, offset: Long) -> Transfer,
): Transfer {
    var offset = startAt
    var restartedFromZero = false
    var index = 0
    while (index < candidates.size) {
        val url = candidates[index]
        // The last candidate has no successor: a failure that wrote nothing there still has to be reported
        val last = index == candidates.lastIndex
        when (val outcome = attempt(url, offset)) {
            is Transfer.Done -> return outcome
            is Transfer.Failed -> {
                if (outcome.stalled && !restartedFromZero) {
                    Log.w("KOiL", "update transfer stalled at $offset bytes, restarting from 0")
                    restartedFromZero = true
                    offset = 0
                    onPartialDiscarded()
                    index = candidates.lastIndex
                    continue
                }
                if (!last && !outcome.wroteAny) {
                    Log.w("KOiL", "update source failed before writing (${outcome.result.detail}), trying the next one")
                    index++
                    continue
                }
                return outcome
            }
        }
    }
    return Transfer.Failed(FetchResult.Bad(UpdateFailure.DOWNLOAD, "no source could serve the package"))
}

/**
 * What a tap on the capsule means, decided from what the source is known to do with `Range` (null = not asked yet).
 *
 * Split out of `startDownload` so the "resume shows an indeterminate capsule, a known refusal restarts at once" rule
 * can be asserted without an Application, a file, or a connection.
 */
internal data class DownloadPlan(
    /** Sources to try: a resume that may continue stays on one host, since the bytes on disk came from it */
    val candidates: List<String>,
    /** State to show before any connection exists; null means "not a resume", so the current state is kept */
    val startingState: UpdateDownloadState?,
    /** The partial bytes must go at once: the source ignores `Range`, so this tap is a restart from zero */
    val discardPartial: Boolean,
    /** Whether the transfer may continue from the bytes on disk (unknown still counts as "may") */
    val continuing: Boolean,
)

internal fun planDownload(
    url: String,
    altUrl: String,
    resume: Boolean,
    rangeHonoured: Boolean?,
    diskBytes: Long,
    total: Long,
): DownloadPlan {
    val continuing = resume && rangeHonoured != false
    val candidates = if (continuing) listOf(url) else buildList {
        add(url)
        if (altUrl.isNotBlank() && altUrl != url) add(altUrl)
    }
    val state = when {
        !resume -> null
        // received is only for display (the version row keeps "4.3 / 8.2 MB" = what is already on disk); the percentage stays withheld
        continuing -> UpdateDownloadState.Downloading(diskBytes, total, probing = true)
        // Measured before: the source ignores `Range`, so this tap is a restart and 0% shows at once,
        // rather than freezing on the pause figure and dropping after the exchange
        else -> UpdateDownloadState.Downloading(0, total)
    }
    return DownloadPlan(candidates, state, discardPartial = resume && !continuing, continuing = continuing)
}

class ApkUpdater(
    private val app: Application,
    private val settings: AppSettings,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<UpdateDownloadState>(UpdateDownloadState.Idle)
    val state: StateFlow<UpdateDownloadState> = _state.asStateFlow()

    /**
     * "The user just tapped install but lacks the install-unknown-apps grant": **not a failure**.
     *
     * The package has landed and the `Ready` fact has not changed; the grant only interrupted the flow once.
     * This used to fail(NO_PERMISSION) directly, turning `Ready` into `Failed`,
     * which faded out the About page's "installer ready" status line leaving only the capsule — users thought the package was gone, and it reappeared after a cold start.
     */
    private val _pendingPermission = MutableStateFlow(false)
    val pendingPermission: StateFlow<Boolean> = _pendingPermission.asStateFlow()

    private var job: Job? = null

    /**
     * What each release host does with a `Range` request: true = continues (206), false = ignores the header and sends the whole asset (200).
     * Learned by [probeRangeSupport] before a download and from every resumed transfer, keyed by the host the check picked rather than the CDN
     * it redirects to, so a fallback to the other channel is not judged by the first one's behaviour.
     *
     * A resume never re-asks a source known to ignore the header: the restart happens at once, the capsule shows 0% from the first frame,
     * and a whole round trip plus a discarded body are saved. Absent means "not asked yet".
     */
    private val rangeCapability: MutableMap<String, Boolean> =
        java.util.Collections.synchronizedMap(mutableMapOf())

    private fun hostOf(url: String): String = runCatching { URL(url).host.orEmpty() }.getOrDefault("")

    private fun honoursRange(url: String): Boolean? = rangeCapability[hostOf(url)]

    /** The tag already downloaded (so "already downloaded, launch the installer again" avoids re-downloading several MB)
     *  `@Volatile`: the disk-restore runs on IO while the download check reads on the main thread. */
    @Volatile
    private var readyTag: String? = null

    /** A snapshot of the landed package's tag. The UI must not infer it from [state] alone: the package may still be intact in a failure state,
     *  and a Failed state yields no tag, which would misreport "downloaded but not installed" as "download failed". */
    val readyTagSnapshot: String?
        get() = readyTag

    /**
     * Restoring after a process restart.
     *
     * With `readyTag` only in memory, "download finished, not installed, app exited, come back" loses the only credential:
     * `updates/KOiL-update.apk` is still there but readyTag is null,
     * and a banner tap → `isReadyFor` false → `fetch()` first `dest.delete()`s and then downloads 6.7MB from scratch.
     * The file name is a constant (`KOiL-update.apk`) and nothing on disk says which tag it belongs to,
     * so the tag must be persisted alongside.
     */
    /** Whether the restore has completed. `download()` must wait for it, or `readyTag` is still null inside the restore window
     *  and the landed package on disk is deleted and downloaded again (the same outcome (1) fixes, only with a much shorter window). */
    private val restored = kotlinx.coroutines.CompletableDeferred<Unit>()

    init {
        scope.launch {
            try {
                // Legacy single-file packages (no version) are deleted first: they cannot be identified and nobody claims them
                apkDir()?.resolve(LEGACY_APK_NAME)?.delete()
                val saved = settings.updateReadyTag.first()
                if (saved.isNotBlank()) {
                    if (shouldDropReadyPackage(saved, BuildConfig.VERSION_NAME, apkFile(saved))) {
                        // This release is already installed: the package's tag is not newer than the current app version, so keeping it is useless (about 6.8MB).
                        // Without clearing it after an over-install it would sit in files/updates until the next new-package download prunes it
                        apkFile(saved)?.delete()
                        settings.setUpdateReadyTag(null)
                    } else if (isReadyFor(saved, saved, apkFile(saved))) {
                        readyTag = saved
                        _state.value = UpdateDownloadState.Ready(saved)
                    } else {
                        // The file was cleared by the system (external storage eviction / data clear / manual deletion) → the persisted tag is void too
                        settings.setUpdateReadyTag(null)
                    }
                }
                // Keep only the current tag's file: at most one package on disk, so the user need not guess which to delete
                prunePackages(keep = readyTag?.let { apkFile(it) })
                // A half-written temporary file is unrecoverable across a process death: nothing on disk records which tag those bytes
                // belong to, so the next download starts from 0 anyway. Keeping it would only hold several MB hostage until the user taps again.
                apkDir()?.resolve(APK_PART_NAME)?.delete()
            } finally {
                // download() must be released whether this succeeded or failed: blocking it means "tapping update does nothing"
                restored.complete(Unit)
            }
        }
    }

    /** Persist readyTag: called only after the in-memory change, guaranteeing this process sees it immediately */
    private fun persistReadyTag(tag: String?) {
        scope.launch { settings.setUpdateReadyTag(tag) }
    }

    private fun isReady(tag: String): Boolean = isReadyFor(tag, readyTag, apkFile(tag))

    /**
     * Starts the download. [url] is the Gitee asset direct link stored by UpdateChecker.
     * Repeated taps are safe: it returns immediately while the same download is running, opening no second connection.
     */
    fun download(tag: String, url: String, altUrl: String = "") =
        startDownload(tag, url, altUrl, resume = false)

    /**
     * Continues a paused download from the bytes already on disk.
     *
     * The resume asks the same source for `Range: bytes=<already>-`. A source that honours it answers 206 and only the remainder is
     * transferred; one that ignores the header (Gitee's attach link, measured) answers 200, and the bytes on disk are dropped so the
     * same source can start over. No other host is pulled in: continuing an offset across sources is what made a resume look alive
     * while actually crawling, and no check could prove the two halves belonged to the same asset.
     *
     * A stalled connection cannot be left to hang: a body that trickles slower than the read timeout never trips it,
     * and the capsule then sits at one percentage while every further tap is swallowed by the running job (seen on device).
     * So each attempt is watched by a progress deadline; a stall throws the partial bytes away and restarts once from 0.
     */
    fun resume(tag: String, url: String, altUrl: String = "") = startDownload(tag, url, altUrl, resume = true)

    private fun startDownload(tag: String, url: String, altUrl: String, resume: Boolean) {
        if (tag.isBlank() || url.isBlank()) return
        if (job?.isActive == true) return
        // A resume stays on the source the bytes came from: mixing two hosts under one offset is how "continued" turns into a slow,
        // stalling transfer whose bytes may not even belong to the same asset. [url] alone is the candidate then, and whether it can
        // continue is decided by its own answer to `Range` (206 continues, 200 restarts from 0).
        // A fresh download may fall back to the same tag on the other source, but only before the first byte lands.
        // The decision itself (candidates / starting state / whether to drop the partial bytes) sits in [planDownload].
        val plan = planDownload(
            url = url,
            altUrl = altUrl,
            resume = resume,
            rangeHonoured = if (resume) honoursRange(url) else null,
            // Say "working" before any connection exists: the request takes a moment, and a tap that leaves the capsule on
            // "paused" reads as a dead button. The phase is [UpdateDownloadState.Downloading.probing] rather than a percentage:
            // whether the source continues (206) or restarts (200) is unknown until it answers, and guessing in advance is how
            // the capsule ends up frozen at the pause point and then jumping to 1%.
            diskBytes = partFile()?.takeIf { it.exists() }?.length() ?: 0L,
            total = (_state.value as? UpdateDownloadState.Paused)?.total
                ?: (_state.value as? UpdateDownloadState.Downloading)?.total
                ?: 0L,
        )
        val candidates = plan.candidates
        val continuing = plan.continuing
        // The bytes go before the state changes: the restart is already decided, and a 0% capsule over a file that still holds
        // the old offset would be a lie if the tap is cancelled a moment later
        if (plan.discardPartial) partFile()?.delete()
        plan.startingState?.let { _state.value = it }

        job = scope.launch {
            // Wait for the disk restore first: readyTag is still null inside the restore window and a direct check would delete a good package and redownload
            restored.await()
            // Already downloaded means **only** launching the installer, never downloading again.
            // Without the grant install() fails(NO_PERMISSION) and returns false,
            // and continuing here would redownload 6.7MB for something unrelated to the package,
            // while fetch() would also `dest.delete()` the already downloaded file first.
            if (isReady(tag)) {
                if (!installReady(tag) &&
                    (_state.value as? UpdateDownloadState.Failed)?.reason == UpdateFailure.LAUNCH
                ) {
                    // Only "the file is there but the installer cannot be launched": the package is unusable, so delete it and let the next tap redownload
                    apkFile(tag)?.delete()
                    readyTag = null
                    persistReadyTag(null)
                }
                return@launch
            }
            // One cheap header-only question before the first download of this process: "do you serve ranges?"
            // It decides both the resume shortcut and the honesty of the paused state, and costs one round trip (the body is never read).
            val first = candidates.first()
            if (!continuing && honoursRange(first) == null) {
                probeRangeSupport(first)?.let { rangeCapability[hostOf(first)] = it }
            }
            // fetch must not be wrapped in runCatching: that also swallows CancellationException into null,
            // reporting "user cancelled" as a DOWNLOAD failure and turning the banner from "new version found" into "download failed".
            val result = try {
                fetch(tag, candidates, continuing)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("KOiL", "update download failed: ${e.message}")
                FetchResult.Bad(UpdateFailure.DOWNLOAD, e.message ?: "download interrupted unexpectedly")
            }
            when (result) {
                is FetchResult.Bad -> {
                    Log.w("KOiL", "update download aborted: ${result.detail}")
                    fail(result.reason, result.detail)
                }
                is FetchResult.Ok -> {
                    readyTag = tag
                    persistReadyTag(tag)
                    _state.value = UpdateDownloadState.Ready(tag)
                    // The installer is **not** launched automatically here. Doing so makes the system installer cover the About page immediately:
                    // the closing sequence "bar fills → holds at 100% → installer ready" would be cut to the background before it draws,
                    // and when the user returns they see only a black flash and "why did it jump away without responding".
                    // The closing animation and the "install latest" capsule both need those moments, and installing is the user's capsule tap.
                }
            }
        }
    }

    /**
     * Holds the download where it is: the temporary file stays on disk and the state becomes [UpdateDownloadState.Paused].
     *
     * Pausing is not cancelling: nothing is deleted and `readyTag` is untouched, so a resume continues from the same byte offset.
     * The bytes reported are the file's own length rather than the last emitted percent step — the step is emitted once per 1%,
     * so the state can be up to one step behind what has really landed.
     */
    fun pause() {
        // No job is not "nothing to pause": right after a resume the state is already Downloading while the host probe is still in flight,
        // and such a tap must go back to paused rather than be swallowed.
        job?.cancel()
        job = null
        val total = (_state.value as? UpdateDownloadState.Downloading)?.total
            ?: (_state.value as? UpdateDownloadState.Paused)?.total
            ?: 0L
        val written = partFile()?.takeIf { it.exists() }?.length() ?: 0L
        if (written <= 0) {
            // Nothing landed: there is no offset to resume from, so this is a plain cancel
            partFile()?.delete()
            _state.value = UpdateDownloadState.Idle
            return
        }
        _state.value = UpdateDownloadState.Paused(written, total)
    }

    /**
     * Cancels the download in progress.
     *
     * Without this entry point a mistap or second thought leaves the user waiting tens of seconds or killing the app — `scope` is application-level,
     * so `job` only ever ends naturally. After cancelling, state must leave `Downloading`: otherwise the banner sticks
     * on a dead percentage and looks like "the download is stuck", exactly the symptom (2) fixes.
     *
     * `readyTag` is cleared too: a half package failed validation and must not count as "already downloaded".
     */
    fun cancel() {
        val running = job
        running?.cancel()
        job = null
        // Delete only the temporary file **this download** wrote. The final package is not on this download's write path (see partFile),
        // so cancelling must not touch it: the user may have just downloaded a version not yet installed, and cancelling another download must not destroy it.
        // readyTag is likewise kept — it points at the final package and has nothing to do with the cancelled download.
        if (_state.value is UpdateDownloadState.Downloading || _state.value is UpdateDownloadState.Paused) {
            partFile()?.delete()
        }
        _state.value = UpdateDownloadState.Idle
    }

    /**
     * The unified failure exit: it only changes state and emits no event.
     *
     * A failure is a lasting state of "there is an update but this attempt did not install", not a one-off notification: emitted via Toast/SharedFlow →
     * the home and settings pages composed together each receive one (a double pop), and with no subscriber `tryEmit` drops it (no notice after switching away).
     * Display is left to the UI reading state in place: the banner shows "· failed" and swaps the action for "retry", the settings page shows the reason.
     *
     * readyTag is always kept: the download writes to a temporary file first and any failure deletes only `.part`, so the final package was never touched —
     * a failure does not mean a broken package, and dropping the credential would turn the intact file on disk into an unclaimed orphan (occupying several MB until the next successful
     * download overwrites it). A genuinely unusable package (file present, installer cannot launch) is deleted explicitly by the LAUNCH branch in [download].
     */
    private fun fail(reason: UpdateFailure, detail: String? = null) {
        _state.value = UpdateDownloadState.Failed(reason, detail)
    }

    /**
     * The final package's size on disk; null when there is none.
     * Only for the UI to display the size (the cold-start restored state has no sample from "this download", so the size can only come from the file).
     */
    fun readyPackageBytes(): Long? =
        readyTag?.let { apkFile(it) }?.takeIf { it.exists() }?.length()?.takeIf { it > 0 }

    /** Launches the installer directly when already downloaded; false means not downloaded yet or not launched */
    fun installReady(tag: String): Boolean {
        // A tag mismatch must not install: the final path may hold the **previous** version's package (the new one is not downloaded yet),
        // and installing it would put the user back on the old version
        if (!isReady(tag)) {
            // The package is gone from disk (manually deleted by the user, external storage cleaned by the system): void both the in-memory and persisted record,
            // and the UI collapses "installer ready" on its next frame. Continuing to show a non-existent package is lying.
            verifyReady()
            return false
        }
        val file = apkFile(tag) ?: return false
        return install(file)
    }

    /**
     * Corrects "already downloaded" with disk reality: when the file is gone, clear [readyTag], the persisted marker and the `Ready` state together.
     *
     * It previously trusted only the in-memory `readyTag`, so after the user deleted the APK in a file manager the About page
     * still said "installer ready" and tapping "install latest" did nothing — because [installReady]
     * silently returned when `file.exists()` was false.
     *
     * @return the tag while it is still valid, otherwise null
     */
    fun verifyReady(): String? {
        val tag = readyTag ?: return null
        if (isReadyFor(tag, tag, apkFile(tag))) return tag
        readyTag = null
        persistReadyTag(null)
        _state.value = UpdateDownloadState.Idle
        return null
    }

    private fun install(file: File): Boolean {
        // minSdk 33 is far above O: canRequestPackageInstalls always exists, so no version check is needed
        if (!app.packageManager.canRequestPackageInstalls()) {
            // Without the install-unknown-apps grant the system installer refuses outright and the user cannot see why.
            // Jump to this app's grant page first and tap again after returning; no silent retry.
            // **fail() is not called**: Ready is a disk fact, and turning it into Failed would wipe the status line's "installer ready";
            // pendingPermission records "awaiting the grant" and the page continues the install automatically on ON_RESUME.
            _pendingPermission.value = true
            runCatching {
                app.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        "package:${app.packageName}".toUri()
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.onFailure { Log.w("KOiL", "open unknown-source settings failed: ${it.message}") }
            return false
        }

        _pendingPermission.value = false
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            app.startActivity(intent)
            // The "notified" marker is **not** written here. startActivity returning only means the installer appeared, and the user may tap cancel;
            // marking it early would disable the system notification's throttle and red dot together, leaving them on the old version with no hint for a long time.
            // After a successful install isNewerRelease(latest, current version) is naturally false and the red dot disappears on its own —
            // nobody needs to write it early to cover this case.
            true
        }.onFailure {
            Log.w("KOiL", "launch installer failed: ${it.message}")
            fail(UpdateFailure.LAUNCH, it.message)
        }.getOrDefault(false)
    }

    private fun apkDir(): File? = updateDirOf(app)

    /**
     * The final package's path **carries the version**: `updates/KOiL-V1.2.3.apk`.
     *
     * It used to be the fixed `KOiL-update.apk`, with no version clue on disk beyond the tag in DataStore —
     * seeing a run of same-named files in a file manager gave no way to tell which to delete, and an old package could never be identified as anyone's.
     */
    private fun apkFile(tag: String): File? =
        apkDir()?.resolve(apkFileNameFor(tag))

    /** Keeps only [keep] and deletes every other `.apk` (temporary `.part` files are untouched, managed by the download itself) */
    private fun prunePackages(keep: File?) {
        val dir = apkDir() ?: return
        val files = dir.listFiles() ?: return
        files.forEach { f ->
            if (f.isFile && shouldPrunePackage(f.name, keep?.name)) {
                bestEffort { f.delete() }
            }
        }
    }

    /**
     * The temporary file during a download. The new package is **written here first**, and only after every check (length / PK magic / signature) passes is it atomically moved over the final path.
     *
     * Writing straight to the final path and `delete()`ing it at the start meant "starting a new download destroys the previously downloaded package":
     * with one version waiting to install and the next failing or being cancelled midway, only a half file was left and neither could install.
     * Through a temporary file the final package stays intact for the whole download, and the swap is the single moment "the new package has landed".
     */
    private fun partFile(): File? = updateDirOf(app).resolve(APK_PART_NAME)

    /**
     * Downloads the package and reuses the bytes already on disk when [resume].
     *
     * [candidates] holds one link on a resume and up to two on a fresh download (the picked one, plus the same tag on the other source).
     * A resume deliberately stays on one host: the bytes on disk came from it, and the only question is whether it honours `Range` —
     * asking is free, and a 206 continues while a 200 restarts from 0 on the same host. Two hosts under one offset would mix bytes of
     * two transfers, which is slower in practice and cannot be verified afterwards.
     */
    private suspend fun fetch(tag: String, candidates: List<String>, resume: Boolean): FetchResult {
        val dest = partFile() ?: return FetchResult.Bad(UpdateFailure.DOWNLOAD, "cannot create the cache directory")
        dest.parentFile?.mkdirs()
        // A fresh download never inherits the previous half-written bytes. **The final package is untouched**, it may be waiting to install.
        // A resume keeps exactly those bytes: they are the offset the Range header asks from.
        val startAt = if (resume) dest.takeIf { it.exists() }?.length() ?: 0L else 0L
        if (startAt <= 0) dest.delete()

        // The candidate walk (voucher / fallback rules) lives in [runCandidates] so it can be unit-tested without a network;
        // what stays here is the part that needs a real file: length, PK magic, signature and the final swap.
        val received: Long
        val total: Long
        when (val outcome = runCandidates(
            candidates = candidates,
            startAt = startAt,
            onPartialDiscarded = { dest.delete() },
            attempt = { url, offset -> transfer(dest, url, offset) },
        )) {
            is Transfer.Failed -> {
                dest.delete()
                return outcome.result
            }
            is Transfer.Done -> {
                received = outcome.received
                total = outcome.total
            }
        }

        // (1) length
        if (total > 0 && received != total) {
            dest.delete()
            return FetchResult.Bad(UpdateFailure.DOWNLOAD, "incomplete: $received/$total bytes")
        }
        if (received <= 0) {
            dest.delete()
            return FetchResult.Bad(UpdateFailure.DOWNLOAD, "the downloaded file is empty")
        }
        // (2) PK magic
        if (!hasZipMagic(dest)) {
            dest.delete()
            return FetchResult.Bad(UpdateFailure.DOWNLOAD, "content is not an APK (a proxy may have injected an error page)")
        }
        // (3) signature
        signatureProblem(dest)?.let {
            dest.delete()
            return it
        }
        // Only after all three checks pass is the final package swapped: readyTag follows the swap,
        // whereas the previously "downloaded, not installed" package was the only installable file on disk before
        val final = apkFile(tag) ?: return FetchResult.Bad(UpdateFailure.DOWNLOAD, "cannot create the cache directory")
        val moved = runCatching {
            java.nio.file.Files.move(
                dest.toPath(),
                final.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
            true
        }.getOrElse { false }
        if (!moved) {
            dest.delete()
            return FetchResult.Bad(UpdateFailure.DOWNLOAD, "cannot replace the update package")
        }
        // The new package has landed, so the old version's package is meaningless (installing it would be a downgrade) and is cleared too
        prunePackages(keep = final)
        return FetchResult.Ok(final)
    }

    /**
     * One transfer attempt against one host, redirects included.
     *
     * `startAt > 0` asks for the remainder. A source that honours it answers 206 and the body is appended at that offset; a source
     * that ignores it answers 200 with the whole asset, in which case the temporary file is truncated and downloaded again from 0 —
     * the only honest thing left, and the behaviour Gitee's attach link has always shown.
     */
    /**
     * Asks the source point-blank whether it serves partial content: one `Range: bytes=0-1` request, headers only, body never read.
     * Gitee's attach link answers 200 with the whole asset, GitHub's release asset answers 206, so a later pause can be described
     * honestly and a known refusal does not cost a wasted exchange on every resume. Null means "still unknown" (probe failed).
     */
    private fun probeRangeSupport(url: String): Boolean? {
        var current = url
        var hops = 0
        while (hops <= MAX_REDIRECT) {
            val conn = runCatching { URL(current).openConnection() as HttpURLConnection }.getOrNull() ?: return null
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = CONNECT_TIMEOUT_MS
                conn.readTimeout = CONNECT_TIMEOUT_MS
                conn.setRequestProperty("User-Agent", "KOiL-Android")
                conn.setRequestProperty("Range", "bytes=0-1")
                when (val code = conn.responseCode) {
                    in 300..399 -> {
                        val location = conn.getHeaderField("Location") ?: return null
                        val next = URL(URL(current), location).toString()
                        if (!isTrustedRedirect(next)) return null
                        current = next
                        hops++
                    }
                    206 -> return true
                    in 200..299 -> return false
                    else -> return null
                }
            } catch (e: Exception) {
                Log.w("KOiL", "range probe failed: ${e.message}")
                return null
            } finally {
                bestEffort { conn.disconnect() }
            }
            continue
        }
        return null
    }

    private fun isTrustedRedirect(target: String): Boolean = isTrustedRedirectTarget(target)

    private suspend fun transfer(dest: File, url: String, startAt: Long): Transfer {
        var current = url
        var hops = 0
        while (true) {
            // Cancellation takes effect inside the blocking read: checked per hop and per chunk, otherwise it waits for readTimeout(30s) to stop
            coroutineContext.ensureActive()
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                // Gitee's download link measured 302 → 302 → CDN, so redirects must be followed manually:
                // with automatic following the intermediate Location is unavailable, and a failure cannot be traced to the hop that broke.
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "KOiL-Android")
                if (startAt > 0) setRequestProperty("Range", "bytes=$startAt-")
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location")
                        ?: return Transfer.Failed(
                            FetchResult.Bad(UpdateFailure.DOWNLOAD, "redirect missing Location (HTTP $code)"),
                        )
                    if (++hops > MAX_REDIRECT) {
                        return Transfer.Failed(
                            FetchResult.Bad(UpdateFailure.DOWNLOAD, "more than $MAX_REDIRECT redirects"),
                        )
                    }
                    val next = URL(URL(current), location).toString()
                    if (!isTrustedRedirect(next)) {
                        // A release channel redirects to its own CDN and nowhere else: following anything else would hand the package
                        // (and the user's download) to a host nobody vouched for, including a downgrade to plain http
                        Log.w("KOiL", "refusing redirect to $next")
                        return Transfer.Failed(FetchResult.Bad(UpdateFailure.DOWNLOAD, "redirect to an untrusted host"))
                    }
                    current = next
                    continue
                }
                if (code == 416) {
                    // The file on disk is already at (or past) the remote length: the range makes no sense. The bytes are dropped and the
                    // failure is reported as a stall, which is what makes fetch() take its single "start over from 0" voucher - a plain
                    // failure here would end the download instead of restarting it, contradicting the log line below.
                    Log.w("KOiL", "update resume rejected (HTTP 416), restarting from 0")
                    dest.delete()
                    return Transfer.Failed(
                        FetchResult.Bad(UpdateFailure.DOWNLOAD, "resume rejected: $startAt bytes already on disk"),
                        stalled = true,
                    )
                }
                if (code !in 200..299) {
                    return Transfer.Failed(FetchResult.Bad(UpdateFailure.DOWNLOAD, "HTTP $code"))
                }

                // 206 means the source honoured the range and only the remainder is in the body; 200 means it ignored the header and sent everything again.
                val rangeHonoured = startAt > 0 && code == HttpURLConnection.HTTP_PARTIAL
                if (startAt > 0) rangeCapability[hostOf(url)] = rangeHonoured
                if (startAt > 0 && !rangeHonoured) {
                    Log.w("KOiL", "update resume unsupported by the source, restarting from 0")
                    dest.delete()
                }
                var received = if (rangeHonoured) startAt else 0L
                var wroteBeyondStart = false
                val length = conn.contentLengthLong
                val total = if (rangeHonoured) {
                    contentRangeTotal(conn.getHeaderField("Content-Range"))
                        ?: if (length >= 0) startAt + length else -1L
                } else {
                    length
                }
                // 6.6MB / 16KB ≈ 400 reads, and emitting a StateFlow per chunk would push 400 recompositions,
                // while the UI only uses the integer percent: a 1% step suffices, and the first chunk must emit once (percent may stay 0)
                // Refuse up front instead of failing halfway: a full disk writes a truncated package, and every later check then reports
                // "download failed" for a network the user cannot fix. The free space is compared with what this transfer still has to write.
                val needed = if (rangeHonoured && total > 0) total - startAt else total
                if (needed > 0) {
                    // Lint suggests getAllocatableBytes, which also counts clearable cache. That is the wrong number here:
                    // this check must refuse before a byte is written, so it has to test the space the filesystem really has.
                    @Suppress("UsableSpace")
                    val free = dest.parentFile?.usableSpace ?: Long.MAX_VALUE
                    if (free in 1 until needed) {
                        Log.w("KOiL", "update needs $needed bytes, $free available")
                        return Transfer.Failed(FetchResult.Bad(UpdateFailure.NO_SPACE, "storage $free < $needed"))
                    }
                }
                var lastPercent = Int.MIN_VALUE
                // Progress watchdog: `readTimeout` only guards a single read, so a body that trickles a few bytes now and then
                // never trips it and the capsule sits at one percentage indefinitely. The deadline is on **progress**, not on the socket.
                val lastProgressAt = java.util.concurrent.atomic.AtomicLong(System.nanoTime())
                val transferDone = java.util.concurrent.atomic.AtomicBoolean(false)
                val watchdog = Thread {
                    while (!transferDone.get()) {
                        try {
                            Thread.sleep(WATCHDOG_TICK_MS)
                        } catch (e: InterruptedException) {
                            return@Thread
                        }
                        if (System.nanoTime() - lastProgressAt.get() > STALL_TIMEOUT_MS * 1_000_000L) {
                            Log.w("KOiL", "update transfer made no progress in ${STALL_TIMEOUT_MS}ms, dropping the connection")
                            bestEffort { conn.disconnect() }
                            return@Thread
                        }
                    }
                }.apply {
                    isDaemon = true
                    name = "koil-update-watchdog"
                    start()
                }
                try {
                    conn.inputStream.use { input ->
                        java.io.FileOutputStream(dest, rangeHonoured).use { out ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                wroteBeyondStart = true
                                received += n
                                lastProgressAt.set(System.nanoTime())
                                val percent = UpdateDownloadState.Downloading(received, total).percent
                                if (percent != lastPercent) {
                                    lastPercent = percent
                                    _state.value = UpdateDownloadState.Downloading(received, total)
                                }
                            }
                        }
                    }
                } catch (e: java.io.IOException) {
                    val stalled = System.nanoTime() - lastProgressAt.get() > STALL_TIMEOUT_MS * 1_000_000L
                    return Transfer.Failed(
                        FetchResult.Bad(UpdateFailure.DOWNLOAD, e.message ?: "read interrupted"),
                        wroteAny = wroteBeyondStart,
                        stalled = stalled,
                    )
                } finally {
                    transferDone.set(true)
                    watchdog.interrupt()
                }
                return Transfer.Done(received, total)
            } finally {
                bestEffort { conn.disconnect() }
            }
        }
    }

    private fun hasZipMagic(file: File): Boolean = runCatching {
        file.inputStream().use { input ->
            val b = ByteArray(2)
            input.read(b) == 2 && b[0] == 0x50.toByte() && b[1] == 0x4B.toByte()
        }
    }.getOrDefault(false)

    /** Null means the signatures match; otherwise the failure reason and diagnostic detail are given */
    private fun signatureProblem(file: File): FetchResult.Bad? = runCatching {
        val pm = app.packageManager
        @Suppress("DEPRECATION")
        val archive = pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: return FetchResult.Bad(UpdateFailure.SIGNATURE, "cannot parse the APK (possibly corrupted)")

        // Both sides use apkContentsSigners, not signingCertificateHistory:
        // the latter includes "certificates used in the past", so a new package signed with the old certificate would be judged a match,
        // while the system installs with the new certificate — the pre-check would lose its point.
        val archiveSigners = archive.signingInfo?.apkContentsSigners
            ?.takeIf { it.isNotEmpty() }
            ?: return FetchResult.Bad(UpdateFailure.SIGNATURE, "the APK has no signing information")

        @Suppress("DEPRECATION")
        val selfInfo = pm.getPackageInfo(app.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val selfSigners = selfInfo.signingInfo?.apkContentsSigners
            ?.takeIf { it.isNotEmpty() }
            ?: return FetchResult.Bad(UpdateFailure.SIGNATURE, "failed to read the local signature")

        val same = archiveSigners.any { a -> selfSigners.any { b -> a == b } }
        if (same) null else FetchResult.Bad(UpdateFailure.SIGNATURE, "signature differs from this device")
    }.getOrElse { FetchResult.Bad(UpdateFailure.SIGNATURE, "signature verification error: ${it.message}") }

    /** Parses the total size out of a 206 response's `Content-Range: bytes 100-8587164/8587165`; null when absent or malformed */
    private fun contentRangeTotal(header: String?): Long? {
        val slash = header?.lastIndexOf('/') ?: return null
        return header.substring(slash + 1).trim().toLongOrNull()
    }

    private companion object {
        const val APK_MIME = "application/vnd.android.package-archive"
        /** The legacy file name: single file, no version, nothing on disk identifies its tag. Cleared at startup */
        const val LEGACY_APK_NAME = "KOiL-update.apk"
        const val APK_PART_NAME = "KOiL-update.part"
        const val MAX_REDIRECT = 5

        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 30_000

        /** No-progress deadline for a body transfer (see the watchdog in [transfer]) */
        const val STALL_TIMEOUT_MS = 12_000L

        /** How often the watchdog compares the progress clock */
        const val WATCHDOG_TICK_MS = 1_000L
    }
}

/**
 * "Is this tag's package already downloaded".
 * The test is **whether the file exists**, not state: a first install necessarily goes through
 * "download done → no grant → jump to settings → grant → return and tap again", when state has already become
 * Failed(NO_PERMISSION); judging by state would download another 6.6MB.
 * A top-level pure function so it can be unit-tested (nothing else guards this logic).
 */
internal fun isReadyFor(tag: String, readyTag: String?, file: File?): Boolean =
    // The length must be checked too: `exists()` is also true for a 0-byte file, and an empty shell left by an interrupted download is exactly that.
    // Testing mere existence would launch the installer on "install latest" and the system would report "there was a problem parsing the package".
    readyTag == tag && file != null && file.exists() && file.length() > 0L

/**
 * The final package's file name: `KOiL-V1.2.3.apk`.
 *
 * A top-level pure function only so it can be unit-tested: this name decides both "can you tell the version on disk at a glance"
 * and "which file to keep when deleting old packages", and neither should be guessed from reading the code.
 */
internal fun apkFileNameFor(tag: String): String = "KOiL-V${normalizeVersion(tag)}.apk"

/**
 * "Should the downloaded package be dropped at startup": the version inside is **not newer than the current app**, so it is already installed.
 *
 * A pure function because it decides whether that 6.8MB survives an upgrade: deciding early deletes a package the user has not installed,
 * deciding late leaves it piling up in `files/updates`.
 */
internal fun shouldDropReadyPackage(readyTag: String, installedVersion: String, file: File?): Boolean =
    readyTag.isNotBlank() &&
        file != null &&
        file.exists() &&
        !isNewerRelease(readyTag, installedVersion)

/** Cleanup criterion: touch only `.apk` and never the one to keep (`.part` is managed by the download itself) */
internal fun shouldPrunePackage(fileName: String, keepName: String?): Boolean =
    fileName.endsWith(".apk", ignoreCase = true) && fileName != keepName

