package com.llpop.koil

import com.llpop.koil.data.oil.ForecastDirection
import com.llpop.koil.data.oil.forecastDirection
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The stranded judgement (official basis: no adjustment this round when the magnitude is below 50 yuan per tonne).
 *
 * This decision's significance is not the algorithm but that it is the only gate blocking "expected down about 0 yuan/tonne":
 * when the magnitude comes out as 0 or 47 and the UI says straight out "up 47 yuan/tonne", the user expects a change while the notice says "no change".
 * That is how the genuinely stranded rounds out of 25 arise, so the boundary must be pinned.
 */
class ForecastDirectionTest {

    @Test
    fun `a magnitude below fifty yuan per tonne is judged stranded`() {
        assertEquals(ForecastDirection.STRANDED, forecastDirection(0.0))
        assertEquals(ForecastDirection.STRANDED, forecastDirection(49.9))
        assertEquals(ForecastDirection.STRANDED, forecastDirection(-49.9))
        assertEquals(ForecastDirection.STRANDED, forecastDirection(47.0))
        assertEquals(ForecastDirection.STRANDED, forecastDirection(-47.0))
        assertEquals(ForecastDirection.STRANDED, forecastDirection(1e-6))
    }

    @Test
    fun `exactly fifty yuan per tonne is an adjustment, not stranded`() {
        // the official wording is "below 50 yuan per tonne means no adjustment" → 50 is an adjustment, the boundary is strictly less
        assertEquals(ForecastDirection.UP, forecastDirection(50.0))
        assertEquals(ForecastDirection.DOWN, forecastDirection(-50.0))
    }

    @Test
    fun `above the threshold the direction decides`() {
        assertEquals(ForecastDirection.UP, forecastDirection(170.0))
        assertEquals(ForecastDirection.DOWN, forecastDirection(-170.0))
        assertEquals(ForecastDirection.UP, forecastDirection(580.7))
        assertEquals(ForecastDirection.DOWN, forecastDirection(-580.7))
    }

    @Test
    fun `the threshold is injectable so the basis can change`() {
        assertEquals(ForecastDirection.STRANDED, forecastDirection(80.0, threshold = 100.0))
        assertEquals(ForecastDirection.UP, forecastDirection(80.0, threshold = 50.0))
    }
}
