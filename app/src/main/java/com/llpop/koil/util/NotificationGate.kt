package com.llpop.koil.util

import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationManagerCompat

/**
 * Whether a notification on [channelId] can actually reach the user right now.
 *
 * Covers the two system-side switches: notifications turned off for the whole app, and a channel that exists but has
 * been silenced. A missing channel counts as reachable - it is created on the posting path, and before creation there
 * is nothing that could have silenced it.
 *
 * POST_NOTIFICATIONS is deliberately **not** checked here. Lint only accepts that check inside the function that posts,
 * so every notifier keeps its own and calls this for the rest. Folding it in would report MissingPermission at the call
 * sites instead of proving anything.
 *
 * Why callers care: a notification that cannot be delivered must not consume the "already told the user" anchor.
 * Otherwise a report or reminder is marked as handled while the user never saw it, and granting the permission later
 * finds nothing left to send.
 */
internal object NotificationGate {

    fun canPost(context: Context, channelId: String): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = nm.getNotificationChannel(channelId)
        return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
    }
}
