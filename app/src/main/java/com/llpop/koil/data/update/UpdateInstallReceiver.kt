package com.llpop.koil.data.update

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.llpop.koil.data.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Clears the landed package the moment the system installs it.
 *
 * The cold start already drops "a package whose tag is not newer than this device" (see ApkUpdater's restore), but only when the app
 * is opened again: someone who installs the update and keeps using the new build never opens it, and roughly 8 MB of a package that
 * can no longer be installed sits in `files/updates` until the next download prunes it. `PACKAGE_REPLACED` arrives right after the
 * install, so the bytes go then instead.
 *
 * Not registered for the test build's package: the filter is the runtime package name, which is exactly what the system reports.
 */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_PACKAGE_REPLACED) return
        // The manifest declares the "package" scheme (a filter without any <data> never matches a broadcast that carries one), so this
        // fires for every replaced package; comparing the reported package with our own keeps the applicationId in a single place
        // and covers the ".test" build without a second manifest entry
        if (intent.data?.schemeSpecificPart != context.packageName) return
        val app = context.applicationContext as? Application ?: return
        val pending = goAsync()
        // A receiver has a few seconds of guaranteed life; the deletes are small but still touch disk, so they run off the main thread
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val dir = updateDirOf(app)
                val removed = dir.listFiles().orEmpty().count { it.isFile && it.delete() }
                AppSettings(app).setUpdateReadyTag(null)
                Log.i("KOiL", "post-install cleanup removed $removed update file(s)")
            } catch (e: Exception) {
                Log.w("KOiL", "post-install cleanup failed: ${e.message}")
            } finally {
                pending.finish()
            }
        }
    }
}
