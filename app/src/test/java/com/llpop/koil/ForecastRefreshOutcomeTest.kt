package com.llpop.koil

import com.llpop.koil.data.oil.CrudeOilEstimate
import com.llpop.koil.data.oil.SingleDayReason
import com.llpop.koil.data.oil.SourceCodes
import com.llpop.koil.ui.screen.add.ForecastRefreshOutcome
import com.llpop.koil.ui.screen.add.forecastRefreshOutcome
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The refresh notice's classification table.
 *
 * The regression this pins down: the single-day path carries no data date, so a table that only compared dates could
 * never call it anything but "already up to date" — an EIA timeout that fell back to Tencent was reported as "nothing
 * newer" while the card had swapped a window magnitude for a live single-day direction.
 */
class ForecastRefreshOutcomeTest {

    private fun eia(amount: Double, date: String?) =
        CrudeOilEstimate(amountPerTon = amount, sourceLabel = "EIA", dataDate = date, sampleDays = 10)

    private fun tencent(amount: Double, reason: SingleDayReason = SingleDayReason.EIA_UNREACHABLE) =
        CrudeOilEstimate(
            amountPerTon = amount,
            sourceLabel = SourceCodes.TENCENT,
            dataDate = null,
            singleDayReason = reason,
        )

    @Test
    fun `no estimate at all is a failure`() {
        assertEquals(
            ForecastRefreshOutcome.Failed,
            forecastRefreshOutcome(null, eiaEnabled = true, previousSource = "EIA", previousDataDate = "1998-12-17"),
        )
    }

    @Test
    fun `eia timeout falling back to tencent is reported as degraded, not as nothing new`() {
        assertEquals(
            ForecastRefreshOutcome.Degraded,
            forecastRefreshOutcome(tencent(24.0), eiaEnabled = true, previousSource = "EIA", previousDataDate = "1998-12-17"),
        )
    }

    @Test
    fun `an empty round is its own notice, the source answered and must not be blamed`() {
        assertEquals(
            ForecastRefreshOutcome.WindowEmpty,
            forecastRefreshOutcome(
                tencent(24.0, SingleDayReason.WINDOW_EMPTY),
                eiaEnabled = true,
                previousSource = "EIA",
                previousDataDate = "1998-12-17",
            ),
        )
    }

    @Test
    fun `first load degraded the same way is still reported, a fresh install cannot compare dates either`() {
        assertEquals(
            ForecastRefreshOutcome.Degraded,
            forecastRefreshOutcome(tencent(24.0), eiaEnabled = true, previousSource = null, previousDataDate = null),
        )
    }

    @Test
    fun `tencent on purpose is a live refresh, never already up to date`() {
        assertEquals(
            ForecastRefreshOutcome.LiveRefreshed,
            forecastRefreshOutcome(tencent(24.0), eiaEnabled = false, previousSource = SourceCodes.TENCENT, previousDataDate = null),
        )
    }

    @Test
    fun `same eia source on the same trading day is the one real already up to date`() {
        assertEquals(
            ForecastRefreshOutcome.Unchanged,
            forecastRefreshOutcome(eia(18.0, "1998-12-17"), eiaEnabled = true, previousSource = "EIA", previousDataDate = "1998-12-17"),
        )
    }

    @Test
    fun `eia moving one trading day forward is an update`() {
        assertEquals(
            ForecastRefreshOutcome.Updated,
            forecastRefreshOutcome(eia(18.0, "1998-12-18"), eiaEnabled = true, previousSource = "EIA", previousDataDate = "1998-12-17"),
        )
    }

    @Test
    fun `recovering from tencent back to eia is an update even when the date has not moved`() {
        assertEquals(
            ForecastRefreshOutcome.Updated,
            forecastRefreshOutcome(eia(18.0, "1998-12-17"), eiaEnabled = true, previousSource = SourceCodes.TENCENT, previousDataDate = null),
        )
    }

    @Test
    fun `same date from a different source is not already up to date`() {
        assertEquals(
            ForecastRefreshOutcome.Updated,
            forecastRefreshOutcome(eia(18.0, "1998-12-17"), eiaEnabled = true, previousSource = null, previousDataDate = "1998-12-17"),
        )
    }
}
