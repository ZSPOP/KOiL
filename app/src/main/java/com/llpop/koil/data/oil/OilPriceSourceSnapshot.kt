package com.llpop.koil.data.oil

/**
 * "Multi-source fuel price" snapshot: the single line stored in DataStore that both source lamps on the settings page and the diagnostics feed read.
 *
 * Fixed format `anchor:<source> · today:<source>@<yyyy-MM-dd>`; the date may be absent (no date when the source is unavailable).
 * Writing and parsing live in one place: parsing used to be scattered across the UI with regex guesses, so one changed character at the writer
 * silently broke the match and both lamps and subtitle turned into "looks fine but nothing is readable".
 */
/**
 * The single freshness rule shared by the syncer's `usableSources` gate and the settings page's source lamp.
 *
 * A live source dates its payload with the window's effective day, not with the day it was fetched, so the date matches
 * neither "today" nor "recentEffective" on every day of a long hold except the effective day itself. Accepting the
 * library's latest settled effective day as well keeps both surfaces in agreement: the same date cannot be "lagging"
 * in one place and "fresh" in another.
 */
internal fun isFreshSourceDate(
    sourceDate: String?,
    today: String,
    recentEffective: String? = null,
    settled: String? = null,
): Boolean {
    if (sourceDate == null) return false
    return sourceDate == today ||
        (recentEffective != null && sourceDate == recentEffective) ||
        (settled != null && sourceDate == settled)
}

object OilPriceSourceSnapshot {

    const val KEY_ANCHOR = "anchor"
    const val KEY_LIVE = "today"

    /**
     * Upstream code whitelist. In the data layer a source name is a human-readable description — the database may hold a plain display string,
     * but a lamp or a feed entry only has room for one code, so everything collapses into these words; an unrecognised name is returned verbatim.
     * The order matters: `youjia.abapi.cn` matches both youjia and abapi, so youjia must come first.
     */
    private val KNOWN_LABELS = listOf("xxapi", "youjia", "abapi", "ndrc", "eia")

    private const val DATE_SEP = "@"
    private const val CHANNEL_SEP = " · "
    private const val PLACEHOLDER = "—"
    private const val UNAVAILABLE = "unavailable"

    /** Reading of one channel: source code + that source's own data date (may be absent) */
    data class Channel(val name: String?, val date: String?) {
        val isPresent: Boolean get() = name != null

        /**
         * Whether this channel already carries the newest price round.
         *
         * A live source dates its payload with the window's effective day, not with the day it was fetched, so
         * "is the date today" only holds on the effective day itself. [settled] is the newest effective day the
         * library actually holds: matching it means the channel delivered the round the app is already on, and
         * anything older is a genuine lag.
         */
        fun freshOn(today: String, settled: String?, recentEffective: String? = null): Boolean =
            isFreshSourceDate(date, today, recentEffective, settled)
    }

    fun encode(anchor: String?, live: String?, liveDate: String?): String = buildString {
        append(KEY_ANCHOR).append(':').append(shortName(anchor) ?: PLACEHOLDER)
        append(CHANNEL_SEP)
        append(KEY_LIVE).append(':').append(shortName(live) ?: UNAVAILABLE)
        if (!liveDate.isNullOrBlank()) append(DATE_SEP).append(liveDate)
    }

    /**
     * Reads one channel from the snapshot. The legacy format (`today:<source> (date lagging)`) has no date segment,
     * and the operator-style parenthetical is dropped too — the lamps and badge already show the lag, it should not be read out to users.
     */
    fun parse(raw: String, key: String): Channel {
        val segment = raw.split("·")
            .map { it.trim() }
            .firstOrNull { it.startsWith(key) }
            ?: return Channel(null, null)
        val payload = segment.substringAfter(":", "").trim()
        val date = payload.substringAfter(DATE_SEP, "").trim().takeIf { it.isNotBlank() }
        val name = shortName(payload.substringBefore(DATE_SEP))
        return Channel(name, date)
    }

    /** Collapses a display string such as the youjia one into a single code; unrecognised input returns the cleaned original */
    private fun shortName(raw: String?): String? {
        val name = raw.clean() ?: return null
        return KNOWN_LABELS.firstOrNull { name.contains(it, ignoreCase = true) } ?: name
    }

    /**
     * Strips the parenthetical footnote after the source name (`(date lagging)` style operator notes) and filters placeholders.
     * No regex: a `$` in the raw string would read as a template start and need another layer of escaping; finding the bracket position is simpler.
     */
    private fun String?.clean(): String? {
        val raw = this?.trim().orEmpty()
        val cut = listOf(raw.indexOf('\uFF08'), raw.indexOf('('))
            .filter { it >= 0 }
            .minOrNull()
        val name = (if (cut != null) raw.substring(0, cut) else raw).trim()
        return name.takeIf { it.isNotBlank() && it != PLACEHOLDER && it != UNAVAILABLE }
    }
}
