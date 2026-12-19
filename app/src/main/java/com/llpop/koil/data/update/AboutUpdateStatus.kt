package com.llpop.koil.data.update

/**
 * The About page's update status.
 *
 * Valid only **within this run** (a cold start returns to [Idle]) — feedback such as "already up to date / check failed"
 * is the verdict of "that one manual check just now" and should not hang around across launches.
 *
 * Different from [RefreshOutcome]: that is the data-layer basis (only Newer/Latest/Failed),
 * while this adds [Idle] for "not checked yet in this run", so the UI shows no status text at all.
 */
sealed interface AboutUpdateStatus {
    /** Not checked yet in this run: the capsule may already be filled by the cold-start silent check's verdict, but no status text shows */
    data object Idle : AboutUpdateStatus

    /** Checked and confirmed up to date */
    data object Latest : AboutUpdateStatus

    /** Checked but the request failed (offline / rate limited / timeout) */
    data object Failed : AboutUpdateStatus

    /** A version newer than this device exists. [apkUrl] may be empty (the mirror window: the asset is still uploading) */
    data class Newer(
        val tag: String,
        val version: String,
        val apkUrl: String,
        /** The same tag's link on the other source: the fallback a download uses when the primary host fails before writing */
        val altUrl: String = "",
    ) : AboutUpdateStatus
}
