package com.llpop.koil.data.update

import android.util.Log
import com.llpop.koil.BuildConfig
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.AppClock
import com.llpop.koil.util.bestEffort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

/**
 * The result of one check. The tag and the direct link **must come from one snapshot**:
 * passing them as two variables produces a mismatched download where "the tag is V9.0.10 but the link is still V9.0.9",
 * and a real APK is downloaded that passes all three checks, so the user installs the old version and the new one is marked read.
 */
data class UpdateTarget(
    val tag: String,
    val apkUrl: String,
    /**
     * The same release's link on the other source (empty when unknown or when the two sources disagree on the tag).
     * It is a first-download fallback: when the primary host dies before writing a byte, the transfer restarts on this one
     * instead of failing. A resume never switches host — see `ApkUpdater.resume`.
     */
    val altUrl: String = "",
)

/**
 * How one check result is applied to the stored state (the single basis of [UpdateChecker.refresh]).
 *
 * Three states rather than "target present/absent": two states would flatten "confirmed no newer version" and "the new version's link is not ready" into the same null,
 * leaving the caller two options — treat both as a clear, wiping the working direct link the user holds; or treat both as a write,
 * storing (tag, ""), which gives "shows an update, every tap goes to the browser, no re-check inside the throttle window" a reproducible path.
 */
sealed interface UpdatePersistAction {
    /** Confirmed newer with a usable direct link: write (tag, apkUrl). */
    data class Write(val target: UpdateTarget) : UpdatePersistAction

    /** Confirmed not newer than this device: clear the old values so nothing in storage points at a lower version. */
    data object Clear : UpdatePersistAction

    /** Confirmed newer but the direct link is not ready (Gitee's "release created, apk asset still uploading" mirror window): write nothing, clear nothing. */
    data object Keep : UpdatePersistAction
}

/**
 * Decides which action one check lands on.
 *
 * A pure function for unit testing: it decides whether the deadlock above can recur, and that should not be verified only by reproducing it on a device.
 */
fun resolvePersistAction(
    tag: String,
    apkUrl: String,
    newer: Boolean,
    altUrl: String = "",
): UpdatePersistAction = when {
    !newer -> UpdatePersistAction.Clear
    apkUrl.isBlank() -> UpdatePersistAction.Keep
    else -> UpdatePersistAction.Write(UpdateTarget(tag, apkUrl, altUrl))
}

/**
 * Whether this action counts as "one successful check".
 *
 * Keep does not: if an empty direct link also advanced the throttle timestamp, the next cold start that should re-check and fill the link would be skipped by the 45-minute window.
 */
val UpdatePersistAction.advancesLastCheckAt: Boolean
    get() = this !is UpdatePersistAction.Keep

/**
 * The three-state result of one check.
 * "Target present/absent" cannot express it: "confirmed no new version" and "network failure" would flatten into the same null,
 * and the settings page could not tell whether to show "already up to date" or "check failed".
 */
sealed interface RefreshOutcome {
    data class Newer(val target: UpdateTarget) : RefreshOutcome
    data object Latest : RefreshOutcome
    data object Failed : RefreshOutcome
}

/**
 * What one check learned from the two sources, before anything is written.
 *
 * [None] and [Failed] were a single null before, and the caller had to guess: it read that null as a network failure,
 * wrote a failure timestamp, left the throttle unmoved and painted "check failed" -- for a round where both sources
 * answered perfectly and simply had nothing usable to offer (a Release whose asset is not uploaded yet). The settings
 * page then shows a permanent failure and the 45-minute throttle never advances, so the entry sits on "failed" while
 * the source is healthy.
 */
internal sealed interface LatestAnswer {
    /** A source answered with a target worth looking at. */
    data class Found(val target: UpdateTarget) : LatestAnswer

    /** Both sources answered and neither offered anything usable this round: keep the stored target, count this as a check. */
    data object None : LatestAnswer

    /** Neither source answered: nothing is known about the release, so this is a failure. */
    data object Failed : LatestAnswer
}

