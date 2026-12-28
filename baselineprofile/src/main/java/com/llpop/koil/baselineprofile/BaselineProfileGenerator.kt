package com.llpop.koil.baselineprofile

import android.os.ParcelFileDescriptor
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * KOiL's hot-path recording: cold start -> home -> three horizontal pages -> list scrolling.
 *
 * Only paths taken on every launch are covered; low-frequency pages such as settings and about are not:
 * the profile records method-level hot spots, and low-frequency pages would only dilute the weight of the startup part.
 *
 * Usage:
 *   with a device attached (`adb devices` shows it): ./gradlew :baselineprofile:collectNonMinifiedReleaseBaselineProfile
 *   with no device: use .github/workflows/baseline-profile.yml, where CI starts an API 33 emulator, records and uploads the artefact
 * Output lands in app/src/release/generated/baselineProfiles/ and the plugin merges it into the release package.
 *
 * Re-record after changing the startup path or the home/overview composition, or the profile drifts from the code.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() {
        rule.collect(packageName = PACKAGE) {
            // The recording environment is a fresh install, so the first launch necessarily shows a permission request, and the dialog stealing the foreground
            // breaks the first-screen root matching. Runtime permissions are granted first so the recording starts from a "long-term user" state.
            grantRuntimePermissions()

            pressHome()
            startActivityAndWait()
            // Waits for the real KOiL window instead of a leftover system launcher window.
            // Cold start takes over a dozen seconds on a software-rendered emulator (first frame measured at +11s233ms), so 5s would misread as a timeout;
            // depth is not limited so a window partly covered by a system overlay can still match.
            check(device.wait(Until.hasObject(By.pkg(PACKAGE)), 20_000)) {
                "KOiL first screen did not appear within 20s: startup crash, package mismatch or the app is not installed"
            }
            device.waitForIdle(FOREGROUND_IDLE_MS)

            // Three horizontal pages on the home screen: record the other two pages too
            repeat(2) {
                device.swipe(
                    device.displayWidth * 4 / 5, device.displayHeight / 2,
                    device.displayWidth / 5, device.displayHeight / 2,
                    12,
                )
                device.waitForIdle(FOREGROUND_IDLE_MS)
            }

            // Overview list scrolling: card expansion, derived computation and the glass surface all live in this stretch
            repeat(3) {
                device.swipe(
                    device.displayWidth / 2, device.displayHeight * 3 / 4,
                    device.displayWidth / 2, device.displayHeight / 4,
                    12,
                )
                device.waitForIdle(FOREGROUND_IDLE_MS)
            }
        }
    }

    /**
     * Grant runtime permissions under the shell identity.
     *
     * The target package is already installed by the benchmark rule when collect starts, so executing inside the lambda takes effect immediately.
     * Only the two runtime permissions in the KOiL manifest are handled; the rest (INTERNET and so on) are granted at install time.
     */
    private fun grantRuntimePermissions() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        RUNTIME_PERMISSIONS.forEach { permission ->
            // Read the command output before closing, so the buffer does not keep leftovers. Bound to a local rather than read
            // into thin air: the body returns Unit either way, and this states "the output is consumed" without the compiler
            // reading it as a dropped value.
            automation.executeShellCommand("pm grant $PACKAGE $permission").use { pfd ->
                ParcelFileDescriptor.AutoCloseInputStream(pfd).use { stream ->
                    val drained = stream.readBytes()
                }
            }
        }
    }

    private companion object {
        const val PACKAGE = "com.llpop.koil"
        // Idle wait ceiling: continuous animations and frame callbacks in Compose on an emulator easily make the default 10s sit on the boundary
        const val FOREGROUND_IDLE_MS = 10_000L
        // The two runtime permissions the startup path asks for; without granting them the first-launch dialog steals the
        // foreground and the first-screen match fails. The camera permission the capture assist added is deliberately left
        // out: this recording never opens the capture dialog, and a journey that does should handle the request on screen
        // rather than start from a pre-granted state.
        val RUNTIME_PERMISSIONS = listOf(
            "android.permission.ACCESS_COARSE_LOCATION",
            "android.permission.POST_NOTIFICATIONS",
        )
    }
}
