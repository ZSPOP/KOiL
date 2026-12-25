package com.llpop.koil

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.data.update.UpdateChecker
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The two no-network exits of [UpdateChecker] (audit item A3).
 *
 * The pure helpers of this file (version comparison, release parsing, source picking) already have their own tests; what
 * was untested is the class itself, i.e. the two paths that decide *whether a request happens at all*:
 * - [UpdateChecker.checkIfDue] must return immediately inside the 45-minute window. A regression there turns every cold
 *   start into an anonymous Gitee request, and the failure mode is a quota rejection, not a compile error;
 * - [UpdateChecker.storedNewerTarget] must never surface a tag that is not newer than this build. A regression there makes
 *   the app announce the version it is already running.
 *
 * Both are asserted on the return value only: a "recently checked" case that did hit the network would still have to
 * finish, so the network is unreachable in this environment and any request would surface as an exception rather than a
 * silent pass.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class UpdateCheckerGateTest {

    private val settings = AppSettings(ApplicationProvider.getApplicationContext<Context>())
    private val checker = UpdateChecker(settings)

    @Test
    fun `a check performed just now is throttled and returns null`() = runBlocking {
        settings.setUpdateLastCheckAt(System.currentTimeMillis())
        assertNull(checker.checkIfDue())
    }

    @Test
    fun `a stored tag that is not newer than this seed build is not surfaced`() = runBlocking {
        // The untagged seed is 0.0.0, so there is no lower semantic release. Ordering against older
        // numbered releases is covered by UpdateVersionTest; this keeps the gate's false path covered.
        settings.setUpdateTarget("V0.0.0", "https://example.invalid/koil.apk")
        assertNull(checker.storedNewerTarget())
    }

    @Test
    fun `a stored tag equal to this build is not surfaced`() = runBlocking {
        // The exact tag this build carries: without the "strictly newer" rule the About entry would point at itself
        settings.setUpdateTarget("V${BuildConfig.VERSION_NAME}", "https://example.invalid/koil.apk")
        assertNull(checker.storedNewerTarget())
    }

    @Test
    fun `a stored tag newer than this build is surfaced without any request`() = runBlocking {
        settings.setUpdateTarget("V99.0.0", "https://example.invalid/koil.apk")
        assertEquals("V99.0.0", checker.storedNewerTarget()?.tag)
    }

    @Test
    fun `a stored non-version tag is ignored`() = runBlocking {
        // A branch or date tag must not reach the update UI: it is not comparable to the installed version
        settings.setUpdateTarget("nightly", "https://example.invalid/koil.apk")
        assertNull(checker.storedNewerTarget())
    }
}
