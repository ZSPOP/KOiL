package com.llpop.koil.util

import android.app.LocaleManager
import android.content.Context
import android.os.LocaleList
import android.util.Log

/**
 * One-time cleanup of the system per-app language.
 *
 * Earlier builds mirrored the in-app language into `LocaleManager.applicationLocales`. That write is gone on purpose:
 * switching the language now only touches DataStore, so the UI never restarts and never flashes. A value written by an
 * older build would still override "follow system" at the framework level, so the residue is cleared once at startup --
 * only when something is actually set, which makes every later launch a no-op.
 */
object SystemLocaleCleanup {

    /** Clear the system-side per-app locale left by an older build. Never throws: the app must start regardless of the outcome. */
    fun clearResidueOnce(context: Context) {
        val service = runCatching { context.getSystemService(LocaleManager::class.java) }.getOrNull() ?: return
        val current = runCatching { service.applicationLocales }.getOrNull() ?: return
        if (current.isEmpty) return
        runCatching { service.applicationLocales = LocaleList.getEmptyLocaleList() }
            .onFailure { Log.w("KOiL", "clear system locale residue failed: ${it.message}") }
    }
}
