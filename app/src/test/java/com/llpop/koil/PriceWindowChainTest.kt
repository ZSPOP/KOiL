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

    private val firstWindow = LocalDate.of(2030, 2, 5)
    private val secondWindow = firstWindow.plusDays(14)
    private val thirdWindow = secondWindow.plusDays(14)
    private val windows = listOf(firstWindow, secondWindow, thirdWindow).map { it.toString() }

    private fun effectiveDate(window: LocalDate): String = window.plusDays(1).toString()

    private fun record(date: String, price: Double, stranded: Boolean = false) =
        KOiLPriceEntity("GD", "92", date, price, "test", false, stranded)

    @Test
    fun `new year effective date still belongs to the previous policy window year`() {
        assertEquals("2030", windowYearFromEffective("2031-01-01"))
        assertEquals("2030", windowYearFromEffective(effectiveDate(firstWindow)))
        assertNull(windowYearFromEffective("not-a-date"))
    }

    @Test
    fun `missing settled windows exclude today future and stored effective dates`() {
        val missing = missingSettledWindowEffectiveDates(
            windowDates = windows,
            storedEffectiveDates = listOf(effectiveDate(secondWindow)),
            today = secondWindow.plusDays(1),
        )

        assertEquals(listOf(effectiveDate(firstWindow)), missing)
    }

    @Test
    fun `offset legacy effective date maps back to its authoritative window`() {
        val mapped = storedWindowDates(
            storedEffectiveDates = listOf(
                secondWindow.plusDays(3).toString(),
                effectiveDate(firstWindow),
            ),
            windowDates = windows,
        )
        val missing = missingSettledWindowEffectiveDates(
            windowDates = windows,
            storedEffectiveDates = listOf(secondWindow.plusDays(3).toString()),
            today = thirdWindow.plusDays(2),
        )

        assertEquals(
            setOf(firstWindow.toString(), secondWindow.toString()),
            mapped,
        )
        assertEquals(
            listOf(effectiveDate(firstWindow), effectiveDate(thirdWindow)),
            missing,
        )
    }

    @Test
    fun `late date after final archived window is accepted only within source lag grace`() {
        val withinGrace = storedWindowDates(
            storedEffectiveDates = listOf(thirdWindow.plusDays(7).toString()),
            windowDates = windows,
        )
        val beyondGrace = storedWindowDates(
            storedEffectiveDates = listOf(thirdWindow.plusDays(8).toString()),
            windowDates = windows,
        )

        assertEquals(setOf(thirdWindow.toString()), withinGrace)
        assertEquals(emptySet<String>(), beyondGrace)
    }

    @Test
    fun `occurred windows use the policy window day rather than future planned dates`() {
        assertEquals(
            listOf(firstWindow.toString()),
            occurredWindowDates(windows, secondWindow),
        )
        assertEquals(
            listOf(firstWindow.toString(), secondWindow.toString()),
            occurredWindowDates(windows, secondWindow.plusDays(1)),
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
        val recoverable = leadingOpeningRecoveryWindows(
            windowDates = windows,
            firstSourceDate = secondWindow.plusDays(3).toString(),
        )

        assertEquals(setOf(firstWindow.toString(), secondWindow.toString()), recoverable)
    }

    @Test
    fun `reconstructed opening stranded window lets the first adjustment count`() {
        val records = listOf(
            record(effectiveDate(firstWindow), 6.73, stranded = true),
            record(effectiveDate(secondWindow), 6.79),
        )

        val agg = computePriceAdjustItems(records, records)

        assertEquals(1, agg.upCount)
        assertEquals(0.06, agg.rise, 1e-9)
        assertEquals(1, records.count { it.isStranded })
    }

    @Test
    fun `an unresolved first adjustment remains unclassified instead of being counted`() {
        val records = listOf(record(effectiveDate(secondWindow), 6.79))

        val agg = computePriceAdjustItems(records, records)

        assertNull(agg.items.single().diff)
        assertEquals(0, agg.upCount)
        assertEquals(0.0, agg.rise, 1e-9)
    }
}
