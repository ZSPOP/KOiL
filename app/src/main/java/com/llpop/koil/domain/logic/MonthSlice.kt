package com.llpop.koil.domain.logic

/** Sampling window for "average of the last few valid consumption values": includes itself and looks back at most this many records */
private const val RECENT_AVG_WINDOW = 5

/** Below this count no average is produced: averaging one or two samples only misleads */
private const val RECENT_AVG_MIN_COUNT = 2

/**
 * Cuts the contiguous range of a given month out of the ascending full table (both bounds inclusive).
 *
 * Same-month records are necessarily contiguous once sorted by date, so it is enough to find the first hit and walk on to the first miss.
 * Returns null when nothing is found — that month has no records and the caller renders the empty state without checking for an empty list.
 */
fun monthSliceRange(derivedAsc: List<RecordWithDerived>, monthKey: String): IntRange? {
    var from = -1
    var to = -1
    for (i in derivedAsc.indices) {
        if (derivedAsc[i].record.reoilDate.take(7) == monthKey) {
            if (from < 0) from = i
            to = i
        } else if (from >= 0) {
            break
        }
    }
    return if (from < 0) null else from..to
}

/**
 * Valid-consumption average for every record, "including itself and up to [RECENT_AVG_WINDOW] older records".
 *
 * Sampling backwards crosses the month boundary — the first record of a month can only refer to last month's data,
 * which is the same reasoning as the previous-month's last record needed by the month-over-month comparison (see [buildPrevRecordMap]).
 */
fun buildRecentAvgMap(
    derivedAsc: List<RecordWithDerived>,
    range: IntRange,
): Map<Long, Pair<Double, Int>> {
    if (derivedAsc.isEmpty() || range.isEmpty()) return emptyMap()
    val last = minOf(range.last, derivedAsc.lastIndex)
    if (range.first > last) return emptyMap()
    val out = HashMap<Long, Pair<Double, Int>>()
    for (i in range.first..last) {
        val values = ArrayList<Double>(RECENT_AVG_WINDOW)
        var j = i
        while (j >= 0 && values.size < RECENT_AVG_WINDOW) {
            derivedAsc[j].oilConsumption?.let { values.add(it) }
            j--
        }
        if (values.size >= RECENT_AVG_MIN_COUNT) {
            out[derivedAsc[i].record.id] = values.average() to values.size
        }
    }
    return out
}
