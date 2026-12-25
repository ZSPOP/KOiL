package com.llpop.koil.di

import com.llpop.koil.data.update.ApkUpdater
import com.llpop.koil.data.sync.CloudSyncManager
import com.llpop.koil.data.sync.WebDavClient
import com.llpop.koil.ui.MainViewModel
import com.llpop.koil.ui.screen.add.AddViewModel
import com.llpop.koil.ui.screen.records.RecordsViewModel
import com.llpop.koil.ui.screen.settings.PriceAdjustRecordViewModel
import com.llpop.koil.ui.screen.settings.SettingsViewModel
import com.llpop.koil.ui.screen.settings.SyncViewModel
import com.llpop.koil.util.bestEffort
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Resolvability regression for the Koin container (guard against crashes on launch and page switches).
 *
 * Background: `singleOf(::WebDavClient)` makes Koin resolve the constructor parameter `HttpClientEngine?` from the container —
 * even though that parameter has a default, constructor injection does not use it, and the project never registers that type.
 * The result is that the whole chain SyncViewModel → CloudSyncManager → WebDavClient fails at the **first use** after the container is built:
 * tapping "Settings" crashes; and because the bottom Pager sets beyondViewportPageCount = 1, tapping "Data" pre-composes the adjacent
 * settings page, so "Data" crashes too — one root cause, two pages, and neither the compiler nor pure logic tests can see it.
 *
 * "Every ViewModel and key singleton in the container is obtainable" is frozen into cases here:
 * any missing registration on the dependency chain fails in CI, instead of crashing when the user taps a page.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = com.llpop.koil.KOiLApplication::class)
class AppModuleGraphTest {

    private val koin get() = GlobalContext.get()

    /** GlobalContext is static: it must be stopped after each case, or the next case's Application.onCreate calls startKoin again */
    @After
    fun tearDown() {
        bestEffort { stopKoin() }
    }

    @Test
    fun `the container can create the key singletons`() {
        // WebDavClient's engine parameter exists only so tests can inject a MockEngine; production must go through the no-arg constructor.
        // If anyone changes it back to singleOf(::WebDavClient), this throws NoDefinitionFoundException first.
        //
        // No `is X` assertion here: get<X>() already returns X, so the assertion is always true (K2 reports
        // "Check for instance is always 'true'"), and "failing to obtain it throws" is itself the assertion.
        koin.get<WebDavClient>()
        koin.get<CloudSyncManager>()
        // ApkUpdater is lazy: the first use happens the moment the user taps the update banner.
        // A missing registration = a crash on tapping update, by which time CI is long green — so it must be obtained explicitly here.
        koin.get<ApkUpdater>()
    }

    @Test
    fun `the container can create every ViewModel`() {
        // Obtain each explicitly: the same resolution path as koinViewModel(), so one missing link in the dependency chain throws.
        // As above, get<X>() already fixes the type, so adding `is ViewModel` is an always-true check.
        koin.get<MainViewModel>()
        koin.get<AddViewModel>()
        koin.get<RecordsViewModel>()
        koin.get<SettingsViewModel>()
        koin.get<PriceAdjustRecordViewModel>()
        koin.get<SyncViewModel>()
    }
}
