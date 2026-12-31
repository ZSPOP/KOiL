package com.llpop.koil.data.oil

/**
 * The decision table behind one forecast refresh, extracted from the controller so every branch can be unit-tested
 * without a network, a DataStore or a Compose host.
 *
 * The controller used to fold four separate decisions into one method: whether a fetched answer is too old to show,
 * whether to drop the series cache and ask again, whether to keep the answer of that second attempt, and whether to
 * write it to the snapshot. Each of them compares two values, so they live here as pure functions and the controller
 * only wires them to the state and the disk.
 */
internal object ForecastRefreshPolicy {

    /** What an answer says about its own age: the data day it was computed through, null when it carries none. */
    data class Sample(val dataDate: String?) {
        companion object {
            /** The single-day reference and every failure carry no data day: nothing to compare, never older. */
            val NONE = Sample(null)

            fun of(estimate: CrudeOilEstimate?): Sample = Sample(estimate?.dataDate)
        }
    }

    /** What to do with one fetched answer. */
    enum class Verdict {
        /** New enough — show it. */
        Apply,

        /** Older than what the card already shows — drop the series cache and ask once more. */
        Refetch,

        /** Older even after the refetch — keep the card exactly as it is. */
        Discard,
    }

    /**
     * First look at a fetched answer, before any retry.
     *
     * A regression is not thrown away immediately: the usual cause is the estimator's one-hour series cache answering
     * with an older data day than the card already holds, and the same request made again after
     * [CrudeOilEstimator.invalidateEiaCache] returns the full series. Only the second failure is conclusive.
     */
    fun firstVerdict(candidate: Sample, onScreen: Sample): Verdict =
        if (ForecastFreshness.isOlderDataDate(candidate.dataDate, onScreen.dataDate)) Verdict.Refetch else Verdict.Apply

    /** Second look, taken after the cache was dropped and the series fetched again. A retry never repeats. */
    fun retryVerdict(candidate: Sample, onScreen: Sample): Verdict =
        if (ForecastFreshness.isOlderDataDate(candidate.dataDate, onScreen.dataDate)) Verdict.Discard else Verdict.Apply

    /** The stored snapshot only moves forward; without this one regressed answer would poison every following cold start. */
    fun mayPersist(candidate: Sample, stored: Sample?): Boolean =
        stored == null || !ForecastFreshness.isOlderDataDate(candidate.dataDate, stored.dataDate)

    /**
     * The first foreground resume is the cold start itself, which the periodic cycle's first run already answers.
     * Refreshing there as well would send the same request twice within a second.
     */
    fun shouldSkipResume(resumedOnce: Boolean): Boolean = !resumedOnce

    /**
     * Whether a successful "save and test" should force a refresh on its own.
     *
     * [previous] is null until the subscriber has seen its first value, which is whatever an earlier session stored;
     * replaying that must not look like news. A stored 0 means no test has ever succeeded, so the first success still
     * counts as a change while a device that never tested stays silent.
     */
    fun shouldRefreshOnProbeSuccess(previous: Long?, current: Long): Boolean =
        previous != null && current > 0L && current != previous

    /** A missing exchange rate is retried a bounded number of times, so an offline device does not poll forever. */
    fun mayRetryFx(retriesLeft: Int): Boolean = retriesLeft > 0
}
