package com.llpop.koil.data.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.llpop.koil.MainActivity
import com.llpop.koil.R
import com.llpop.koil.data.settings.AppSettings
import com.llpop.koil.util.AppClock
import com.llpop.koil.util.NotificationGate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The "new version found" system notification. The home banner was removed and the notification now announces new versions; it only **announces once**,
 * with download and install left entirely to the About page — the notification shade is a transient message that gets swiped away, while "a new version exists" is a state lasting until it is installed,
 * so making the notification the only entry point would store a state in a container that expires.
 *
 * Three constraints: (1) **de-duplicate by tag** (a cold start and a foreground return may both find the same version, and without dedup it would be one every 45 minutes);
 * (2) **never bypass the switch** (when the settings page's "system notifications" master switch is off nothing is sent at all, and the price reminders share it);
 * (3) **skip silently without permission** (notify throws on API 33+ without one, so it must be checked first).
 */
class UpdateNotifier(
    private val context: Context,
    private val settings: AppSettings,
) {

    companion object {
        /**
         * Serializes [notifyIfNeeded] across callers.
         *
         * Dedup reads the stored tag, decides, sends, and only then writes the tag back — so two callers that interleave inside that
         * window both see the old tag, both pass the check and both post. A foreground check landing while the worker is mid-flight is
         * exactly that interleaving, and it is the common case: the worker runs on a schedule and the app is opened by the same tap.
         * A process-wide lock is what makes the read-decide-write block atomic; per-instance state would not help, since the worker and
         * the foreground each build their own notifier.
         */
        private val notifyLock = Mutex()
        /**
         * The notification channel ID.
         *
         * Rule: **channel attributes are immutable once created**, and deleting the same id and recreating it with new parameters does not help — the system keeps the first
         * created set (`UpdateChannelMigrationTest` pins this). So the only way to make an already-created channel start showing a heads-up on
         * Android is to change the ID.
         *
         * The current one is `KOiL_Update`: created with an explicit default sound + vibration + lock-screen visibility — importance is only the precondition for "allowed to pop",
         * **having sound is the condition for popping**. The previous two ids each failed once:
         * - `app_update`: created with IMPORTANCE_DEFAULT, and DEFAULT never pops at the top;
         * - `app_update_alert`: only raised the importance and ignored "is the channel silent", landing on HyperOS as
         *   "sound: none / floating notification: off", so the heads-up still did not show.
         *
         * The old ids are deleted by [ensureChannel] along the way (they never exist on a fresh install). Changing the display name with it is also worthwhile:
         * when two channels share a name neither the user nor a debugger can tell which one changed (an early release failed exactly that way:
         * an over-install kept the old "app update" channel, the app checked `KOiL_Update` (HIGH + sound) and judged it fine, while what the user saw
         * was the old silent channel). The real fix is deleting the old channel cleanly, see [prepareChannel].
         *
         * Note that [ensureChannel] runs only when a notification really is sent: if an upgraded device hits the throttle/dedup on its first launch,
         * it is never reached and the old channels are never deleted.
         */
        const val CHANNEL_ID = "KOiL_Update"
        private val LEGACY_CHANNEL_IDS = listOf("app_update_alert", "app_update")
        private const val NOTIFICATION_ID = 1100

        /** A tap must land on the About page: MainActivity reads this extra */
        const val EXTRA_OPEN_ABOUT = "com.llpop.koil.extra.OPEN_ABOUT"
        /** The tag this notification belongs to: opening it counts as seen and stops further reminders for the same version */
        const val EXTRA_TAG = "com.llpop.koil.extra.UPDATE_TAG"
    }

    /**
     * Creates the channel and clears historical ones — independent of "should this one be sent", called unconditionally at app start.
     *
     * **It must be called at startup, not only on the send path**: [notifyIfNeeded] passes the tag dedup and the "already latest" gates first, and if an upgraded
     * device hits them on its first launch, [ensureChannel] never runs and the old channel stays in the system settings forever.
     * The early heads-up failure worked exactly that way: two same-named channels coexisted in the system, the app checked the new one (HIGH + sound, judged fine),
     * and the user saw and manually enabled the old one (silent), so nothing helped. Measured on an over-install: after clearing the old channel,
     * the new channel's sound and floating notification **recovered immediately** and the heads-up popped normally — no need to rename the display name or clear app data.
     */
    fun prepareChannel() {
        ensureChannel()
    }

    /**
     * Creates the channel and clears leftovers of the historical ids.
     *
     * Channel attributes are immutable once created, and **recreating with the same name does not help either** (delete and recreate the same id with new parameters and the system still keeps the first
     * set — `UpdateChannelMigrationTest` pins that measured behaviour), so the only way to "make the update notification pop a heads-up" is
     * changing the ID: [CHANNEL_ID] = `KOiL_Update`.
     *
     * **IMPORTANCE_HIGH alone is not enough**: the real condition for a heads-up is that the channel "makes a sound". With only IMPORTANCE_HIGH and no sound,
     * some ROMs (measured on HyperOS) land the channel as "sound: none / vibration: off / floating notification: off", so it sits in the shade
     * and never pops — hence the explicit default sound and vibration, with importance only the precondition for being allowed to pop.
     *
     * [LEGACY_CHANNEL_IDS] exist only on upgraded devices (a fresh install has none) and are deleted along the way so zombie channels do not pile up in the system settings.
     */
    private fun ensureChannel() {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        LEGACY_CHANNEL_IDS.forEach { legacy ->
            if (nm.getNotificationChannel(legacy) != null) nm.deleteNotificationChannel(legacy)
        }
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.koil_noti_update_channel),
                // IMPORTANCE_HIGH: allows the top heads-up while keeping it in the shade.
                // "A new version exists" is something the user must decide to install right now, worth one interruption; opening or swiping it ends it.
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.koil_noti_update_channel_desc)
                // The sound and vibration must be explicit: they are the condition for a heads-up, not a nicety.
                // The system default notification sound is used rather than a bundled audio asset — it follows the user's ringtone and silent policy and adds no package weight.
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .build(),
                )
                enableVibration(true)
                // Show content on the lock screen: an update reminder holds no private information, and hiding it only makes people think nothing arrived
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(channel)
        }
    }

    /**
     * The user opened this notification (or reached the About page through it): counted as seen, refreshing the timestamp.
     * Without writing the tag, the same version would be sent again 7 days later — although the user has already seen it.
     */
    suspend fun markAcknowledged(tag: String) {
        if (tag.isBlank()) return
        settings.setNotifyUpdateTag(tag)
        settings.setNotifyUpdateAt(AppClock.millis())
    }

    /**
     * Called when a new version is found; sends one notification only when "the master switch is on + permission exists + this tag has not been notified yet".
     *
     * @return whether one was really sent (tests and callers both rely on it to see whether dedup works)
     */
    suspend fun notifyIfNeeded(target: UpdateTarget): Boolean = notifyLock.withLock { notifyIfNeededLocked(target) }

    private suspend fun notifyIfNeededLocked(target: UpdateTarget): Boolean {
        if (target.tag.isBlank()) return false
        if (!settings.notifyEnabled.first()) return false
        // Dedup is not tag-only: the same version may be reminded again after 7 days (see shouldNotifyUpdate)
        if (!shouldNotifyUpdate(
                notifiedTag = settings.notifyUpdateTag.first(),
                notifiedAt = settings.notifyUpdateAt.first(),
                targetTag = target.tag,
                now = AppClock.millis(),
            )
        ) {
            return false
        }
        // The permission check must **live in this function** (it must not be folded into another one): lint only recognises the check in the same function body,
        // and moving it out would report MissingPermission while the check guards the place that really crashes
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        // The app-wide master switch and the channel switch, both of which the permission check above does not cover:
        // turning off just the "app update" channel still leaves areNotificationsEnabled() true, so the post succeeds,
        // the system discards it and nothing looks wrong - once the channel importance is set to NONE no update
        // notification ever arrives again, with no visible symptom. A missing channel counts as reachable: ensureChannel()
        // creates it right afterwards, and before that there was nothing that could have been silenced.
        if (!NotificationGate.canPost(context, CHANNEL_ID)) return false

        ensureChannel()
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            // SINGLE_TOP and CLEAR_TOP must come as a pair: MainActivity is standard by default,
            // and with CLEAR_TOP alone it takes the "destroy + recreate" route instead of onNewIntent
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            // Landing directly on the About page: the user's only next step from this notification is "see what is there / go update"
            putExtra(EXTRA_OPEN_ABOUT, true)
            // Carrying the tag: opening it counts as "seen", so the timestamp is refreshed and no reminder chases them after 7 days
            putExtra(EXTRA_TAG, target.tag)
        }
        // requestCode = this notification's own id (1100), never 0: PendingIntent identity ignores extras, so a shared
        // requestCode would let a later price or monthly-bill notification overwrite the tag carried here -- the tap
        // would then acknowledge nothing and the same version would be pushed again 7 days later
        val contentIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = context.getString(R.string.koil_noti_update_title, normalizeVersion(target.tag))
        val body = context.getString(R.string.koil_noti_update_body)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_noti_update)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(contentIntent)
            // On API 26+ the channel's IMPORTANCE_HIGH decides the heads-up, and this line is the fallback for older versions;
            // the explicit PRIORITY_HIGH makes both "pop at the top" and "stay in the shade" hold at once
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            // No setDefaults: with minSdk 33 the sound and vibration are fully decided by the channel attributes,
            // and defaults on the notification object are ignored by the system on API 26+, so keeping them only suggests they work
            // The STATUS category rather than RECOMMENDATION: some ROMs fold "recommendation" into the summary, status is not.
            // Android has no "software update" category constant (CATEGORY_UPDATE exists on neither side),
            // and an update notification really is "a state lasting until you install it", matching STATUS.
            .setCategory(android.app.Notification.CATEGORY_STATUS)
            // Visible on the lock screen: consistent with the channel's VISIBILITY_PUBLIC
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        // Bookkeeping only after it is sent: none of the skip conditions above should consume this reminder
        settings.setNotifyUpdateTag(target.tag)
        settings.setNotifyUpdateAt(AppClock.millis())
        return true
    }
}