/**
 * What one answer means for the stored state and the failure marker.
 *
 * A pure function so the "answered but nothing usable" path can be verified in a JVM test: it is exactly the path that
 * used to write a failure timestamp on a healthy round.
 */
internal data class CheckPlan(val failed: Boolean, val target: UpdateTarget?)

internal fun planCheck(answer: LatestAnswer): CheckPlan = when (answer) {
    is LatestAnswer.Found -> CheckPlan(failed = false, target = answer.target)
    LatestAnswer.None -> CheckPlan(failed = false, target = null)
    LatestAnswer.Failed -> CheckPlan(failed = true, target = null)
}

@Serializable
private data class GiteeAsset(
    @SerialName("browser_download_url") val url: String = "",
    val name: String = "",
)

@Serializable
private data class GiteeRelease(
    @SerialName("tag_name") val tagName: String = "",
    val prerelease: Boolean = false,
    val assets: List<GiteeAsset> = emptyList(),
)

/**
 * App update checking. The cold-start / foreground-return silent check ([checkIfDue], 45-minute throttle) and the settings page's manual "check for updates"
 * ([refresh]) share one channel, with the result stored in DataStore: `updateTargetPair` lets the UI show a red dot and start the download,
 * and `updateLastCheckAt` is the throttle basis.
 *
 * Design trade-offs: no third-party HTTP library (one GET, 6-second timeout, JSON via the existing kotlinx.serialization);
 * failures never write fake data (the previous tag + link are kept and null is returned to say "nothing found this time");
 * the 45-minute throttle lives on the startup side (called every time, but only the call beyond the window really requests, so frequent restarts cost almost no traffic).
 */
class UpdateChecker(private val settings: AppSettings) {

    /** Timestamp of the most recent **successful** check (0 = never checked). */
    fun lastCheckAt(): Flow<Long> = settings.updateLastCheckAt

    /**
     * Timestamp of the most recent **failed** check (0 = no unrecovered failure right now).
     * A failed silent background check shows the user nothing (no pop, no red dot), so a long-unavailable source looks like
     * "there is never a new version". The settings page hints with this value, cleared by one success.
     */
    fun lastFailedAt(): Flow<Long> = settings.updateLastFailedAt

    /**
     * The **single snapshot** of tag and direct link. The UI always reads this and never subscribes to latestTag / latestApkUrl separately:
     * two collects are two frames, and in between it may read "new tag + old url" → download the previous version, pass every check,
     * still install the old version and mark the new one read. A single DataStore map removes that window.
     */
    fun updateTarget(): Flow<UpdateTarget?> =
        settings.updateTargetPair.map { (tag, url, altUrl) ->
            if (tag.isBlank()) null else UpdateTarget(tag, url, altUrl)
        }

    /**
     * The cold-start / foreground-return silent check: returns null at once when less than [INTERVAL_MS] has passed since the last **successful** check (no request, no write).
     * The timestamp comes from the device's wall clock; an abnormal difference caused by a system time change is treated as "time to check" (better one extra check than a missed hint).
     *
     * The 45-minute interval: a longer window would let the cold start right after installing a package record that release as latest,
     * and a new version would wait for the whole window, appearing as "it never checks automatically".
     * 45 minutes is chosen (Gitee's anonymous quota is far above that rate, so no throttling),
     * and "foreground return" uses the same channel, so everyday app usage hardly ever misses a new version.
     */
    suspend fun checkIfDue(): UpdateTarget? {
        val last = settings.updateLastCheckAt.first()
        val elapsed = AppClock.millis() - last
        if (last > 0 && elapsed in 0 until INTERVAL_MS) return null
        return (refresh() as? RefreshOutcome.Newer)?.target
    }

    /**
     * A "newer than this device" snapshot already in storage, with no network request.
     *
     * Why it is needed: the notification used to hang only on [checkIfDue]'s "request succeeded" exit,
     * and [checkIfDue] has its own 45-minute throttle — on a throttle hit it sends no request at all, so no notification either.
     * That produced the split "the About page's red dot and capsule say there is a new version while the shade has nothing":
     * the user already knows and the notification is waiting for the next window. Reading DataStore once on foreground return fills that gap.
     *
     * Only a tag strictly newer than this device counts (the same source as this file's single criterion [isNewerRelease]), so a stale tag left in storage never notifies.
     */
    suspend fun storedNewerTarget(): UpdateTarget? {
        val target = updateTarget().first() ?: return null
        return if (isNewerRelease(target.tag, BuildConfig.VERSION_NAME)) target else null
    }

