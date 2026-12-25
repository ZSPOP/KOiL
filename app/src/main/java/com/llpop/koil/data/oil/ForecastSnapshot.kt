package com.llpop.koil.data.oil

import com.llpop.koil.util.AppClock

/**
 * Local snapshot of the predicted magnitude: the last successful estimate is persisted so a cold start can show it and a background refresh overwrite it.
 *
 * Only "CNY/tonne" is stored, never "CNY/litre": conversion uses the current grade's density (92/95/98 differ from 0#),
 * so switching grade cannot make the snapshot wrong.
 *
 * Encoded as `amount|source|dataDate|releaseDate|sampleDays`, separated by `|`; empty dates are written as an empty
 * string and restored to null on parse (matching [CrudeOilEstimate]'s nullable fields). A short-lived sixth field carried
 * the date of an earlier window whose estimate had been substituted for the empty current window. Rows with a blank
 * sixth field are ordinary snapshots and remain readable; a non-blank sixth field identifies such a stale substitute,
 * so decoding returns null and the first refresh replaces the row instead of briefly showing the previous round.
 */
internal object ForecastSnapshot {
    /** Snapshot validity: older than this counts as absent, so an app left unopened does not pop obviously stale numbers */
    const val MAX_AGE_MS = 24L * 60 * 60 * 1000L

    private const val SEPARATOR = "|"

    fun encode(estimate: CrudeOilEstimate): String = listOf(
        estimate.amountPerTon.toString(),
        estimate.sourceLabel,
        estimate.dataDate ?: "",
        estimate.sourceReleaseDate ?: "",
        estimate.sampleDays?.toString() ?: "",
    ).joinToString(SEPARATOR)

    /**
     * Parses the snapshot; returns null when unusable and the caller treats it as "no snapshot" (shows the placeholder, waits for the network result).
     *
     * @param at Snapshot write time (ms); 0 or negative means never written
     * @param now Current time, injected by tests only
     */
    fun decode(raw: String, at: Long, now: Long = AppClock.millis()): CrudeOilEstimate? {
        if (raw.isBlank() || at <= 0L) return null
        if (now - at > MAX_AGE_MS) return null
        val parts = raw.split(SEPARATOR)
        if (parts.size < 5) return null
        if (parts.size == 6 && parts[5].isNotBlank()) return null
        val amount = parts[0].toDoubleOrNull() ?: return null
        val source = parts[1].ifBlank { return null }
        return CrudeOilEstimate(
            amountPerTon = amount,
            sourceLabel = source,
            dataDate = parts[2].ifBlank { null },
            sampleDays = parts[4].toIntOrNull(),
            sourceReleaseDate = parts[3].ifBlank { null },
        )
    }
}
