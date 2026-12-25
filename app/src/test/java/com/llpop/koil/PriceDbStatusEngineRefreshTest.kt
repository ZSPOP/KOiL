package com.llpop.koil

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.oil.OilPriceDbSyncer
import com.llpop.koil.data.oil.OilPriceNetwork
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.ui.screen.settings.ExportNotice
import com.llpop.koil.ui.screen.settings.PriceDbStatusEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression for "the settings page's last-checked time freezes while the page stays open".
 *
 * The engine used to reload only when the price table's row count changed. The ordinary outcome of a check is "nothing
 * changed today", which writes no rows at all -- so the receipt (last-check timestamp / last outcome / last window
 * checked) moved on while the snapshot did not, and the page kept showing the previous check's time until the user left
 * it and came back. The home page reads the sync log straight from DataStore, so the two screens visibly disagreed.
 *
 * The assertions below change a receipt and change no row, then wait for the snapshot to follow. They fail on the old
 * code by timing out, which is the honest shape of this bug: nothing throws, the number is just stale.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class PriceDbStatusEngineRefreshTest {

    private lateinit var db: AppDatabase
    private lateinit var settings: AppSettings
    private lateinit var scope: CoroutineScope
    private lateinit var engine: PriceDbStatusEngine

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settings = AppSettings(context)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        engine = PriceDbStatusEngine(
            priceDao = db.koilPriceDao(),
            syncer = OilPriceDbSyncer(db, db.koilPriceDao(), settings, OilPriceNetwork()),
            settings = settings,
            context = ApplicationProvider.getApplicationContext<Application>(),
            scope = scope,
            notice = MutableStateFlow(ExportNotice()),
        )
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    /** Waits for the first snapshot, so a later assertion cannot pass on the initial (empty) state by accident. */
    private suspend fun awaitFirstSnapshot() {
        withTimeout(SNAPSHOT_TIMEOUT_MS) { engine.status.first { it.lightLoaded && it.statsLoaded } }
    }

    @Test
    fun `a receipt change with no new rows still refreshes the snapshot`() = runBlocking {
        awaitFirstSnapshot()
        // Any stamp other than the one already showing: DataStore may carry a value over from another test in this JVM.
        val stamp = if (engine.status.value.lastCheckedAt == 1_766_000_000_001L) 1_766_000_000_000L else 1_766_000_000_001L

        // The check writes the receipt and nothing else: no rows, so observeCount() stays silent.
        settings.setPriceDbLastCheckAt(stamp)

        val refreshed = withTimeout(SNAPSHOT_TIMEOUT_MS) {
            engine.status.first { it.lastCheckedAt == stamp }
        }
        assertEquals(stamp, refreshed.lastCheckedAt)
    }

    /** The last-outcome row and the version badge ride on the same receipt and must follow it for the same reason. */
    @Test
    fun `the last window checked also refreshes the snapshot`() = runBlocking {
        awaitFirstSnapshot()
        val window = if (engine.status.value.versionDate == "1998-12-10") "1998-12-17" else "1998-12-10"

        settings.setPriceDbLastWindowChecked(window)

        val refreshed = withTimeout(SNAPSHOT_TIMEOUT_MS) {
            engine.status.first { it.versionDate == window }
        }
        assertEquals(window, refreshed.versionDate)
    }

    private companion object {
        /** Generous: the heavy stage runs SQL aggregates, and Robolectric's scheduler is not a real device. */
        const val SNAPSHOT_TIMEOUT_MS = 20_000L
    }
}