    /**
     * Requests Gitee Releases once, for real.
     *
     * The return value already includes "is it newer than this device", so the UI branches on the three states directly and never runs `compareVersionNames` again
     * ([isNewerRelease]'s documentation requires a single criterion; two copies will diverge sooner or later).
     */
    suspend fun refresh(): RefreshOutcome = withContext(Dispatchers.IO) {
        val answer = runCatching { fetchLatestTarget() }
            .onFailure { Log.w("KOiL", "update check failed: ${it.message}") }
            // A thrown exception means the request itself broke, which is the same state as "neither source answered".
            .getOrNull() ?: LatestAnswer.Failed
        val plan = planCheck(answer)
        if (plan.failed) {
            // Keep a timestamp on failure: the background check is fully silent, and leaving no record equals "nothing happened"
            bestEffort { settings.setUpdateLastFailedAt(AppClock.millis()) }
            return@withContext RefreshOutcome.Failed
        }
        val target = plan.target
            ?: run {
                // Answered, but nothing usable this round (a Release whose asset is not uploaded yet). The source is
                // healthy, so clear the failure marker, count this as a check so the 45-minute throttle keeps working,
                // and leave the stored target alone: clearing it here would put the red dot out silently.
                bestEffort { settings.setUpdateLastFailedAt(0L) }
                bestEffort { settings.setUpdateLastCheckAt(AppClock.millis()) }
                Log.i("KOiL", "update check ok: nothing usable this round")
                return@withContext RefreshOutcome.Latest
            }
        // A successful request means the source works, so clear the failure marker.
        // It sits here rather than after persist: even when this round is Keep (the link is not ready), the source itself is reachable.
        bestEffort { settings.setUpdateLastFailedAt(0L) }

        // Only a release strictly newer than this device counts: a non-newer tag is never stored,
        // so the settings page has no hint or jump entry pointing at a lower version
        val newer = isNewerRelease(target.tag, BuildConfig.VERSION_NAME)
        // The storage basis is in resolvePersistAction: when the link is not ready this round neither writes nor clears (Keep)
        val action = resolvePersistAction(target.tag, target.apkUrl, newer, target.altUrl)
        // The tag and the direct link are written in **one edit**: two separate writes leave a persistent mismatch "tag updated, link still the old version"
        runCatching {
            when (action) {
                is UpdatePersistAction.Write ->
                    settings.setUpdateTarget(
                        tag = action.target.tag,
                        apkUrl = action.target.apkUrl,
                        altUrl = action.target.altUrl,
                    )

                UpdatePersistAction.Clear ->
                    settings.setUpdateTarget(tag = "", apkUrl = "")

                // A new version found but the link is not ready: the last usable link stays in storage,
                // so the banner and red dot do not vanish just because this round hit the window
                UpdatePersistAction.Keep -> Unit
            }
            // Only Write / Clear count as a successful check and advance the throttle timestamp; Keep does not
            if (action.advancesLastCheckAt) settings.setUpdateLastCheckAt(AppClock.millis())
        }.onFailure { Log.w("KOiL", "persist update target failed: ${it.message}") }
        // Carry newer: otherwise "confirmed no new version" and "a new version found" log identically and cannot be told apart when debugging
        Log.i(
            "KOiL",
            "update check ok: latest=${target.tag} apk=${target.apkUrl.ifEmpty { "-" }} newer=$newer",
        )
        if (newer) RefreshOutcome.Newer(target) else RefreshOutcome.Latest
    }