/** The three system-side states of the update channel: normal / turned off / present but silent */
enum class UpdateChannelIssue {
    /** The channel is missing or everything is normal (a missing channel counts as normal too, `ensureChannel()` creates it right afterwards) */
    None,

    /** The user turned this whole channel off in system settings: importance NONE, and the system discards it */
    Disabled,

    /**
     * The channel exists but counts as silent: importance below HIGH, or neither sound nor vibration.
     * Such a channel **never pops a heads-up** and the notification only sits quietly in the shade — exactly how the early release behaved.
     */
    Quiet,
}

/**
 * Reads the update channel's real system-side state, so the settings page's subtitle can explain "the switch is on yet nothing arrives".
 *
 * Checking `areNotificationsEnabled()` alone is not enough: the app-level switch, the runtime permission and the channel-level switch are three separate things,
 * and any one of them off means nothing is sent while the app itself is unaware. The channel-level failures are reported separately here,
 * one saying "turned off" and one saying "silent" — the latter is the easiest to overlook: the notification is visible, it just never pops.
 */
fun updateChannelIssue(context: Context): UpdateChannelIssue = runCatching {
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val channel = nm.getNotificationChannel(UpdateNotifier.CHANNEL_ID)
        ?: return@runCatching UpdateChannelIssue.None
    when {
        channel.importance == NotificationManager.IMPORTANCE_NONE -> UpdateChannelIssue.Disabled
        // Importance too low: the system never even considers a heads-up
        channel.importance < NotificationManager.IMPORTANCE_HIGH -> UpdateChannelIssue.Quiet
        // Importance is enough but the channel is silent: the heads-up still does not pop (the "sound: none" tier on HyperOS)
        channel.sound == null && !channel.shouldVibrate() -> UpdateChannelIssue.Quiet
        else -> UpdateChannelIssue.None
    }
}.getOrDefault(UpdateChannelIssue.None)

/** Whether the user turned off the "app update" channel alone in system settings. */
fun isUpdateChannelDisabled(context: Context): Boolean =
    updateChannelIssue(context) == UpdateChannelIssue.Disabled
