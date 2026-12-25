package com.llpop.koil

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.data.sync.SyncConfig
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The storage-side pin for "defaults are never persisted" (the acceptance basis of PR 1).
 *
 * The assertion must be written as "after writing an empty input, the key in storage is still empty" —
 * written as "reads back as the default", anyone changing the fallback to write storage would still pass, pinning nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class SyncConfigStorageTest {

    private val settings = AppSettings(ApplicationProvider.getApplicationContext<Context>())

    @Test
    fun `after writing an empty account the store is still empty — the default is not persisted`() = runBlocking {
        settings.setSyncUsername("")
        assertEquals("", settings.syncUsername.first())
        // the effective value has a default, but that is computed, not stored
        assertEquals(SyncConfig.DEFAULT_USERNAME, SyncConfig.effectiveUsername(settings.syncUsername.first()))
    }

    @Test
    fun `after writing an empty password the store is still empty`() = runBlocking {
        settings.setSyncAppPassword("")
        assertEquals("", settings.syncAppPassword.first())
    }

    @Test
    fun `after clearing the password the effective password is empty, not the default`() = runBlocking {
        settings.setSyncPasswordEverSet(true)
        settings.setSyncAppPassword("")
        val effective = SyncConfig.effectivePassword(
            settings.syncAppPassword.first(),
            settings.syncPasswordEverSet.first(),
        )
        assertEquals("", effective)
    }

    @Test
    fun `only when never set does the effective password fall back to the default`() = runBlocking {
        settings.setSyncPasswordEverSet(false)
        settings.setSyncAppPassword("")
        val effective = SyncConfig.effectivePassword(
            settings.syncAppPassword.first(),
            settings.syncPasswordEverSet.first(),
        )
        assertEquals(SyncConfig.DEFAULT_APP_PASSWORD, effective)
    }
}