    /**
     * Reads the release **list** from both sources and picks the entry with the highest version number itself.
     *
     * Not `/releases/latest`: its "latest" means "most recently created", not "highest version". Re-uploading an old version (which really happened in
     * this repository) yields a new id and a new created_at, so latest returns the old version → not newer than this device →
     * storage cleared → **the red dot goes out silently**. The list endpoint's 20 entries per page (keep=5) cover it, trading a few KB of response for a whole class of silent failure.
     *
     * Two sources with different jobs: Gitee is the **delivery channel** (fast domestically, usable APK direct links) but may
     * rate-limit, lag the mirror or be entirely unreachable; GitHub is the **backing source** (same tag naming and assets
     * structure, and the source the mirror is copied from). The role is decided by [resolveLatestTarget], not by "whoever
     * answers first": the higher version still wins, so a lagging mirror takes GitHub's, and a version Gitee alone knows
     * is not an update at all.
     */
    private suspend fun fetchLatestTarget(): LatestAnswer {
        // Gitee is the fast domestic channel and the only source most mainland users can reach; GitHub is the
        // **backing source** -- the releases there are the ones this project actually builds, so a Gitee claim is
        // accepted only when GitHub's highest version is at least the one Gitee claims (equal, or ahead of it). A version
        // that exists on Gitee alone is never taken as the answer: the check falls back to GitHub's own version when
        // that one is still newer than this device, and otherwise offers nothing.
        //
        // Both are asked at once: Gitee cannot settle alone any more (its answer needs backing), and GitHub is the
        // fallback for the mirror-lag case. Parallel keeps the page's automatic check at one timeout instead of two --
        // serial would cost 6s + 6s when both are slow. Quota stays safe: an anonymous `api.github.com` allows
        // 60 requests per hour, and the 45-minute throttle keeps this at about 1.3 per hour.
        // GitHub failing (timeout / 403 / unreachable from the mainland) is not an answer about the release: the
        // confirmation then degrades to "trust the mirror", so a mainland user still receives a genuinely new version.
        val picked = fetchBothSources(
            gitee = { fetchReleaseList(GITEE_RELEASE_LIST_API, "gitee") },
            github = { fetchReleaseList(GITHUB_RELEASE_LIST_API, "github") },
            pick = { gitee, github ->
                when {
                    // Neither source answered: nothing is known about the release, so this round is a failure.
                    gitee == null && github == null -> LatestAnswer.Failed
                    // At least one source answered: "no usable target" is an answer, not a failure.
                    else -> resolveLatestTarget(gitee, github, BuildConfig.VERSION_NAME)
                        ?.let { LatestAnswer.Found(it) } ?: LatestAnswer.None
                }
            },
        )
        // No elvis here: pick already maps "neither source answered" to Failed, so the result is never null (the compiler
        // used to warn that the right operand was unreachable, which is a good sign the fallback was never needed).
        return picked
    }

    /** Fetches one source's release list; on failure (timeout / rate limit / non-2xx / unreadable JSON) returns null and leaves it to the other source */
    private fun fetchReleaseList(api: String, source: String): UpdateTarget? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(api).openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("User-Agent", "KOiL-Android")
                // The GitHub API works without Accept, but the version is declared explicitly to avoid a future default change;
                // only GitHub gets it — do not push GitHub's media type onto Gitee
                if (source == "github") setRequestProperty("Accept", "application/vnd.github+json")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                Log.w("KOiL", "release list $source http=$code")
                null
            } else {
                val json = conn.inputStream.bufferedReader().use { it.readText() }
                selectLatestRelease(json)?.also { Log.i("KOiL", "release list $source -> ${it.tag}") }
            }
        } catch (e: Exception) {
            Log.w("KOiL", "release list $source failed: ${e.message}")
            null
        } finally {
            bestEffort { conn?.disconnect() }
        }
    }

    companion object {
        /** Minimum interval between two checks (45 minutes, see [checkIfDue]'s comment) */
        const val INTERVAL_MS = 45L * 60 * 1000

        /** The Gitee list endpoint (not /latest, see [fetchLatestTarget]) */
        const val GITEE_RELEASE_LIST_API =
            "https://gitee.com/api/v5/repos/ZSPOP/KOiL/releases?per_page=20"

        /** The GitHub backup source; anonymous calls have a 60-per-hour quota, far enough under a 45-minute throttle */
        const val GITHUB_RELEASE_LIST_API =
            "https://api.github.com/repos/ZSPOP/KOiL/releases?per_page=20"
        private const val TIMEOUT_MS = 6000
    }
}

