package com.llpop.koil

import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.domain.logic.RecordWithDerived
import com.llpop.koil.domain.logic.buildRecentAvgMap
import com.llpop.koil.domain.logic.monthSliceRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 月度切片与「近几次均值」的边界。
 *
 * 月度页是从整表 Flow 里按 `yyyy-MM` 取连续段：
 * 取错边界会让该月第一笔丢掉环比/里程区间，多取则把这个月的合计算进去别的月。
 */
class MonthSliceTest {

    private fun rec(id: Long, date: String, consumption: Double? = null) = RecordWithDerived(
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
        oilConsumption = consumption,
    )

    // 升序整表：1 月两笔、2 月三笔、3 月一笔
    private val asc = listOf(
        rec(1, "2026-01-05", 7.1),
        rec(2, "2026-01-28", 7.3),
        rec(3, "2026-02-02", 7.0),
        rec(4, "2026-02-15", 6.9),
        rec(5, "2026-02-27", null),
        rec(6, "2026-03-08", 7.6),
    )

    @Test
    fun `取中间月份只含该月`() {
        assertEquals(2..4, monthSliceRange(asc, "2026-02"))
    }

    @Test
    fun `首月从 0 开始`() {
        assertEquals(0..1, monthSliceRange(asc, "2026-01"))
    }

    @Test
    fun `末月到末尾结束`() {
        assertEquals(5..5, monthSliceRange(asc, "2026-03"))
    }

    @Test
    fun `空月份返回 null`() {
        assertNull(monthSliceRange(asc, "2025-12"))
        assertNull(monthSliceRange(asc, "2026-04"))
    }

    @Test
    fun `空表返回 null`() {
        assertNull(monthSliceRange(emptyList(), "2026-01"))
    }

    @Test
    fun `跨年相邻月不串`() {
        val cross = listOf(rec(11, "2025-12-30", 7.2), rec(12, "2026-01-03", 7.4))
        assertEquals(0..0, monthSliceRange(cross, "2025-12"))
        assertEquals(1..1, monthSliceRange(cross, "2026-01"))
    }

    @Test
    fun `均值窗口含自身、最多 5 条`() {
        val map = buildRecentAvgMap(asc, 3..4)
        // id4 自身 6.9，往前取 id3、id2、id1，共 4 条
        val (avg4, count4) = map.getValue(4)
        assertEquals(4, count4)
        assertEquals((6.9 + 7.0 + 7.3 + 7.1) / 4, avg4, 1e-9)
        // id5 自身油耗为空，同样往前取到 4 条有效值
        val (avg5, count5) = map.getValue(5)
        assertEquals(4, count5)
        assertEquals((6.9 + 7.0 + 7.3 + 7.1) / 4, avg5, 1e-9)
    }

    @Test
    fun `不足两条不出均值`() {
        // 表里第一条：往前没有历史
        assertTrue(buildRecentAvgMap(asc, 0..0)[1L] == null)
        // 第二条：自身 + 第一条 = 2 条，够
        assertEquals(2, buildRecentAvgMap(asc, 1..1).getValue(2).second)
    }

    @Test
    fun `窗口最多五条不再往旧扩`() {
        val seven = (1..7).map { rec(it.toLong(), "2026-04-%02d".format(it), 6.0 + it / 10.0) }
        val (avg, count) = buildRecentAvgMap(seven, 6..6).getValue(7)
        assertEquals(5, count)
        assertEquals((6.7 + 6.6 + 6.5 + 6.4 + 6.3) / 5, avg, 1e-9)
    }

    @Test
    fun `区间越界不崩`() {
        assertTrue(buildRecentAvgMap(asc, 4..99).keys.containsAll(setOf(5L, 6L)))
        assertTrue(buildRecentAvgMap(emptyList(), 0..0).isEmpty())
    }
}
