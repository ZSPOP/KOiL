package com.llpop.koil.data.oil

/**
 * What the last EIA call actually did, persisted so the settings row can name the failure.
 *
 * It exists because the failure was invisible: EIA's edge answers a disallowed client signature with
 * **HTTP 403 and an HTML body**, so the JSON decode finds nothing, the sequence comes back empty, and the
 * forecast card quietly degrades to the Tencent single-day reference. Without this record the user (and the
 * screen) cannot tell "EIA is refused" from "no data yet" from "the key is empty".
 */
enum class EiaProbeStatus {
    /** The request came back with a usable daily series. */
    OK,

    /** The endpoint answered, but with nothing usable: a non-2xx status (403 from the edge) or an empty/HTML body. */
    REJECTED,

    /** No usable answer at all: timeout, DNS, TLS, socket. */
    FAILED,
}

/**
 * One recorded probe, encoded as `status|atMillis|dataDate|sampleDays`.
 *
 * Persisted rather than kept in memory because the interesting value is "what happened in the last few days",
 * and the app is what refreshes it, not the user opening this page.
 */
data class EiaProbe(
    val status: EiaProbeStatus,
    val atMillis: Long,
    /** Last trading day in the series, the same date the forecast card prints as "data as of". */
    val dataDate: String? = null,
    /** Trading days counted inside the window; only meaningful for [EiaProbeStatus.OK]. */
    val sampleDays: Int? = null,
) {
    fun encode(): String =
        listOf(status.name, atMillis.toString(), dataDate ?: "", sampleDays?.toString() ?: "").joinToString("|")

    companion object {
        fun decode(raw: String): EiaProbe? {
            val parts = raw.split("|")
            if (parts.size != 4) return null
            val status = EiaProbeStatus.entries.firstOrNull { it.name == parts[0] } ?: return null
            val at = parts[1].toLongOrNull() ?: return null
            return EiaProbe(
                status = status,
                atMillis = at,
                dataDate = parts[2].takeIf { it.isNotEmpty() },
                sampleDays = parts[3].toIntOrNull(),
            )
        }
    }
}