/**
 * Fetches both sources in parallel and hands the results to [pick].
 *
 * A top-level function so the "parallel" part itself can be unit-tested: serially, both sources timing out takes 12 seconds (6 each),
 * and the About page's automatic check on entry would just spin. Injecting the two reads as suspend lambdas lets a JVM test
 * simulate latency with delay and assert the total is close to a single source — otherwise nobody would notice a revert to serial.
 * Each source's lambda swallows its own exception and returns null, so one async failure does not drag down the other.
 */
internal suspend fun <A, B, R> fetchBothSources(
    gitee: suspend () -> A?,
    github: suspend () -> B?,
    pick: (A?, B?) -> R,
): R = coroutineScope {
    val g = async(Dispatchers.IO) { gitee() }
    val h = async(Dispatchers.IO) { github() }
    pick(g.await(), h.await())
}

/**
 * Which entry to take when both sources return one: the higher version number, keeping Gitee on a tie (its link works domestically).
 *
 * A pure function because this choice decides "can users still receive a new version when the mirror lags":
 * if Gitee always wins, with Gitee stuck at V9.0.1 and GitHub already at V9.0.2 the red dot never lights;
 * if GitHub always wins, domestic users must download GitHub links and the success rate suffers.
 * So the higher version wins, leaning to Gitee only on a tie.
 */
internal fun pickNewestTarget(gitee: UpdateTarget?, github: UpdateTarget?): UpdateTarget? {
    if (gitee == null) return github?.withAlt(gitee)
    if (github == null) return gitee.withAlt(github)
    val cmp = compareVersionNames(gitee.tag, github.tag)
    if (cmp > 0) return gitee.withAlt(github)
    if (cmp < 0) return github.withAlt(gitee)
    // On a tie prefer the side that can **really give a link**: during the dozen minutes when a mirror has just created the release and the asset is still uploading,
    // Gitee's tag is already visible while apkUrl is empty, and choosing it would make "update now" fail the download outright.
    val chosen = when {
        gitee.apkUrl.isNotBlank() -> gitee
        github.apkUrl.isNotBlank() -> github
        else -> gitee
    }
    return chosen.withAlt(if (chosen === gitee) github else gitee)
}

/**
 * Whether Gitee alone settles the update question: its tag is newer **and** it carries a direct link.
 *
 * "A newer tag" is not the same as "can hand over a package". A mirror creates its Release before the asset lands, and
 * that upload can fail halfway (measured 15 KB/s from an overseas runner), leaving a Release with the tag and no APK.
 * Treating that as the answer made the capsule re-check on every tap, find the same empty link and paint "download failed"
 * without opening a single connection — while GitHub already held the complete asset. A source that cannot hand over a
 * file does not get to answer alone.
 */
internal fun giteeSettles(gitee: UpdateTarget?, currentVersion: String): Boolean =
    gitee != null && gitee.apkUrl.isNotBlank() && isNewerRelease(gitee.tag, currentVersion)

/**
 * The answer when both sources have replied, deciding by **which source is allowed to speak for a version**.
 *
 * The packages this project ships are the ones GitHub builds; Gitee only holds copies. So a Gitee entry that claims an
 * update is accepted once GitHub knows the same version (or a newer one), and a version that exists **only** on Gitee is
 * not an update at all -- that is how a hand-made or benchmark Release stops at the check instead of reaching the user.
 *
 * GitHub is allowed to be absent. `api.github.com` is often unreachable from the mainland and a 403 there says nothing about
 * the release, so a missing GitHub answer degrades to "trust the mirror": a real new version must not be withheld because
 * one source could not be reached. That is deliberately the opposite of the "unbacked claim" branch, where GitHub answered
 * with its highest version and did not know Gitee's.
 *
 * @return the target to show, or null for "nothing found this time" (which keeps whatever is already stored, rather than
 * clearing it -- a cleared target puts the red dot out silently).
 */
