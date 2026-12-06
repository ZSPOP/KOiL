package com.llpop.koil.domain.logic

/** 「近几次有效油耗均值」的取样窗口：含自身，往旧最多看几条 */
private const val RECENT_AVG_WINDOW = 5

/** 少于这个条数不出均值：两条都没有的样本，平均出来只会误导 */
private const val RECENT_AVG_MIN_COUNT = 2

/**
 * 在升序整表里切出某个月的连续区间（闭区间下标）。
 *
 * 同月记录在按日期排序后一定连续，所以找到第一处命中后继续走到第一个不命中的位置即可。
 * 找不到返回 null——该月一笔都没有，调用方据此走空态，不必再判空列表。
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
 * 每条记录「含自身、往旧最多 [RECENT_AVG_WINDOW] 条」的有效油耗均值。
 *
 * 往旧取样会越过本月边界——月初第一笔只有上月的数据可参照，
 * 这和环比要用上月末条（见 [buildPrevRecordMap]）是同一个道理。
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
