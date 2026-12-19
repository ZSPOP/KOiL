package com.llpop.koil

import com.llpop.koil.data.update.AboutCapsuleState.Downloading
import com.llpop.koil.data.update.AboutCapsuleState.Failed
import com.llpop.koil.data.update.AboutCapsuleState.Hidden
import com.llpop.koil.data.update.AboutCapsuleState.Install
import com.llpop.koil.data.update.AboutCapsuleState.Newer
import com.llpop.koil.data.update.AboutUpdateStatus
import com.llpop.koil.data.update.UpdateDownloadState
import com.llpop.koil.data.update.UpdateFailure
import com.llpop.koil.data.update.resolveCapsuleState
import com.llpop.koil.data.update.showsReadySlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deriving the about-page capsule's form.
 *
 * This decision dictates "what a tap does": one cell wrong means "it is already downloaded but downloads 6.7MB again",
 * or "the package was already cleared by the system yet it still says install the latest version". All six forms are pinned cell by cell.
 */
class AboutCapsuleStateTest {

    private fun newer(tag: String = "V1.1.18") =
        AboutUpdateStatus.Newer(tag = tag, version = "1.1.18", apkUrl = "https://example/a.apk")

    @Test
    fun `no newer version and not in a failed state — the whole block is hidden`() {
        assertEquals(Hidden, resolveCapsuleState(AboutUpdateStatus.Idle, UpdateDownloadState.Idle, null))
        assertEquals(Hidden, resolveCapsuleState(AboutUpdateStatus.Latest, UpdateDownloadState.Idle, null))
        assertEquals(Hidden, resolveCapsuleState(AboutUpdateStatus.Failed, UpdateDownloadState.Idle, null))
    }

    @Test
    fun `newer version not downloaded — shows a newer version available`() {
        assertEquals(Newer, resolveCapsuleState(newer(), UpdateDownloadState.Idle, null))
    }

    @Test
    fun `downloading — still shown as newer available, the form is Downloading (tap cancels)`() {
        assertEquals(
            Downloading,
            resolveCapsuleState(newer(), UpdateDownloadState.Downloading(received = 1024, total = 0), null),
        )
        // the same with a total size known
        assertEquals(
            Downloading,
            resolveCapsuleState(newer(), UpdateDownloadState.Downloading(received = 50, total = 100), null),
        )
    }

    @Test
    fun `paused — still the Downloading form, the fill stays where it stopped and a tap resumes`() {
        // Paused is a separate state only so the copy can say "paused"; the capsule's form and tap target stay the downloading ones,
        // otherwise the block would collapse to "new version available" and a resume would restart the transfer from 0.
        assertEquals(
            Downloading,
            resolveCapsuleState(newer(), UpdateDownloadState.Paused(received = 50, total = 100), null),
        )
        assertEquals(
            Downloading,
            resolveCapsuleState(newer(), UpdateDownloadState.Paused(received = 1024, total = 0), null),
        )
    }

    @Test
    fun `package on disk with a matching tag — install latest`() {
        assertEquals(Install, resolveCapsuleState(newer(), UpdateDownloadState.Idle, "V1.1.18"))
        assertEquals(Install, resolveCapsuleState(newer(), UpdateDownloadState.Ready("V1.1.18"), "V1.1.18"))
    }

    @Test
    fun `package cleared by the system — falls back to newer available`() {
        // readyTag has a value but the file is gone: the readyTag passed down by the caller is null
        assertEquals(Newer, resolveCapsuleState(newer(), UpdateDownloadState.Idle, null))
    }

    @Test
    fun `an even newer version appeared — the old package does not match the new tag, falls back to newer available`() {
        assertEquals(Newer, resolveCapsuleState(newer("V1.1.19"), UpdateDownloadState.Ready("V1.1.18"), "V1.1.18"))
    }

    @Test
    fun `download failed — shows download failed`() {
        assertEquals(
            Failed,
            resolveCapsuleState(
                newer(),
                UpdateDownloadState.Failed(UpdateFailure.DOWNLOAD, "timeout"),
                null,
            ),
        )
    }

    @Test
    fun `failed but the package is on disk — shows install latest, must not report download failed`() {
        // the installer was raised automatically after the download and the user backed out without installing: state stays failed, but the package on disk is good.
        // Reporting "download failed" would make the user think 6.7MB must be downloaded again, when a tap actually goes straight into the installer.
        assertEquals(
            Install,
            resolveCapsuleState(
                newer(),
                UpdateDownloadState.Failed(UpdateFailure.LAUNCH, "installer"),
                "V1.1.18",
            ),
        )
    }

    @Test
    fun `the re-check still gets no direct link — the version exists but the capsule enters the failed state and must not be hidden`() {
        assertEquals(Failed, resolveCapsuleState(newer(), UpdateDownloadState.Idle, null, extraFailed = true))
        // an extreme case: the frame before the state returns must not hide it either (otherwise the button flickers in and out)
        assertEquals(Failed, resolveCapsuleState(AboutUpdateStatus.Idle, UpdateDownloadState.Idle, null, true))
    }

    @Test
    fun `failure outranks downloading — two independent state updates, not propped up by an exclusion assumption`() {
        assertEquals(
            Failed,
            resolveCapsuleState(
                newer(),
                UpdateDownloadState.Downloading(received = 10, total = 100),
                null,
                extraFailed = true,
            ),
        )
    }

    @Test
    fun `the old package is on disk while a new one downloads — still shows downloading, install must not be written early`() {
        assertEquals(
            Downloading,
            resolveCapsuleState(newer("V1.1.19"), UpdateDownloadState.Downloading(1, 100), "V1.1.18"),
        )
    }


    @Test
    fun `under one state readyTag decides Newer vs Install — a single decision differing by one parameter`() {
        // this replaces the former tautological assertions like "the same input gives the same form" (f(x) == f(x) can never go red).
        // Now the two calls differ only in readyTag, so the forms must differ, and breaking either branch fails.
        val status = newer("V1.1.18")
        assertEquals(Newer, resolveCapsuleState(status, UpdateDownloadState.Idle, null))
        assertEquals(Install, resolveCapsuleState(status, UpdateDownloadState.Idle, "V1.1.18"))
    }

    // ---- Display condition of the status row "install package ready" ----

    @Test
    fun `the ready text appears only when the current newer version shares the on-disk package's tag`() {
        assertTrue(showsReadySlot("V1.1.18", "V1.1.18"))
    }

    @Test
    fun `an old package left on disk does not write ready — the capsule says newer available`() {
        assertFalse(showsReadySlot("V1.1.19", "V1.1.18"))
    }

    @Test
    fun `a timing difference between the two lines is not a mismatch — while either side has not arrived it is false and recomputed later`() {
        // cold start: Ready arrives first, the on-entry check has not returned yet
        assertFalse(showsReadySlot(null, "V1.1.18"))
        // the on-entry check has returned but there is no package on disk yet
        assertFalse(showsReadySlot("V1.1.18", null))
    }
}