internal fun resolveLatestTarget(gitee: UpdateTarget?, github: UpdateTarget?, currentVersion: String): UpdateTarget? {
    val g = gitee ?: return github
    // Gitee cannot settle on its own (not newer, or no link yet): the two entries compete on version, as before.
    if (!giteeSettles(g, currentVersion)) return pickNewestTarget(g, github)
    val h = github ?: return g
    // Backed: same version (a tie prefers Gitee's link, see pickNewestTarget) or GitHub is already ahead of the mirror.
    if (compareVersionNames(g.tag, h.tag) <= 0) return pickNewestTarget(g, h)
    // Unbacked: GitHub answered and its highest is lower than what Gitee claims -- the claim is not this project's release.
    // Offer GitHub's own version when it is still newer than this device, otherwise say nothing.
    return if (isNewerRelease(h.tag, currentVersion)) h else null
}

/**
 * Carries the other source's link as [UpdateTarget.altUrl], but only when it describes the **same tag**:
 * an older release's link mixed in would continue a transfer with another build's bytes, so a differing tag always means "no alternate".
 */
private fun UpdateTarget.withAlt(other: UpdateTarget?): UpdateTarget {
    if (other == null) return this
    if (other.tag != tag) return this
    if (other.apkUrl.isBlank() || other.apkUrl == apkUrl) return this
    return copy(altUrl = other.apkUrl)
}

/**
 * The release JSON parser. Json is a thread-safe immutable configuration, built once and reused;
 * building a new one per parse is pointless overhead (K2: Redundant creation of Json format).
 */
private val releaseJson = Json { ignoreUnknownKeys = true }

/**
 * A release tag this app is willing to read as a version: a V, then one to three dotted numeric segments (V9.0.5, V1.2, V1.2.3.4).
 *
 * Not a cosmetic filter. [compareVersionNames] keeps only the numeric segments, so any tag with a big trailing number
 * ("bench-1797250621") parses to [1797250621] and wins against [1,0,4]: a throwaway Release created while benchmarking
 * the Gitee mirror showed up on a phone as "new version" with a space between every character, and offered a download. Anything that is not a version tag is
 * now ignored at both ends -- the release list and the tag already stored on the device -- so only a tag shaped like
 * a version can ever light the update entry.
 */
private val VERSION_TAG_RE = Regex("^[Vv]\\d+(?:\\.\\d+){1,3}$")

internal fun isVersionTag(tag: String): Boolean = VERSION_TAG_RE.matches(tag.trim())

/**
 * Picks the highest-version entry from a release **list** JSON, returning the tag and the APK direct link.
 *
 * A top-level pure function for unit testing: production only sees "a normal response", while the real failures are re-uploading an old version, prereleases slipping in,
 * and assets holding only source archives. Structural parsing rather than a regex over the whole text — a download link pasted into `body` would be taken
 * as an asset by a regex. GitHub / Gitee agree on the fields used (`tag_name` / `prerelease` /
 * `assets[].name` / `assets[].browser_download_url`), so both sources share it and extra fields are ignored by `ignoreUnknownKeys`.
 */
internal fun selectLatestRelease(json: String): UpdateTarget? {
    val releases = runCatching {
        releaseJson.decodeFromString<List<GiteeRelease>>(json)
    }.getOrNull() ?: return null

    // Skip prereleases, entries without a tag, and tags that are not versions at all: a pre-release should not override the notification for the official version,
    // and a non-version tag (a benchmark or a hand-made Release) must never be offered as an update -- see [VERSION_TAG_RE]
    val best = releases
        .filter { !it.prerelease && it.tagName.isNotBlank() && isVersionTag(it.tagName) }
        .maxWithOrNull { a, b -> compareVersionNames(a.tagName, b.tagName) }
        ?: return null

    // Besides the APK the assets include source archives (V1.x.zip / .tar.gz), so only .apk counts; when no link is found it stays empty,
    // leaving the UI to re-check in place instead of failing the whole check (which would hide "a new version exists" forever)
    // With several .apk files prefer the one starting with KOiL- (this project's artefact naming), so a source or extra package is never picked;
    // the order is decided by the server and "the first one" cannot be relied on
    val apkAssets = best.assets.filter { it.name.endsWith(".apk") || it.url.endsWith(".apk") }
    val apkUrl = (apkAssets.firstOrNull { it.name.startsWith("KOiL-") } ?: apkAssets.firstOrNull())
        ?.url.orEmpty()
    return UpdateTarget(best.tagName, apkUrl)
}

