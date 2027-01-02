package com.llpop.koil.data.oil

import java.time.LocalDate

/**
 * The one rule for "which adjustment window day comes next", shared by the price-library card's countdown and the home page's forecast card.
 *
 * Two surfaces used to resolve this separately, and they diverged: the library card fell back to "the API's last window + 14 days" when every known window
 * was in the past, so it counted down to a date no source had ever announced, while the forecast card had no fallback and vanished from the same screen.
 * Keeping one implementation removes the chance of them drifting apart again.
 *
 * Deliberately no derivation: if neither the API archive nor the authoritative calendar has a window ≥ today, the answer is null and the UI says
 * "window open, awaiting release" (and draws no progress bar). A fabricated window day is worse than an admitted gap: the date looks official, and the
 * countdown would resume towards a day that may move once the calendar for the next year is published.
 *
 * Later of the two candidates never wins: the earlier window is the one that arrives first, so it is what "next" means.
 *
 * @param apiNext the API's announced next window day, already normalized to `yyyy-MM-dd` (null when absent or unparsable)
 * @param calendarDates the authoritative window calendar, `yyyy-MM-dd`, ascending
 * @param today the device's today; a window equal to it still counts (it takes effect at 24:00 that day)
 */
fun resolveNextWindowDate(
    apiNext: String?,
    calendarDates: List<String>,
    today: LocalDate,
): LocalDate? {
    // Parse first, then compare dates. Two reasons over comparing the strings directly: a malformed entry is skipped instead of poisoning the whole answer
    // (the calendar is generated in-app and is always well formed, but "cannot happen" and "behaves correctly if it does" are different guarantees), and the
    // comparison no longer leans on the lexicographic property of ISO dates. The sequence stops at the first usable entry, so cost stays proportional to the
    // calendar up to today's window at worst.
    fun parseOrNull(raw: String): LocalDate? = runCatching { LocalDate.parse(raw) }.getOrNull()
    return listOfNotNull(
        apiNext?.let(::parseOrNull)?.takeIf { !it.isBefore(today) },
        calendarDates.asSequence()
            .mapNotNull(::parseOrNull)
            .firstOrNull { !it.isBefore(today) },
    ).minOrNull()
}

/** DataStore writes selected by the rolling next/prev archive transition. Null fields mean "do not write that key". */
internal data class WindowArchiveUpdate(
    val nextAdjustment: String? = null,
    val prevAdjustment: String? = null,
)

/**
 * Applies the existing rolling-archive rule without touching DataStore.
 *
 * An expired candidate only updates prev when it is newer than the stored prev. A future candidate always becomes next;
 * the previous next is promoted only when it is chronologically older than the candidate.
 *
 * [authoritativeWindows], when non-empty, keeps the prev archive off non-window dates: an expired candidate and a promoted
 * previous next must belong to the authoritative window grid. A future candidate may stay outside the annual grid (the
 * cross-year rolling projection can lead it), but it must never promote a non-window date into prev.
 */
internal fun resolveWindowArchiveUpdate(
    candidateRaw: String?,
    today: String,
    currentNextRaw: String?,
    currentPrevRaw: String?,
    authoritativeWindows: Set<String>? = null,
): WindowArchiveUpdate? {
    val candidate = OilPriceDateUtil.normalize(candidateRaw) ?: return null
    val currentNext = OilPriceDateUtil.normalize(currentNextRaw)
    val currentPrev = OilPriceDateUtil.normalize(currentPrevRaw)
    val onGrid: (String) -> Boolean = { date -> authoritativeWindows.isNullOrEmpty() || date in authoritativeWindows }

    if (candidate < today) {
        if (!onGrid(candidate)) return null
        if (currentPrev != null && candidate <= currentPrev) return null
        return WindowArchiveUpdate(prevAdjustment = candidate)
    }

    val promotedPrev = currentNext?.takeIf { it < candidate && onGrid(it) }
    return WindowArchiveUpdate(
        nextAdjustment = candidate,
        prevAdjustment = promotedPrev,
    )
}

/** Merges annual window dates with the rolling next archive, dropping malformed duplicates and sorting chronologically. */
internal fun mergeKnownWindowDates(
    annualDates: List<String>,
    archivedNextRaw: String?,
): List<String> {
    val archivedNext = OilPriceDateUtil.normalize(archivedNextRaw)
    return (annualDates + listOfNotNull(archivedNext))
        .filter { runCatching { LocalDate.parse(it) }.isSuccess }
        .distinct()
        .sorted()
}
