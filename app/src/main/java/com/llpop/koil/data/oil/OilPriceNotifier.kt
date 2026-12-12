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

    /** Posts a notification; silently skipped when notification permission is missing (no crash); notificationId separates notifications.
     *  BigTextStyle → the body is fully visible, the banner is taller and expandable. */
    fun notify(context: Context, title: String, message: String, notificationId: Int = NOTIFICATION_ID) {
        // POST_NOTIFICATIONS exists from minSdk 33 on (no low-version branch needed)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannel(context)
        // Tapping the notification opens the app's home page (FLAG_IMMUTABLE is mandatory on API 31+)
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            0,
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
    }
}
