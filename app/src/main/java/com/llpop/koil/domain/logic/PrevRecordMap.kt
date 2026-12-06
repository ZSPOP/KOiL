package com.llpop.koil.domain.logic

/**
 * 构建「每条记录 → 它正序上一条」的映射，供环比与相邻区间使用。
 *
 * 数据页与月度明细页都要这份口径，之前各写一遍；
 * 两处唯一差别是月度明细截的是整表的一段，本月第一条的「上一条」落在上月最后一条，
 * 所以留一个 [previousBeforeFirst] 显式传进来，其余逻辑共用。
 *
 * @param recordsDesc 倒序（新 → 旧）记录，与两个页面拿到的列表顺序一致。
 * @param previousBeforeFirst 首条记录的前一条；整表重建时传 null（首条没有前值）。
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