/** Strips the V/v prefix to get a comparable version number ("V1.2.3" → "1.2.3") */
fun normalizeVersion(tag: String): String = tag.trim().trimStart('V', 'v')

/**
 * Semantic version comparison: numeric segments only, ignoring the V/v prefix and a non-numeric suffix (e.g. -beta). >0 means a is newer.
 *
 * Both sides are normalised internally, without relying on the caller: callers often normalise only one side
 * (isNewerRelease receives an already normalised latestTag while currentVersion is the raw VERSION_NAME),
 * and without this second pass the first segment "V" would be silently dropped by toIntOrNull → giving [1,3] instead of [1,1,3],
 * which shows up as "V9.0.4 is not newer than V9.0.3": the red dot never lights, refresh() never stores, and nothing errors or crashes.
 */
fun compareVersionNames(a: String, b: String): Int {
    val pa = normalizeVersion(a).split(".", "-").mapNotNull { it.toIntOrNull() }
    val pb = normalizeVersion(b).split(".", "-").mapNotNull { it.toIntOrNull() }
    for (i in 0 until maxOf(pa.size, pb.size)) {
        val x = pa.getOrElse(i) { 0 }
        val y = pb.getOrElse(i) { 0 }
        if (x != y) return x.compareTo(y)
    }
    return 0
}

/**
 * Whether it is strictly newer than this device's version (regardless of whether the user has read it).
 * The red dot, the home banner and the settings page text must all use this single criterion — multiple copies would diverge,
 * and changing only one later splits into inconsistencies like "banner lit, red dot dark", the hardest kind to debug.
 */
fun isNewerRelease(latestTag: String, currentVersion: String): Boolean =
    latestTag.isNotEmpty() &&
        isVersionTag(latestTag) &&
        compareVersionNames(normalizeVersion(latestTag), currentVersion) > 0

/** Repeat-notification interval for the same version: 7 days */
const val UPDATE_NOTIFY_REMIND_AFTER_MS = 7L * 24 * 60 * 60 * 1000

/**
 * "Should the new-version notification be sent". Not "once per version": the notification gets swiped away and, with the app in the foreground, only sits in the shade
 * without a heads-up, so "sent once" often equals "the user never saw it". Two tiers: a new version sends at once; the same version at most once every 7 days,
 * until it is installed. Opening the notification ([UpdateNotifier.markAcknowledged]) refreshes the timestamp and stops the chasing.
 *
 * @param notifiedTag the tag last notified (empty = never)
 * @param notifiedAt the timestamp of the last notification / tap (0 = never)
 * @param targetTag the new version's tag found this time
 * @param now the current time (via AppClock, for unit tests)
 */
fun shouldNotifyUpdate(
    notifiedTag: String,
    notifiedAt: Long,
    targetTag: String,
    now: Long,
    remindAfterMs: Long = UPDATE_NOTIFY_REMIND_AFTER_MS,
): Boolean {
    if (targetTag.isBlank()) return false
    // Version changed: the new version deserves its own notification
    if (notifiedTag != targetTag) return true
    // Same version: quiet until the interval passes (with the clock turned back now - notifiedAt < 0, which also lands here and sends nothing)
    return now - notifiedAt >= remindAfterMs
}

/**
 * "Should the settings page's red dot light": only whether a new version exists, **unaffected by the banner's ×**.
 *
 * × only collapses that home banner ("I have seen this reminder"), not "I do not want to know about updates";
 * the red dot stays lit until the latest version is installed — afterwards the version is no longer newer than this device and it goes out by itself.
 */
fun shouldBadgeUpdate(latestTag: String, currentVersion: String): Boolean =
    isNewerRelease(latestTag, currentVersion)
