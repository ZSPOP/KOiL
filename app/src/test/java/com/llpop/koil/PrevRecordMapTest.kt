package com.llpop.koil

import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.domain.logic.RecordWithDerived
import com.llpop.koil.domain.logic.buildPrevRecordMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The "each record → its predecessor in ascending order" map.
 *
 * This table feeds the month-over-month comparison, the date chain and the mileage interval at once, so one wrong entry distorts a whole run of numbers;
 * above all the monthly detail page's first entry has to reach into the previous month, the only point where it branches off from the records page.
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
            province = "\u5E7F\u4E1C",
            source = null,
        ),
    )

    @Test
    fun `an empty list gives an empty map`() {
        assertTrue(buildPrevRecordMap(emptyList()).isEmpty())
    }

    @Test
    fun `rebuilt from the whole table, the first entry has no predecessor`() {
        // descending: id 3 is the newest
        val map = buildPrevRecordMap(listOf(rec(3, "2026-03-10"), rec(2, "2026-02-10"), rec(1, "2026-01-10")))
        // every entry maps to an older one: the newest 3 chains to 2, 2 to 1, and the oldest 1 has no predecessor
        assertEquals(2L, map.getValue(3).record.id)
        assertEquals(1L, map.getValue(2).record.id)
        assertEquals(2, map.size)
        assertNull(map[1L])
    }

    @Test
    fun `the first entry of a monthly slice points at the previous month's last entry`() {
        val lastMonth = rec(1, "2026-01-20")
        val map = buildPrevRecordMap(
            recordsDesc = listOf(rec(4, "2026-02-18"), rec(3, "2026-02-05")),
            previousBeforeFirst = lastMonth,
        )
        assertEquals(1L, map.getValue(3).record.id)
        assertEquals(3L, map.getValue(4).record.id)
    }

    @Test
    fun `a single-entry slice with a predecessor still chains up`() {
        val map = buildPrevRecordMap(
            recordsDesc = listOf(rec(9, "2026-02-01")),
            previousBeforeFirst = rec(8, "2026-01-30"),
        )
        assertEquals(8L, map.getValue(9).record.id)
    }

    @Test
    fun `a single-entry slice without a predecessor is empty`() {
        assertTrue(buildPrevRecordMap(listOf(rec(9, "2026-01-01"))).isEmpty())
    }

    @Test
    fun `several same-day entries chain in the order passed in`() {
        // two back-entries on one day: in the descending list the later-entered comes first, and the chain must follow the list order, not guess by id
        val map = buildPrevRecordMap(listOf(rec(7, "2026-03-01"), rec(6, "2026-03-01")))
        assertEquals(6L, map.getValue(7).record.id)
        assertEquals(1, map.size)
    }
}
