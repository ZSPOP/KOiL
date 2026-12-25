package com.llpop.koil

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.oil.OilPriceNotifier
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.data.spend.MonthSpendNotifier
import com.llpop.koil.data.update.UpdateNotifier
import com.llpop.koil.data.update.UpdateTarget
import com.llpop.koil.util.AppClock
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
 * Notification taps must stay apart.
 *
 * A PendingIntent's identity is `requestCode + component + action + data` — **extras do not take part**. All three
 * notifications target MainActivity with no action and no data, so while every `getActivity` call passed
 * `requestCode = 0` they shared one PendingIntent, and `FLAG_UPDATE_CURRENT` made the last posted notification
 * overwrite the others' extras. MainActivity reads exactly those extras to decide the landing page, and the update
 * notification's tag is what marks it as seen — with a shared PendingIntent the monthly-bill tap opened the About page
 * and the new-version notice came back 7 days later as if it had never been opened.
 *
 * This pins the notifications themselves rather than the arguments: the price ids, the monthly report and the update
 * notice are posted for real, and each `contentIntent` must carry only its own extras.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class NotificationIntentIsolationRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var settings: AppSettings

    /** Fixed "now": the monthly report is due, and the previous month is 1998-11 */
    private val fixedNow = "1998-12-16T02:00:00Z"
    private val updateTag = "V9.9.9"

    @Before
    fun setUp() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        context = app
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        AppClock.setTestClock(
            Clock.fixed(Instant.parse(fixedNow), ZoneId.of("Asia/Shanghai")),
        )
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settings = AppSettings(context)
        settings.setNotifyEnabled(true)
        settings.setMonthSpendLastNotified("")
        settings.setNotifyUpdateTag("")
        // The monthly report stays silent without a record in the previous month, by design
        db.KOiLRecordDao().insertAll(
            listOf(
                KOiLRecordEntity(
                    reoilDate = "1998-11-20",
                    mileage = 12000.0,
                    oilAmount = 40.0,
                    payableAmount = 300.0,
                    actualAmount = 288.0,
                    oilPrice = 7.2,
                    oilGrade = "92",
                    province = "GD",
                    source = "entry_page",
                ),
            ),
        )
    }

    @After
    fun tearDown() {
        AppClock.setTestClock(null)
        db.close()
    }

    private fun notifications(): List<Notification> =
        shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications

    private fun savedIntents() = notifications().map { shadowOf(it.contentIntent).savedIntent }

    @Test
    fun `every notification keeps its own extras`() = runBlocking {
        // Two of the three price ids, the monthly report, and the update notice: the exact mix that used to collide
        OilPriceNotifier.notify(context, "price", "adjustment", OilPriceNotifier.NOTIFICATION_ID_WINDOW_DAY)
        assertEquals(1, notifications().size)
        OilPriceNotifier.notify(context, "price", "adjustment")
        assertEquals(2, notifications().size)
        MonthSpendNotifier(settings, db.KOiLRecordDao()).notifyLastMonthSpend(context)
        assertEquals(3, notifications().size)
        assertTrue(
            UpdateNotifier(context, settings).notifyIfNeeded(
                UpdateTarget(tag = updateTag, apkUrl = "https://example.invalid/koil.apk"),
            ),
        )

        val intents = savedIntents()
        assertEquals("the four notifications must coexist", 4, intents.size)

        assertEquals(
            "exactly one pending intent carries the month key",
            1,
            intents.count { it.getStringExtra(MonthSpendNotifier.EXTRA_OPEN_MONTH) != null },
        )
        assertEquals(
            "exactly one pending intent carries the About flag",
            1,
            intents.count { it.getBooleanExtra(UpdateNotifier.EXTRA_OPEN_ABOUT, false) },
        )

        val month = intents.single { it.getStringExtra(MonthSpendNotifier.EXTRA_OPEN_MONTH) != null }
        assertEquals("1998-11", month.getStringExtra(MonthSpendNotifier.EXTRA_OPEN_MONTH))
        assertFalse(month.getBooleanExtra(UpdateNotifier.EXTRA_OPEN_ABOUT, false))
        assertNull(month.getStringExtra(UpdateNotifier.EXTRA_TAG))

        val update = intents.single { it.getBooleanExtra(UpdateNotifier.EXTRA_OPEN_ABOUT, false) }
        assertEquals(updateTag, update.getStringExtra(UpdateNotifier.EXTRA_TAG))
        assertNull(update.getStringExtra(MonthSpendNotifier.EXTRA_OPEN_MONTH))

        // The two price notifications land on the home page: no other extra may leak into them
        val price = intents
            .filter { it.getStringExtra(MonthSpendNotifier.EXTRA_OPEN_MONTH) == null }
            .filter { !it.getBooleanExtra(UpdateNotifier.EXTRA_OPEN_ABOUT, false) }
        assertEquals(2, price.size)
        price.forEach {
            assertNull(it.getStringExtra(UpdateNotifier.EXTRA_TAG))
        }
    }
}
