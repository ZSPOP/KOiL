package com.llpop.koil

import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.domain.logic.RecordWithDerived
import com.llpop.koil.domain.logic.buildPrevRecordMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「每条记录 → 正序上一条」的映射。
 *
 * 这份表同时喂环比、日期链和里程区间，错一条就是一整段数字失真；
 * 尤其月度明细页的第一条要跨到上月，这是它和数据页唯一的分叉点。
 */
class PrevRecordMapTest {

    private fun rec(id: Long, date: String) = RecordWithDerived(
        record = KOiLRecordEntity(
            id = id,
            reoilDate = date,
            mileage = 10_000.0 + id * 500,
            oilAmount = 30.0,
            payableAmount = 200.0,
            actualAmount = 190.0,
            oilPrice = 6.5,
            oilGrade = "92",
            province = "广东",
            source = null,
        ),
    )

    @Test
    fun `空列表得空表`() {
        assertTrue(buildPrevRecordMap(emptyList()).isEmpty())
    }

    @Test
    fun `整表重建时首条没有前值`() {
        // 倒序：id 3 最新
        val map = buildPrevRecordMap(listOf(rec(3, "2026-03-10"), rec(2, "2026-02-10"), rec(1, "2026-01-10")))
        // 每条映射到更旧的那条：最新的 3 接 2，2 接 1，最旧的 1 没有前值
        assertEquals(2L, map.getValue(3).record.id)
        assertEquals(1L, map.getValue(2).record.id)
        assertEquals(2, map.size)
        assertNull(map[1L])
    }

    @Test
    fun `月度切片首条指向上月最后一条`() {
        val lastMonth = rec(1, "2026-01-20")
        val map = buildPrevRecordMap(
            recordsDesc = listOf(rec(4, "2026-02-18"), rec(3, "2026-02-05")),
            previousBeforeFirst = lastMonth,
        )
        assertEquals(1L, map.getValue(3).record.id)
        assertEquals(3L, map.getValue(4).record.id)
    }

    @Test
    fun `单条切片带前值时也能接上`() {
        val map = buildPrevRecordMap(
            recordsDesc = listOf(rec(9, "2026-02-01")),
            previousBeforeFirst = rec(8, "2026-01-30"),
        )
        assertEquals(8L, map.getValue(9).record.id)
    }

    @Test
    fun `单条切片无前值时为空`() {
        assertTrue(buildPrevRecordMap(listOf(rec(9, "2026-01-01"))).isEmpty())
    }

    @Test
    fun `同日多笔按传入顺序成链`() {
        // 同一天补录两笔：倒序列表里后录入的在前，链要按列表顺序接，不能按 id 猜
        val map = buildPrevRecordMap(listOf(rec(7, "2026-03-01"), rec(6, "2026-03-01")))
        assertEquals(6L, map.getValue(7).record.id)
        assertEquals(1, map.size)
    }
}
