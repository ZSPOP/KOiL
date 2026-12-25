package com.llpop.koil

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.llpop.koil.data.update.UpdateChannelIssue
import com.llpop.koil.data.update.UpdateNotifier
import com.llpop.koil.data.update.isUpdateChannelDisabled
import com.llpop.koil.data.update.updateChannelIssue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Why changing the channel importance to HIGH requires a new ID.
 *
 * It was once assumed that "delete the channel of the same name and recreate it as HIGH" changes the importance — measured: it does not.
 * Recreating with the same name inherits the old settings, the importance stays DEFAULT, and DEFAULT never pops a heads-up.
 * These two cases pin the system's real behaviour so nobody changes the channel ID back to `app_update`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UpdateChannelMigrationTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val nm: NotificationManager
        get() = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun createChannel(importance: Int) {
        nm.createNotificationChannel(
            NotificationChannel(UpdateNotifier.CHANNEL_ID, "\u5E94\u7528\u66F4\u65B0", importance)
        )
    }

    @Test
    fun `delete the same-named channel and recreate as HIGH — the importance is still the old one`() {
        // This case records the **system's real behaviour** and is why this migration has to change the ID:
        // the old version created app_update as DEFAULT, and even after delete + recreate with the same id as HIGH,
        // the system keeps the old settings and the importance stays DEFAULT — that is, "delete the same name and recreate" simply does not work.
        createChannel(NotificationManager.IMPORTANCE_DEFAULT)
        assertEquals(
            NotificationManager.IMPORTANCE_DEFAULT,
            nm.getNotificationChannel(UpdateNotifier.CHANNEL_ID)!!.importance,
        )

        nm.deleteNotificationChannel(UpdateNotifier.CHANNEL_ID)
        createChannel(NotificationManager.IMPORTANCE_HIGH)

        val rebuilt = nm.getNotificationChannel(UpdateNotifier.CHANNEL_ID)
        assertNotNull("the rebuilt channel must exist", rebuilt)
        assertEquals(
            "recreating with the same name inherits the old importance and cannot become HIGH",
            NotificationManager.IMPORTANCE_DEFAULT,
            rebuilt!!.importance,
        )
    }

    @Test
    fun `a new channel ID created as HIGH — this really gets HIGH`() {
        nm.createNotificationChannel(
            NotificationChannel("KOiL_Update_probe", "\u5E94\u7528\u66F4\u65B0", NotificationManager.IMPORTANCE_HIGH)
        )
        assertEquals(
            NotificationManager.IMPORTANCE_HIGH,
            nm.getNotificationChannel("KOiL_Update_probe")!!.importance,
        )
    }

    @Test
    fun `a channel turned off by the user can be detected`() {
        createChannel(NotificationManager.IMPORTANCE_NONE)
        assertTrue(isUpdateChannelDisabled(context))
    }

    @Test
    fun `no alarm when the channel is normal`() {
        createChannel(NotificationManager.IMPORTANCE_HIGH)
        assertFalse(isUpdateChannelDisabled(context))
    }

    @Test
    fun `DEFAULT importance alone counts as silent — visible in the shade but never popping a heads-up`() {
        // this was the actual state of early versions on HyperOS: notifications reached the shade and the heads-up never appeared
        createChannel(NotificationManager.IMPORTANCE_DEFAULT)
        assertEquals(UpdateChannelIssue.Quiet, updateChannelIssue(context))
        assertFalse("silent is not \"turned off\"; the two must not be conflated", isUpdateChannelDisabled(context))
    }

    @Test
    fun `HIGH without sound or vibration also counts as silent`() {
        // the real condition for a heads-up is "the channel makes a sound", not how big the importance number is
        val silent = NotificationChannel(
            UpdateNotifier.CHANNEL_ID,
            "\u5E94\u7528\u66F4\u65B0",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            setSound(null, null)
            enableVibration(false)
        }
        nm.createNotificationChannel(silent)
        assertEquals(UpdateChannelIssue.Quiet, updateChannelIssue(context))
    }

    @Test
    fun `HIGH with sound and vibration is what counts as normal`() {
        val alerting = NotificationChannel(
            UpdateNotifier.CHANNEL_ID,
            "\u5E94\u7528\u66F4\u65B0",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            setSound(android.net.Uri.parse("content://settings/system/notification_sound"), null)
            enableVibration(true)
        }
        nm.createNotificationChannel(alerting)
        assertEquals(UpdateChannelIssue.None, updateChannelIssue(context))
    }

    @Test
    fun `no alarm and no silent verdict while the channel does not exist yet`() {
        // ensureChannel() creates it right after, so reporting "silent" here would make the first launch's subtitle lie
        assertEquals(UpdateChannelIssue.None, updateChannelIssue(context))
    }
}
