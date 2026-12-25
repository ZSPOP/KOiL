package com.llpop.koil

import com.llpop.koil.data.oil.ForecastAdvice.DIRECTION_ONLY
import com.llpop.koil.data.oil.ForecastAdvice.FILL_AFTER_DROP
import com.llpop.koil.data.oil.ForecastAdvice.FILL_EARLY
import com.llpop.koil.data.oil.ForecastAdvice.NONE
import com.llpop.koil.data.oil.ForecastAdvice.STRANDED
import com.llpop.koil.data.oil.SourceCodes
import com.llpop.koil.data.oil.forecastAdvice
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The card head's pill, decided by [forecastAdvice] so the rule is testable without composing the card.
 *
 * The bug this pins: the single-day source used to fall through to the same up / down branches as the mechanism source, so a
 * one-day tick of 8 CNY/tonne produced "1-day ref.: up about 8 ¥/ton" plus the most prominent element on the card, "Suggest
 * filling up soon", while the official 50 CNY/tonne stranded line said the round would not move at all.
 */
class ForecastAdviceTest {

    @Test
    fun `no number means no pill`() {
        assertEquals(NONE, forecastAdvice(null, null))
        assertEquals(NONE, forecastAdvice(SourceCodes.TENCENT, null))
        assertEquals(NONE, forecastAdvice("EIA", null))
    }

    @Test
    fun `a small single-day rise makes no claim about the round`() {
        // 8 CNY/tonne is an ordinary daily tick: the mechanism source would call it STRANDED, the single-day source must stay silent
        assertEquals(DIRECTION_ONLY, forecastAdvice(SourceCodes.TENCENT, 8.0))
    }

    @Test
    fun `a small single-day fall makes no claim either`() {
        assertEquals(DIRECTION_ONLY, forecastAdvice(SourceCodes.TENCENT, -8.0))
    }

    @Test
    fun `a large single-day move is still only a direction`() {
        // The single-day number is never compared against the stranded line, so magnitude does not promote it to an advice
        assertEquals(DIRECTION_ONLY, forecastAdvice(SourceCodes.TENCENT, 300.0))
        assertEquals(DIRECTION_ONLY, forecastAdvice(SourceCodes.TENCENT, -300.0))
    }

    @Test
    fun `the stranding line belongs to the mechanism source`() {
        assertEquals(STRANDED, forecastAdvice("EIA", 8.0))
        assertEquals(STRANDED, forecastAdvice("EIA", -8.0))
        assertEquals(STRANDED, forecastAdvice("EIA", 49.9))
    }

    @Test
    fun `exactly fifty is an adjustment, not stranded`() {
        // Official wording: below 50 no adjustment, so 50 itself adjusts
        assertEquals(FILL_EARLY, forecastAdvice("EIA", 50.0))
        assertEquals(FILL_AFTER_DROP, forecastAdvice("EIA", -50.0))
    }

    @Test
    fun `the mechanism source keeps both directions`() {
        assertEquals(FILL_EARLY, forecastAdvice("EIA", 400.0))
        assertEquals(FILL_AFTER_DROP, forecastAdvice("EIA", -400.0))
    }

    @Test
    fun `an unknown source is treated as a window estimate, never as a daily tick`() {
        // SourceCodes is the only writer, but a null / unrecognised label must not silently become "direction only"
        assertEquals(FILL_EARLY, forecastAdvice(null, 400.0))
        assertEquals(STRANDED, forecastAdvice(null, 8.0))
        assertEquals(FILL_AFTER_DROP, forecastAdvice("eia", -400.0))
    }
}
