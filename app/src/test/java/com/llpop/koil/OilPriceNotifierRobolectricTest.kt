package com.llpop.koil

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.local.entity.KOiLPriceEntity
import com.llpop.koil.data.oil.OilPriceChangeNotifier
import com.llpop.koil.data.oil.OilPriceNotifier
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.AppClock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/**
 * Integration regression of the notifier (Robolectric: real Room + DataStore + ShadowNotificationManager).
 *
 * Unit tests only watch the decision functions; this watches "the result once the decision is wired into the flow" — whether the de-duplication anchor is really persisted,
 * whether the three notifications' ids override each other, whether a second call pops again. Only integration can verify these.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class OilPriceNotifierRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var settings: AppSettings
    private lateinit var notifier: OilPriceChangeNotifier

    private val province = "GD"
    private val grade = "92"
    /** Fixes "today" at 1998-11-17 (Tuesday) so the date does not drift when tests run across time zones */
    private val today = "1998-11-17"

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())
            .grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        AppClock.setTestClock(
            Clock.fixed(Instant.parse("1998-11-17T02:00:00Z"), ZoneId.of("Asia/Shanghai")),
        )
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settings = AppSettings(context)
        notifier = OilPriceChangeNotifier(settings, db.koilPriceDao())
        // every case starts from the same clean state
        settings.setNotifyEnabled(true)
        settings.setDefaultProvince(province)
        settings.setPriceLastNotifiedDate("")
        settings.setPriceLastWindowReminded("")
        settings.setPriceLastWindowDayReminded("")
        settings.setPriceDbAdjustDates(emptyList())
    }

    @After
    fun tearDown() {
        AppClock.setTestClock(null)
        db.close()
    }

    private fun price(date: String, value: Double, stranded: Boolean = false) = KOiLPriceEntity(
        province = province,
        grade = grade,
        effectiveDate = date,
        price = value,
        source = "test",
        isVerified = true,
        isStranded = stranded,
    )

    private fun notifications() =
        shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications

    @Test
    fun `the first enable only anchors the effective day and pops nothing`() = runBlocking {
        db.koilPriceDao().insertAll(listOf(price("1998-11-10", 8.00)))
        notifier.notifyPriceChanges(context)

        assertEquals("1998-11-10", settings.priceLastNotifiedDate.first())
        assertTrue("the first enable must not disturb the user", notifications().isEmpty())
    }

    @Test
    fun `it pops the adjustment notification only when the price really changed`() = runBlocking {
        db.koilPriceDao().insertAll(
            listOf(price("1998-11-10", 8.00), price("1998-11-17", 8.30)),
        )
        settings.setPriceLastNotifiedDate("1998-11-10")
        notifier.notifyPriceChanges(context)

        val all = notifications()
        assertEquals(1, all.size)
        assertEquals("1998-11-17", settings.priceLastNotifiedDate.first())
    }

    @Test
    fun `a stranded window stored the same day does not misfire an adjustment notification`() = runBlocking {
        // the effective day refreshed to the window day while the price held at 8.00 — that is "stranded", not an adjustment
        db.koilPriceDao().insertAll(
            listOf(price("1998-11-10", 8.00), price("1998-11-17", 8.00, stranded = true)),
        )
        settings.setPriceLastNotifiedDate("1998-11-10")
        notifier.notifyPriceChanges(context)

        assertTrue("a held price must not pop \"adjustment to ¥8.00\"", notifications().isEmpty())
        // the anchor must still move forward, otherwise the next real adjustment would be swallowed as "the same effective day"
        assertEquals("1998-11-17", settings.priceLastNotifiedDate.first())
    }

    @Test
    fun `the reminder on the day before the window day pops only once`() = runBlocking {
        settings.setPriceDbAdjustDates(listOf("1998-11-18"))
        notifier.notifyPriceChanges(context)
        notifier.notifyPriceChanges(context)

        assertEquals(1, notifications().size)
        assertEquals("1998-11-18", settings.priceLastWindowReminded.first())
    }

    @Test
    fun `the reminder on the window day itself pops only once`() = runBlocking {
        settings.setPriceDbAdjustDates(listOf(today))
        notifier.notifyPriceChanges(context)
        notifier.notifyPriceChanges(context)

        assertEquals(1, notifications().size)
        assertEquals(today, settings.priceLastWindowDayReminded.first())
    }

    @Test
    fun `the three notification kinds use mutually distinct ids`() = runBlocking {
        // one day that is both "adjustment" and "window day": both notifications must be there and must not be overridden by one id
        db.koilPriceDao().insertAll(
            listOf(price("1998-11-10", 8.00), price(today, 8.30)),
        )
        settings.setPriceLastNotifiedDate("1998-11-10")
        settings.setPriceDbAdjustDates(listOf(today))
        notifier.notifyPriceChanges(context)

        assertEquals(2, notifications().size)
    }

    @Test
    fun `with push disabled nothing is sent and no anchor is written`() = runBlocking {
        settings.setNotifyEnabled(false)
        db.koilPriceDao().insertAll(listOf(price("1998-11-10", 8.00)))
        settings.setPriceDbAdjustDates(listOf(today))
        notifier.notifyPriceChanges(context)

        assertTrue(notifications().isEmpty())
        assertEquals("", settings.priceLastNotifiedDate.first())
    }

    /** Grants POST_NOTIFICATIONS to the Robolectric application. */
    private fun grantPostNotifications() {
        shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())
            .grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    /** Revokes POST_NOTIFICATIONS: the app-side master switch stays on, the system-side one is off. */
    private fun revokePostNotifications() {
        shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())
            .denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test
    fun `a blocked adjustment keeps the anchor so granting the permission delivers it`() = runBlocking {
        revokePostNotifications()
        db.koilPriceDao().insertAll(
            listOf(price("1998-11-10", 8.00), price("1998-11-17", 8.30)),
        )
        settings.setPriceLastNotifiedDate("1998-11-10")

        notifier.notifyPriceChanges(context)

        assertTrue("nothing may reach the system without the permission", notifications().isEmpty())
        assertEquals(
            "the anchor must not move, or the adjustment is consumed without ever being seen",
            "1998-11-10",
            settings.priceLastNotifiedDate.first(),
        )

        grantPostNotifications()
        notifier.notifyPriceChanges(context)

        assertEquals(1, notifications().size)
        assertEquals("1998-11-17", settings.priceLastNotifiedDate.first())
    }

    @Test
    fun `a blocked window reminder is replayed after the permission is granted`() = runBlocking {
        revokePostNotifications()
        settings.setPriceDbAdjustDates(listOf("1998-11-18"))

        notifier.notifyPriceChanges(context)

        assertTrue(notifications().isEmpty())
        assertEquals("", settings.priceLastWindowReminded.first())

        grantPostNotifications()
        notifier.notifyPriceChanges(context)

        assertEquals(1, notifications().size)
        assertEquals("1998-11-18", settings.priceLastWindowReminded.first())
    }

    @Test
    fun `an unchanged price still re-anchors while the permission is missing`() = runBlocking {
        // No notice is due here, so there is nothing to lose: the anchor must keep advancing, otherwise a stale anchor
        // would make the next real adjustment look like "the same effective day" and swallow it
        revokePostNotifications()
        db.koilPriceDao().insertAll(
            listOf(price("1998-11-10", 8.00), price("1998-11-17", 8.00, stranded = true)),
        )
        settings.setPriceLastNotifiedDate("1998-11-10")

        notifier.notifyPriceChanges(context)

        assertTrue(notifications().isEmpty())
        assertEquals("1998-11-17", settings.priceLastNotifiedDate.first())
    }

    @Test
    fun `the app-wide system switch holds the anchor back even with the permission granted`() = runBlocking {
        // Permission granted, in-app switch on: only the system-wide "notifications" toggle for the app is off.
        // The permission check cannot see this, so the gate is what keeps the anchor in place.
        val nm = context.getSystemService(NotificationManager::class.java)
        shadowOf(nm).setNotificationsEnabled(false)
        db.koilPriceDao().insertAll(
            listOf(price("1998-11-10", 8.00), price("1998-11-17", 8.30)),
        )
        settings.setPriceLastNotifiedDate("1998-11-10")

        notifier.notifyPriceChanges(context)

        assertTrue(notifications().isEmpty())
        assertEquals(
            "a notice the system discards must not consume the anchor",
            "1998-11-10",
            settings.priceLastNotifiedDate.first(),
        )

        shadowOf(nm).setNotificationsEnabled(true)
        notifier.notifyPriceChanges(context)

        assertEquals(1, notifications().size)
        assertEquals("1998-11-17", settings.priceLastNotifiedDate.first())
    }

    @Test
    fun `a silenced channel holds the anchor back even with the permission granted`() = runBlocking {
        // The second switch the gate covers: the channel exists but the user silenced it. The permission is granted
        // and the app-wide toggle is on, so only the importance check can tell that nothing will be shown.
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                OilPriceNotifier.CHANNEL_ID,
                "silenced",
                NotificationManager.IMPORTANCE_NONE,
            ),
        )
        db.koilPriceDao().insertAll(
            listOf(price("1998-11-10", 8.00), price("1998-11-17", 8.30)),
        )
        settings.setPriceLastNotifiedDate("1998-11-10")

        notifier.notifyPriceChanges(context)

        assertTrue(notifications().isEmpty())
        assertEquals("1998-11-10", settings.priceLastNotifiedDate.first())

        // Only the blocked side is asserted here. A channel silenced to NONE cannot be restored by the app: the
        // importance write is ignored once it is NONE, and recreating the channel under the same id keeps the user's
        // deletion record. Recovery is a system-settings action, so the replay half is covered by the permission case
        // above, which leaves through the same gate.
        notifier.notifyPriceChanges(context)

        assertTrue(notifications().isEmpty())
        assertEquals("1998-11-10", settings.priceLastNotifiedDate.first())
    }
}
