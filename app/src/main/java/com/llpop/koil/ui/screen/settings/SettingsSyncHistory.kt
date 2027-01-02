package com.llpop.koil.ui.screen.settings

import com.llpop.koil.data.oil.PriceDbWriteSummary
import com.llpop.koil.data.oil.decodePriceDbOutcome
import com.llpop.koil.data.settings.isWithinSyncHistoryRetention
import com.llpop.koil.util.AppClock
import java.time.ZoneId

/**
 * Decodes the stored sync-history JSON into entries.
 *
 * Tolerates stock written wrongly by older versions: back then put(String) stuffed the whole record into the
 * array as a string, so optJSONObject returns null; such an element is parsed once more so old records still show.
 *
 * Top level rather than a private method of either class, because both the ViewModel (its flow collector) and
 * the status engine (the heavy snapshot) need it.
 */
internal fun parseSyncHistory(raw: String): List<SettingsViewModel.SyncLogEntry> {
    if (raw.isBlank()) return emptyList()
    return runCatching {
        val arr = org.json.JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                // Tolerate stock written wrongly by older versions: back then put(String) stuffed the whole record into the array as a string,
                // so optJSONObject returns null. The string element is parsed once more so old records still show.
                val obj = arr.optJSONObject(i)
                    ?: arr.optString(i).takeIf { it.startsWith("{") }
                        ?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
                    ?: continue
                add(
                    SettingsViewModel.SyncLogEntry(
                        at = obj.optLong("ts"),
                        outcome = obj.optString("o").takeIf { it.isNotBlank() }
                            ?.let { decodePriceDbOutcome(it) },
                        source = obj.optString("src").takeIf { it.isNotBlank() },
                        writeSummary = obj.optJSONObject("d")?.let { detail ->
                            runCatching { PriceDbWriteSummary.fromJson(detail) }.getOrNull()
                        },
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())
}

/** Keeps only entries inside the seven natural-day retention window (today plus the previous six days). */
internal fun filterRecentSyncHistory(
    entries: List<SettingsViewModel.SyncLogEntry>,
    nowMillis: Long = AppClock.millis(),
    zone: ZoneId = AppClock.zone(),
): List<SettingsViewModel.SyncLogEntry> =
    entries.filter { isWithinSyncHistoryRetention(it.at, nowMillis, zone) }
