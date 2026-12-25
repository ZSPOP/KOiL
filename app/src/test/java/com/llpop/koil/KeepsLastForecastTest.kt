package com.llpop.koil

import com.llpop.koil.data.oil.CrudeOilEstimate
import com.llpop.koil.data.oil.CrudeOilEstimator.EstimateOutcome
import com.llpop.koil.data.oil.KOiLUsdCnyRateSnapshot
import com.llpop.koil.data.oil.KOiLUsdCnyRateSource
import com.llpop.koil.ui.screen.add.keepsLastForecast
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Whether a failed refresh keeps the magnitude already on screen.
 *
 * The regression this pins down: a momentary failure used to overwrite `forecastAmount` with null, so the card blanked
 * out — indistinguishable from "this province has no data at all" — and a number that was correct when it was taken was
 * thrown away for nothing.
 */
class KeepsLastForecastTest {

    private val snapshot = KOiLUsdCnyRateSnapshot(
        month = "1998-12",
        rate = 7.1,
        sampleDays = 18,
        dataThrough = "1998-12-19",
        fallbackMonth = "1998-12",
        fallbackRate = 7.1,
        fetchedAt = 0L,
        source = KOiLUsdCnyRateSource.SDMX,
    )

    @Test
    fun `both sources failing keeps the value on screen`() {
        assertTrue(keepsLastForecast(18.0, EstimateOutcome.Unavailable))
    }

    @Test
    fun `an unobtainable fx rate keeps the value on screen`() {
        assertTrue(keepsLastForecast(-12.0, EstimateOutcome.FxUnavailable))
    }

    @Test
    fun `nothing to keep before the first success`() {
        assertFalse(keepsLastForecast(null, EstimateOutcome.Unavailable))
        assertFalse(keepsLastForecast(null, EstimateOutcome.FxUnavailable))
    }

    @Test
    fun `an accumulating window clears instead, it has its own state and wording`() {
        assertFalse(keepsLastForecast(18.0, EstimateOutcome.Accumulating(0)))
    }

    @Test
    fun `a success replaces the value, there is nothing to keep`() {
        val fresh = CrudeOilEstimate(amountPerTon = 21.0, sourceLabel = "EIA", dataDate = "1998-12-18", sampleDays = 10)
        assertFalse(keepsLastForecast(18.0, EstimateOutcome.Success(fresh, snapshot)))
    }
}
