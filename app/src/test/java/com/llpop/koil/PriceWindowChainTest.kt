package com.llpop.koil

import com.llpop.koil.data.local.entity.KOiLPriceEntity
import com.llpop.koil.data.oil.firstValidHeldPrice
import com.llpop.koil.data.oil.leadingOpeningRecoveryWindows
import com.llpop.koil.data.oil.missingSettledWindowEffectiveDates
import com.llpop.koil.data.oil.occurredWindowDates
import com.llpop.koil.data.oil.reverseOpeningHeldPrice
import com.llpop.koil.data.oil.storedWindowDates
import com.llpop.koil.data.oil.windowYearFromEffective
import com.llpop.koil.ui.screen.settings.computePriceAdjustItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class PriceWindowChainTest {

    private fun record(date: String, price: Double, stranded: Boolean = false) =
        KOiLPriceEntity("GD", "92", date, price, "test", false, stranded)

    @Test
    fun `new year effective date still belongs to the previous policy window year`() {
        assertEquals("2026", windowYearFromEffective("2027-01-01"))
        assertEquals("2026", windowYearFromEffective("2026-12-25"))
        assertNull(windowYearFromEffective("not-a-date"))
    }

    @Test
    fun `missing settled windows exclude today future and stored effective dates`() {
        val missing = missingSettledWindowEffectiveDates(
            windowDates = listOf("2026-01-06", "2026-01-20", "2026-02-03"),
            storedEffectiveDates = listOf("2026-01-21"),
            today = LocalDate.of(2026, 1, 21),
        )

        assertEquals(listOf("2026-01-07"), missing)
    }

    @Test
    fun `offset legacy effective date maps back to its authoritative window`() {
        val windows = listOf("2026-01-06", "2026-01-20", "2026-02-03")

        val mapped = storedWindowDates(
            listOf("2026-01-23", "2026-01-07", "2026-02-20"),
            windows,
        )
        val missing = missingSettledWindowEffectiveDates(
            windowDates = windows,
            storedEffectiveDates = listOf("2026-01-23"),
            today = LocalDate.of(2026, 2, 5),
        )

        assertEquals(setOf("2026-01-06", "2026-01-20"), mapped)
        assertEquals(listOf("2026-01-07", "2026-02-04"), missing)
    }

    @Test
    fun `occurred windows use the policy window day rather than future planned dates`() {
        val windows = listOf("2026-01-06", "2026-01-20", "2026-02-03")

        assertEquals(
            listOf("2026-01-06"),
            occurredWindowDates(windows, LocalDate.of(2026, 1, 20)),
        )
        assertEquals(
            listOf("2026-01-06", "2026-01-20"),
            occurredWindowDates(windows, LocalDate.of(2026, 1, 21)),
        )
    }

    @Test
    fun `held price fallback skips invalid source and opening values`() {
        assertEquals(6.73, firstValidHeldPrice(null, -1.0, 6.73))
        assertEquals(6.79, firstValidHeldPrice(6.79, 6.73, 6.70))
        assertNull(firstValidHeldPrice(null, 0.0, Double.NaN))
    }

    @Test
    fun `opening held price is reversed only from a valid signed source change`() {
        assertEquals(6.73, reverseOpeningHeldPrice(6.79, 0.06)!!, 1e-9)
        assertEquals(6.85, reverseOpeningHeldPrice(6.79, -0.06)!!, 1e-9)
        assertNull(reverseOpeningHeldPrice(6.79, null))
        assertNull(reverseOpeningHeldPrice(null, 0.06))
        assertNull(reverseOpeningHeldPrice(0.04, 0.06))
    }

    @Test
    fun `opening recovery does not copy one baseline across many unknown early windows`() {
        val windows = listOf("2026-01-06", "2026-01-20", "2026-02-03")

        val recoverable = leadingOpeningRecoveryWindows(windows, "2026-01-23")

        assertEquals(setOf("2026-01-06", "2026-01-20"), recoverable)
    }

    @Test
    fun `reconstructed opening stranded window lets the first adjustment count`() {
        val records = listOf(
            record("2026-01-07", 6.73, stranded = true),
            record("2026-01-21", 6.79),
        )

        val agg = computePriceAdjustItems(records, records)

        assertEquals(1, agg.upCount)
        assertEquals(0.06, agg.rise, 1e-9)
        assertEquals(1, records.count { it.isStranded })
    }

    @Test
    fun `an unresolved first adjustment remains unclassified instead of being counted`() {
        val records = listOf(record("2026-01-21", 6.79))

        val agg = computePriceAdjustItems(records, records)

        assertNull(agg.items.single().diff)
        assertEquals(0, agg.upCount)
        assertEquals(0.0, agg.rise, 1e-9)
    }
}
