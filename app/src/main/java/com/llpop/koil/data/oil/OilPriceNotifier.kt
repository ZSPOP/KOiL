package com.llpop.koil.data.oil

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.llpop.koil.MainActivity
import com.llpop.koil.R
import com.llpop.koil.util.NotificationGate

/**
 * Price-adjustment notifications: adjustment effective / day-before reminder / window-day reminder.
 * - Channel: oil_price_adjust_high (IMPORTANCE_HIGH — channel importance cannot change after creation,
 *   and an IMPORTANCE_HIGH channel forces a heads-up banner)
 * - Permission: API 33+ needs POST_NOTIFICATIONS (requested at MainActivity startup; silently skipped when not granted)
 * - Idempotency: the Worker de-duplicates through AppSettings.priceLastNotifiedDate
 */
object OilPriceNotifier {

    /** Channel id (IMPORTANCE_HIGH forces a banner) */
    const val CHANNEL_ID = "oil_price_adjust_high"
    private const val NOTIFICATION_ID = 1001
    /** Dedicated id for the day-before reminder — never overwrites the adjustment-effective notice */
    const val NOTIFICATION_ID_WINDOW_REMINDER = 1002
    /** Dedicated id for the "takes effect at 24:00 tonight" reminder on the window day */
    const val NOTIFICATION_ID_WINDOW_DAY = 1003

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.koil_noti_price_channel),
                NotificationManager.IMPORTANCE_HIGH,   // HIGH → heads-up banner
            ).apply {
                description = context.getString(R.string.koil_noti_price_channel_desc)
            }
            nm.createNotificationChannel(channel)
        }
    }

    /**
     * Posts a notification and reports whether it actually reached the system.
     *
     * The return value exists for the dedup anchors: a notification blocked before it is posted (permission revoked,
     * channel silenced, notifications switched off app-wide) must leave the anchor alone, so that granting the
     * permission later still delivers it. False does not mean "an error" - it means "the user was not told".
     *
     * BigTextStyle → the body is fully visible, the banner is taller and expandable.
     */
    fun notify(context: Context, title: String, message: String, notificationId: Int = NOTIFICATION_ID): Boolean {
        // POST_NOTIFICATIONS exists from minSdk 33 on (no low-version branch needed). The check stays in this function:
        // lint only accepts it where the posting happens.
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        ensureChannel(context)
        if (!NotificationGate.canPost(context, CHANNEL_ID)) return false
        // Tapping the notification opens the app's home page (FLAG_IMMUTABLE is mandatory on API 31+)
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        // requestCode = this notification's own id, not a fixed 0: PendingIntent identity ignores extras, so a shared
        // requestCode would make the three price notifications share one PendingIntent -- and whichever was posted last
        // would overwrite the others' extras (the monthly-bill and new-version notifications carry extras that select
        // the landing page). One function serves three ids, so the parameter is the only correct source here.
        val contentIntent = PendingIntent.getActivity(
            context,
            notificationId,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_noti_price)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))   // full body + expandable
            .setContentIntent(contentIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)   // pairs with the HIGH channel to trigger the banner
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(notificationId, notification)
        return true
    }
}
