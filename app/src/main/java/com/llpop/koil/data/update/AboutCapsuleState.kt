package com.llpop.koil.data.update

/**
 * The About page capsule button's five states (covering six trigger paths: `Newer` alone covers "not downloaded / file deleted / a newer build appeared").
 *
 * Extracted into a pure enum rather than left in the composable because this `when` decides "what one tap does":
 * one wrong cell means "redownload 6.7MB although it is already downloaded" or "the file is gone yet it still says install the latest".
 * Only here can unit tests pin every cell.
 */
enum class AboutCapsuleState {
    /** No version newer than this device: the whole block is hidden */
    Hidden,

    /** A newer version exists, not downloaded yet: a tap starts the download */
    Newer,

    /** A newer version exists, downloading: the label reads "cancel download" plus a percentage, and a tap cancels (the server has no Range support, so cancelling means redownloading) */
    Downloading,

    /** A newer version exists, the file has landed and the tag matches: a tap launches the installer */
    Install,

    /** Download / re-check failed: a tap retries */
    Failed,
}

/**
 * Derives the capsule state from "the check verdict + the download state + the landed file".
 *
 * The order of the checks matters: (1) **failure first, but yield to install when "the file is still there"** — a failure is not only a download error;
 * "downloaded but not installed" (returned from the installer without tapping, or blocked by unknown sources) also lands here; then `readyTag` still equals
 * the current tag and the file is intact, so "install the latest" should show rather than "download failed", or users think they must redownload 6.6MB;
 * (2) `extraFailed` outranks everything — it is a download-side failure where "the direct link is not ready yet and a re-check still cannot get it", independent of
 * whether the file exists; it is theoretically exclusive with `Downloading`, but the caller performs two independent state updates, so exclusivity cannot be relied on;
 * (3) then downloading; (4) then whether the file is really usable — only `readyTag` equal to the current tag, **not** whether state is
 * `Ready`: after a process restart state is Idle while the file is still there, and "install the latest" should still show.
 *
 * @param readyTag the tag of the landed file (a snapshot of `ApkUpdater.readyTag`), possibly null
 * @param extraFailed a download-side failure such as "the direct link is not ready → re-check in place → still unavailable"
 */
fun resolveCapsuleState(
    status: AboutUpdateStatus,
    downloadState: UpdateDownloadState,
    readyTag: String?,
    extraFailed: Boolean = false,
): AboutCapsuleState {
    val newer = status as? AboutUpdateStatus.Newer
    // No newer version and not in a failure state → the whole block is hidden (the failure state must show "download failed" and must not hide)
    if (newer == null && !extraFailed) return AboutCapsuleState.Hidden

    if (extraFailed) return AboutCapsuleState.Failed
    // The failure state must first yield to "the file is actually still there": a user tapped install and it did not install (returned from the installer, or a first
    // install blocked by unknown sources) and stays in this failure state; the file on disk is intact, so
    // reporting "download failed" again tells the user to redownload 6.7MB when a tap would actually open the installer.
    if (downloadState is UpdateDownloadState.Failed) {
        if (newer != null && readyTag == newer.tag) return AboutCapsuleState.Install
        return AboutCapsuleState.Failed
    }
    // A paused download is still "the capsule owns the progress": it keeps its fill and its tap means resume, so it belongs to the same cell
    if (downloadState is UpdateDownloadState.Downloading || downloadState is UpdateDownloadState.Paused) {
        return AboutCapsuleState.Downloading
    }

    // readyTag not matching the current tag = the file was cleared by the system, or an even newer version appeared → back to "a newer version is available"
    if (newer != null && readyTag == newer.tag) return AboutCapsuleState.Install
    return AboutCapsuleState.Newer
}

/**
 * Whether the status line's "installer ready · x MB" should show.
 *
 * The condition is "the current newer version == that file on disk": `readyTag != null` alone is not enough — the previous version's file may be
 * sitting on disk while the UI already reports a newer version, and saying "installer ready" then suggests it can be installed directly.
 *
 * A pure function for unit testing: it shares its source with [resolveCapsuleState]'s 4th check, and two copies would produce
 * "the capsule says there is a file, the status line says there is none".
 */
fun showsReadySlot(newerTag: String?, readyTag: String?): Boolean =
    newerTag != null && readyTag != null && newerTag == readyTag
