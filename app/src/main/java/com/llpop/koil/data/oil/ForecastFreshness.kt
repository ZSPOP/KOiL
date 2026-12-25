package com.llpop.koil.data.oil

/**
 * Freshness rule for the forecast chain.
 *
 * The same estimate can reach the card through three paths of very different age: a fresh network answer, the one-hour
 * series cache inside the estimator, and the disk snapshot written on the last success. Each path is individually
 * reasonable, yet together they can move the card backwards — a stale series served from the cache, or a late answer
 * to an earlier request, used to overwrite a magnitude whose data day was already newer. The rule is a single one: an
 * answer whose data day is behind the one on screen never replaces it, on screen or on disk.
 *
 * Data days are EIA days as `yyyy-MM-dd`, which sort chronologically as plain strings. Anything not in that shape is
 * treated as incomparable and returns false — an absent or malformed date must not block an update, or one bad field
 * would freeze the card on its old value for good.
 *
 * Sample days deliberately take no part. Two answers with the same data day read the same published series, so a
 * different trading-day count can only come from the window definition moving (an edited adjustment calendar), not from
 * the data being older; comparing the count would label such an answer a regression and freeze the card on the previous
 * magnitude for a whole cycle. Data truncated at the source shows up as an earlier data day, which this rule catches.
 */
internal object ForecastFreshness {

    private val ISO_DATE = Regex("""\d{4}-\d{2}-\d{2}""")

    /**
     * True when [candidate] is strictly older than [current]. An equal day is not older: re-reading the same day is an
     * ordinary update, and only an earlier day is stale information.
     */
    fun isOlderDataDate(candidate: String?, current: String?): Boolean {
        if (candidate == null || current == null) return false
        if (!ISO_DATE.matches(candidate) || !ISO_DATE.matches(current)) return false
        return candidate < current
    }
}
