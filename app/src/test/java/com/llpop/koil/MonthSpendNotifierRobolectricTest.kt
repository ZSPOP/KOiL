package com.llpop.koil

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.local.AppDatabase
import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.data.spend.MonthSpendNotifier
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
 * The month marker is the one place where "not delivered" and "nothing to deliver" must not be conflated: a month with
 * records that the system blocked has to stay pending, a month with no records has to be consumed silently.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class MonthSpendNotifierRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var settings: AppSettings
    private lateinit var notifier: MonthSpendNotifier

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        grantPostNotifications()
        // 1998-12-01 09:00 local: the report for November is due (the 1st at 08:00 has passed)
        AppClock.setTestClock(
            Clock.fixed(Instant.parse("1998-12-01T01:00:00Z"), ZoneId.of("Asia/Shanghai")),
        )
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settings = AppSettings(context)
        notifier = MonthSpendNotifier(settings, db.KOiLRecordDao())
        settings.setNotifyEnabled(true)
        settings.setMonthSpendLastNotified("")
    }

    @After
    fun tearDown() {
        AppClock.setTestClock(null)
        db.close()
    }

    private fun grantPostNotifications() =
        shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())
            .grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun revokePostNotifications() =
        shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())
            .denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun notifications() =
        shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications

    private suspend fun insertNovemberRecord() {
        db.KOiLRecordDao().insert(
            KOiLRecordEntity(
                reoilDate = "1998-11-15",
                mileage = 1000.0,
                oilAmount = 40.0,
                payableAmount = 300.0,
                actualAmount = 300.0,
                oilPrice = 7.5,
                oilGrade = "92",
                province = "GD",
                source = "entry_page",
                isFullTank = true,
            ),
        )
    }

    @Test
    fun `a blocked report keeps the month pending so granting the permission delivers it`() = runBlocking {
        revokePostNotifications()
        insertNovemberRecord()

        notifier.notifyLastMonthSpend(context)

        assertTrue("nothing may reach the system without the permission", notifications().isEmpty())
        assertEquals(
            "the month must stay unmarked, or the report is lost until the following month",
            "",
            settings.monthSpendLastNotified.first(),
        )

        grantPostNotifications()
        notifier.notifyLastMonthSpend(context)

        assertEquals(1, notifications().size)
        assertEquals("1998-11", settings.monthSpendLastNotified.first())
    }

    @Test
    fun `a month with no records is consumed without posting`() = runBlocking {
        grantPostNotifications()

        notifier.notifyLastMonthSpend(context)

        assertTrue("an empty month must not disturb the user", notifications().isEmpty())
        assertEquals(
            "the marker is written anyway, so a later back-entry does not dig the month up",
            "1998-11",
            settings.monthSpendLastNotified.first(),
        )
    }
}
