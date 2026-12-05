package com.llpop.koil

import com.llpop.koil.data.spend.isMonthReportDue
import com.llpop.koil.data.spend.monthKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 月报触发判定的边界回归。
 *
 * 这类"一个月只跑一次"的逻辑一旦判错，要等一整月才会被发现：
 * 判早了会推到上上月，判晚了整月静默。所以把时钟钉死把边界全跑一遍。
 */
class MonthReportDueTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0) =
        LocalDateTime.of(year, month, day, hour, minute).atZone(zone)

    @Test
    fun `1号8点前不发`() {
        assertFalse(isMonthReportDue(at(2026, 1, 1, 7, 59), ""))
    }

    @Test
    fun `1号8点整开始发`() {
        assertTrue(isMonthReportDue(at(2026, 1, 1, 8, 0), ""))
    }

    @Test
    fun `同月已发过不重复`() {
        // 12月月报已在1号发过，5号再触发不该再发
        assertFalse(isMonthReportDue(at(2026, 1, 5, 9, 0), "2025-12"))
    }

    @Test
    fun `跨年算去年12月`() {
        // 已发过 11 月，1月1日要发的是 2025-12
        assertTrue(isMonthReportDue(at(2026, 1, 1, 8, 0), "2025-11"))
    }

    @Test
    fun `月中首次启动也补发上月`() {
        // 12月5日装好 App：上月是 11 月，从未发过 → 应该补发
        assertTrue(isMonthReportDue(at(2026, 12, 5, 21, 30), ""))
    }

    @Test
    fun `月标记跨年单调`() {
        assertEquals("2025-12", monthKey(LocalDate.of(2025, 12, 31)))
        assertEquals("2026-01", monthKey(LocalDate.of(2026, 1, 1)))
    }
}
