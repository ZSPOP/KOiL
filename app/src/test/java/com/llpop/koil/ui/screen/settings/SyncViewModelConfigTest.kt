package com.llpop.koil.ui.screen.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.data.sync.SyncConfig
import com.llpop.koil.data.sync.SyncDraftWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression for the persistence path (a set of path items raised in an earlier review).
 *
 * Why the first round was sent back: the basis had been unified in the data layer, but the UI still wrote the "effective value" into storage as if it were "user input" —
 * a fresh install filling in nothing and tapping "save and test" pushed the default address/account/password trio into storage;
 * clearing the password and then tapping "back up now" wrote the default password back, silently undoing the user's opt-out.
 *
 * The assertion direction is deliberately "the raw value of the key", not "reads back equal to the default":
 * the latter still passes once the fallback is changed to write storage, and pins nothing (`syncUrl`'s Flow always reads back non-empty).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class SyncViewModelConfigTest {

    private val settings = AppSettings(ApplicationProvider.getApplicationContext<Context>())

    @Before
    fun clearStore() = runBlocking(Dispatchers.IO) { settings.clearSyncSecretForTest() }

    @Test
    fun `all three defaults are passed down yet nothing lands in storage`() = runBlocking(Dispatchers.IO) {
        // the UI draft's initial value is the effective value (including the default fallback), and passing it through as-is still must not persist
        SyncDraftWriter.persist(
            settings,
            SyncConfig.DEFAULT_URL,
            SyncConfig.DEFAULT_USERNAME,
            SyncConfig.DEFAULT_APP_PASSWORD,
        )
        val (rawUrl, rawUser, rawPwd) = settings.rawSyncConfig()
        // address/account are written as empty strings (meaning = back to default) and the password is not written at all
        assertEquals("", rawUrl)
        assertEquals("", rawUser)
        assertNull("the default password must not be written into storage", rawPwd)
        assertFalse("the default account/password must not count as user-filled", settings.syncPasswordEverSet.first())
    }

    @Test
    fun `on a fresh install the three keys do not exist`() = runBlocking(Dispatchers.IO) {
        val (rawUrl, rawUser, rawPwd) = settings.rawSyncConfig()
        assertNull(rawUrl)
        assertNull(rawUser)
        assertNull(rawPwd)
        // the effective values are still complete: defaults appear only at computation time
        assertEquals(SyncConfig.DEFAULT_URL, settings.syncUrl.first())
        assertEquals(SyncConfig.DEFAULT_USERNAME, SyncConfig.effectiveUsername(settings.syncUsername.first()))
    }

    @Test
    fun `an empty draft after clearing the password does not write the default password back`() = runBlocking(Dispatchers.IO) {
        // simulating "set and then cleared": everSet=true and storage empty
        settings.setSyncPasswordEverSet(true)
        settings.setSyncAppPassword("")

        SyncDraftWriter.persist(settings, null, null, null)   // tapping the button after clearing leaves the draft null
        SyncDraftWriter.persist(settings, null, null, "")     // an empty string likewise must not write

        assertEquals("", settings.syncAppPassword.first())
        assertEquals(
            "",
            SyncConfig.effectivePassword(settings.syncAppPassword.first(), settings.syncPasswordEverSet.first()),
        )
    }

    @Test
    fun `values the user filled in are persisted as usual and recorded as set`() = runBlocking(Dispatchers.IO) {
        SyncDraftWriter.persist(settings, null, null, "my-own-pwd")

        assertEquals("my-own-pwd", settings.syncAppPassword.first())
        assertTrue("a saved password must be recorded as set, or decryption on another device silently falls back to the default", settings.syncPasswordEverSet.first())
    }

    @Test
    fun `a user-supplied address and account are persisted as usual`() = runBlocking(Dispatchers.IO) {
        SyncDraftWriter.persist(settings, "https://dav.example.com/dav/KOiL/", "me@example.com", null)

        assertEquals("https://dav.example.com/dav/KOiL/", settings.syncUrl.first())
        assertEquals("me@example.com", settings.syncUsername.first())
    }

    @Test
    fun `changing the address and account back to the built-in default clears storage instead of bouncing back the old value`() = runBlocking(Dispatchers.IO) {
        // P3-2: fill in custom values first, then change back to the default
        SyncDraftWriter.persist(settings, "https://dav.example.com/dav/KOiL/", "me@example.com", null)
        SyncDraftWriter.persist(settings, SyncConfig.DEFAULT_URL, SyncConfig.DEFAULT_USERNAME, null)

        val (rawUrl, rawUser, _) = settings.rawSyncConfig()
        assertEquals("", rawUrl)
        assertEquals("", rawUser)
        // the read still shows the default, but that comes from the fallback computation, not from what storage holds
        assertEquals(SyncConfig.DEFAULT_URL, settings.syncUrl.first())
    }

    @Test
    fun `an existing user of an old version with a password but no marker reads as already set`() = runBlocking(Dispatchers.IO) {
        // P2-6 upgrade path: the old version has no everSet key but holds a non-empty password
        settings.setSyncAppPassword("legacy-pwd")
        settings.setSyncPasswordEncrypted(false)

        assertTrue(
            "a non-empty password always means the user set it, so it must not fall back to the default password",
            settings.syncPasswordEverSet.first(),
        )
        assertEquals("legacy-pwd", settings.syncAppPassword.first())
    }

    @Test
    fun `empty storage with no marker still counts as never set`() = runBlocking(Dispatchers.IO) {
        // fresh install: the built-in default password may be used as the fallback, which is the premise of "flip the switch and it connects"
        assertFalse(settings.syncPasswordEverSet.first())
        assertEquals(
            SyncConfig.DEFAULT_APP_PASSWORD,
            SyncConfig.effectivePassword("", settings.syncPasswordEverSet.first()),
        )
    }

    @Test
    fun `saving an empty password really clears the stored one`() = runBlocking(Dispatchers.IO) {
        // "clear then save" must wipe it: an empty submitted draft used to be skipped as "nothing entered this round",
        // so the old password stayed in storage while the box looked cleared
        settings.setSyncAppPassword("pwd-1")
        settings.setSyncPasswordEncrypted(false)
        settings.setSyncPasswordEverSet(true)

        SyncDraftWriter.persist(settings, null, null, "")

        assertEquals("", settings.syncAppPassword.first())
        assertTrue("the cleared state must be remembered, or the built-in default comes straight back as the effective password", settings.syncPasswordEverSet.first())
        assertEquals(
            "",
            SyncConfig.effectivePassword(settings.syncAppPassword.first(), settings.syncPasswordEverSet.first()),
        )
    }

    @Test
    fun `saving an empty account keeps it empty instead of falling back to the built-in one`() = runBlocking(Dispatchers.IO) {
        settings.setSyncUsername("me@example.com")
        settings.setSyncUsernameEverSet(true)

        SyncDraftWriter.persist(settings, null, "", null)

        assertEquals("", settings.syncUsername.first())
        assertEquals(
            "",
            SyncConfig.effectiveUsername(settings.syncUsername.first(), settings.syncUsernameEverSet.first()),
        )
    }

    @Test
    fun `filling the same built-in password back in after clearing must really persist`() = runBlocking(Dispatchers.IO) {
        // symptom: tap clear → re-enter the password (the built-in one) → tap save and test → reported as a wrong account or password;
        // then tapping the account field again (blur auto-save, a path without the built-in value guard) works.
        // The root cause is here: clearing has set everSet to true, so the effective password basis becomes "empty" with no default fallback,
        // while the persistence guard silently drops input "equal to the built-in default" — the two together swallow the password the user typed.
        settings.setSyncAppPassword("")
        settings.setSyncPasswordEncrypted(false)
        settings.setSyncPasswordEverSet(true)
        // after clearing there really is no usable effective password
        assertEquals("", SyncConfig.effectivePassword("", settings.syncPasswordEverSet.first()))

        SyncDraftWriter.persist(settings, null, null, SyncConfig.DEFAULT_APP_PASSWORD)

        val rawPwd = settings.rawSyncConfig().third
        assertNotNull("after having been set, filling the same password back in must persist, or auth runs on an empty password", rawPwd)
        assertTrue("the persisted content must not be blank", rawPwd.orEmpty().isNotBlank())
        // after persisting, the effective password is exactly what the user filled in
        assertEquals(
            SyncConfig.DEFAULT_APP_PASSWORD,
            SyncConfig.effectivePassword(settings.syncAppPassword.first(), settings.syncPasswordEverSet.first()),
        )
    }
}
