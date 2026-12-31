package com.llpop.koil.data.oil

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The refresh decision table on its own: every verdict the controller can reach, without a network, a DataStore or a
 * Compose host.
 *
 * Each case corresponds to a concrete way the card used to move backwards or refresh twice: a cached series older than
 * the one on screen, a refetch that still comes back old, a snapshot that is older than the answer, the cold-start
 * resume firing beside the cycle's first run, and an FX retry that keeps polling after the rate is back.
 */
class ForecastRefreshPolicyTest {

    private val onScreen = ForecastRefreshPolicy.Sample("1997-12-18")

    // ---------- First look ----------

    @Test
    fun firstVerdict_olderAnswerAsksForOneRefetch() {
        val verdict = ForecastRefreshPolicy.firstVerdict(ForecastRefreshPolicy.Sample("1997-12-15"), onScreen)
        assertEquals(ForecastRefreshPolicy.Verdict.Refetch, verdict)
    }

    @Test
    fun firstVerdict_sameOrNewerAnswerIsApplied() {
        assertEquals(
            ForecastRefreshPolicy.Verdict.Apply,
            ForecastRefreshPolicy.firstVerdict(ForecastRefreshPolicy.Sample("1997-12-18"), onScreen),
        )
        assertEquals(
            ForecastRefreshPolicy.Verdict.Apply,
            ForecastRefreshPolicy.firstVerdict(ForecastRefreshPolicy.Sample("1997-12-19"), onScreen),
        )
    }

    @Test
    fun firstVerdict_answerWithoutDataDayIsAlwaysApplied() {
        // The single-day reference and every failure carry no data day: nothing to compare, so the card takes them
        assertEquals(
            ForecastRefreshPolicy.Verdict.Apply,
            ForecastRefreshPolicy.firstVerdict(ForecastRefreshPolicy.Sample.NONE, onScreen),
        )
        assertEquals(
            ForecastRefreshPolicy.Verdict.Apply,
            ForecastRefreshPolicy.firstVerdict(ForecastRefreshPolicy.Sample.NONE, ForecastRefreshPolicy.Sample.NONE),
        )
    }

    /**
     * An edited adjustment calendar can shorten the window while the published series stays the same. That answer is
     * new, not stale, so it must reach the card — comparing trading-day counts here used to freeze it for a cycle.
     */
    @Test
    fun firstVerdict_sameDayWithADifferentWindowIsStillApplied() {
        assertEquals(
            ForecastRefreshPolicy.Verdict.Apply,
            ForecastRefreshPolicy.firstVerdict(ForecastRefreshPolicy.Sample("1997-12-18"), onScreen),
        )
    }

    // ---------- Second look ----------

    @Test
    fun retryVerdict_stillOlderIsDiscarded() {
        assertEquals(
            ForecastRefreshPolicy.Verdict.Discard,
            ForecastRefreshPolicy.retryVerdict(ForecastRefreshPolicy.Sample("1997-12-15"), onScreen),
        )
        assertEquals(
            ForecastRefreshPolicy.Verdict.Discard,
            ForecastRefreshPolicy.retryVerdict(ForecastRefreshPolicy.Sample("1997-12-10"), ForecastRefreshPolicy.Sample("1997-12-19")),
        )
    }

    @Test
    fun retryVerdict_incomparableDatesAreAppliedRatherThanDiscarded() {
        // A source without a data day, or a malformed field, can never be proven older: the retry must not drop it
        assertEquals(
            ForecastRefreshPolicy.Verdict.Apply,
            ForecastRefreshPolicy.retryVerdict(ForecastRefreshPolicy.Sample.NONE, onScreen),
        )
        assertEquals(
            ForecastRefreshPolicy.Verdict.Apply,
            ForecastRefreshPolicy.retryVerdict(ForecastRefreshPolicy.Sample("not-a-date"), onScreen),
        )
    }

    @Test
    fun retryVerdict_recoveredAnswerIsApplied() {
        assertEquals(
            ForecastRefreshPolicy.Verdict.Apply,
            ForecastRefreshPolicy.retryVerdict(ForecastRefreshPolicy.Sample("1997-12-18"), onScreen),
        )
        assertEquals(
            ForecastRefreshPolicy.Verdict.Apply,
            ForecastRefreshPolicy.retryVerdict(ForecastRefreshPolicy.Sample("1997-12-19"), onScreen),
        )
    }

