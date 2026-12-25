package com.llpop.koil.widget

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.llpop.koil.MainActivity
import com.llpop.koil.R

/**
 * The "Log fill-up" shortcut behind a long press on the home-screen icon.
 *
 * Why it is registered dynamically instead of declared statically in res/xml/shortcuts.xml:
 * a static `<intent>` must hard-code `targetPackage`, and the test build (applicationId suffix `.test`)
 * has a different package name, so a hard-coded one fails to resolve on one side and the shortcut silently never appears.
 * A dynamically registered intent is built from `MainActivity::class.java`, so the package name follows the current variant naturally.
 *
 * Published once at process start: the system persists it and it stays until uninstall.
 */
internal object ShortcutPublisher {

    internal const val ID_ADD_RECORD = "add_record"

    fun publish(context: Context) {
        val shortcut = ShortcutInfoCompat.Builder(context, ID_ADD_RECORD)
            .setShortLabel(context.getString(R.string.koil_shortcut_add_short))
            .setLongLabel(context.getString(R.string.koil_shortcut_add_long))
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_add))
            .setIntent(
                Intent(context, MainActivity::class.java).apply {
                    action = MainActivity.ACTION_ADD_RECORD
                    putExtra(MainActivity.EXTRA_SHORTCUT_ADD, true)
                },
            )
            .setRank(0)
            .build()
        // Logged rather than swallowed: a shortcut the launcher refuses to publish is invisible to the user, and the only trace left
        // is this line. The call cannot break startup either way, so the failure never propagates.
        runCatching { ShortcutManagerCompat.setDynamicShortcuts(context, listOf(shortcut)) }
            .onFailure { Log.w("KOiL", "shortcut publish failed", it) }
    }

    /** Tells the launcher this shortcut was actually used, which is what keeps it ranked and visible */
    fun reportUsed(context: Context) {
        runCatching { ShortcutManagerCompat.reportShortcutUsed(context, ID_ADD_RECORD) }
            .onFailure { Log.w("KOiL", "shortcut usage report failed", it) }
    }
}
