package com.llpop.koil.domain.logic

/**
 * Builds the map "each record → its previous record in chronological order" for month-over-month and neighbouring-interval use.
 *
 * The data page and the monthly detail page both need this policy and used to implement it separately;
 * their only difference is that the monthly detail cuts one slice out of the full table, so the first record of the month has its previous record in last month's last record,
 * hence [previousBeforeFirst] is passed in explicitly while the rest of the logic is shared.
 *
 * @param recordsDesc Records in descending order (new → old), matching the list order both pages receive.
 * @param previousBeforeFirst The record before the first one; pass null when rebuilding the full table (the first record has no previous value).
 */
fun buildPrevRecordMap(
    recordsDesc: List<RecordWithDerived>,
    previousBeforeFirst: RecordWithDerived? = null,
): Map<Long, RecordWithDerived> {
    val map = HashMap<Long, RecordWithDerived>(recordsDesc.size)
    val asc = recordsDesc.asReversed()
    if (asc.isEmpty()) return map
    if (previousBeforeFirst != null) map[asc.first().record.id] = previousBeforeFirst
    for (i in 1 until asc.size) {
        map[asc[i].record.id] = asc[i - 1]
    }
    return map
}