    @Test
    fun aRegressionThatSurvivesTheRefetchIsDroppedInsteadOfShownOrRetriedForever() {
        // The whole path: cache answered short → refetch → still short → the controller keeps the card and stops
        val cached = ForecastRefreshPolicy.Sample("1997-12-15")
        assertEquals(ForecastRefreshPolicy.Verdict.Refetch, ForecastRefreshPolicy.firstVerdict(cached, onScreen))
        assertEquals(ForecastRefreshPolicy.Verdict.Discard, ForecastRefreshPolicy.retryVerdict(cached, onScreen))
    }

    // ---------- Snapshot ----------

    @Test
    fun mayPersist_writesOnlyForward() {
        val candidate = ForecastRefreshPolicy.Sample("1997-12-18")
        assertTrue(ForecastRefreshPolicy.mayPersist(candidate, null))
        assertTrue(ForecastRefreshPolicy.mayPersist(candidate, ForecastRefreshPolicy.Sample("1997-12-15")))
        assertTrue(ForecastRefreshPolicy.mayPersist(candidate, ForecastRefreshPolicy.Sample("1997-12-18")))
        assertFalse(ForecastRefreshPolicy.mayPersist(candidate, ForecastRefreshPolicy.Sample("1997-12-19")))
    }

    // ---------- Resume ----------

    @Test
    fun shouldSkipResume_onlySkipsTheColdStartItself() {
        assertTrue(ForecastRefreshPolicy.shouldSkipResume(resumedOnce = false))
        assertFalse(ForecastRefreshPolicy.shouldSkipResume(resumedOnce = true))
    }

    // ---------- FX retry budget ----------

    @Test
    fun mayRetryFx_isBounded() {
        assertTrue(ForecastRefreshPolicy.mayRetryFx(2))
        assertTrue(ForecastRefreshPolicy.mayRetryFx(1))
        assertFalse(ForecastRefreshPolicy.mayRetryFx(0))
        assertFalse(ForecastRefreshPolicy.mayRetryFx(-1))
    }

    // ---------- Save-and-test signal ----------

    @Test
    fun probeSuccess_isIgnoredUntilTheSubscriberHasSeenAValue() {
        // The first emission is whatever an earlier session stored: replaying it is not news.
        assertFalse(ForecastRefreshPolicy.shouldRefreshOnProbeSuccess(null, 1_798_000_000_000L))
        assertFalse(ForecastRefreshPolicy.shouldRefreshOnProbeSuccess(null, 0L))
    }

    @Test
    fun probeSuccess_refreshesOnlyWhenTheStoredTimeActuallyMoves() {
        val at = 1_798_000_000_000L
        assertTrue(ForecastRefreshPolicy.shouldRefreshOnProbeSuccess(0L, at))
        assertTrue(ForecastRefreshPolicy.shouldRefreshOnProbeSuccess(at - 60_000L, at))
        assertFalse(ForecastRefreshPolicy.shouldRefreshOnProbeSuccess(at, at))
    }

    @Test
    fun probeSuccess_neverFiresForADeviceThatHasNotTested() {
        // Nothing written yet: no refresh, or a never-tested device would recompute on every cold start.
        assertFalse(ForecastRefreshPolicy.shouldRefreshOnProbeSuccess(0L, 0L))
    }

    // ---------- Sample ----------

    @Test
    fun sampleOf_readsTheDataDayOffTheEstimate() {
        val estimate = CrudeOilEstimate(
            amountPerTon = -547.0,
            sourceLabel = "EIA",
            dataDate = "1997-12-18",
            sampleDays = 6,
        )
        assertEquals(ForecastRefreshPolicy.Sample("1997-12-18"), ForecastRefreshPolicy.Sample.of(estimate))
        assertEquals(ForecastRefreshPolicy.Sample.NONE, ForecastRefreshPolicy.Sample.of(null))
    }
}
