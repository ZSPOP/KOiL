package com.llpop.koil.data.oil

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The forecast chain's freshness rules: an answer older than the one on screen must never replace it, and an older
 * answer must never overwrite a snapshot that a newer one already wrote.
 *
 * Every case here stands for a real path the same estimate can travel: a fresh request, the estimator's one-hour series
 * cache, a failed re-fetch reusing the last good series, and the disk snapshot restored on a cold start.
 */
class ForecastFreshnessTest {

    @Test
    fun isOlderDataDate_shorterSeriesIsOlder() {
        assertTrue(ForecastFreshness.isOlderDataDate("1997-12-15", "1997-12-18"))
    }

    @Test
    fun isOlderDataDate_longerSeriesIsNotOlder() {
        assertFalse(ForecastFreshness.isOlderDataDate("1997-12-18", "1997-12-15"))
    }

    @Test
    fun isOlderDataDate_sameDayIsNotOlder() {
        assertFalse(ForecastFreshness.isOlderDataDate("1997-12-18", "1997-12-18"))
    }

    @Test
    fun isOlderDataDate_comparesAcrossMonthAndYear() {
        assertTrue(ForecastFreshness.isOlderDataDate("1997-11-30", "1997-12-01"))
        assertTrue(ForecastFreshness.isOlderDataDate("1997-12-31", "1998-01-01"))
        assertFalse(ForecastFreshness.isOlderDataDate("1998-01-01", "1997-12-31"))
    }

    @Test
    fun isOlderDataDate_missingDateIsNotOlder() {
        // The single-day reference source carries no data day at all: it must never be rejected as "older"
        assertFalse(ForecastFreshness.isOlderDataDate(null, "1997-12-18"))
        assertFalse(ForecastFreshness.isOlderDataDate("1997-12-15", null))
        assertFalse(ForecastFreshness.isOlderDataDate(null, null))
    }

    @Test
    fun isOlderDataDate_malformedDateIsNotOlder() {
        // An unparsable field must not freeze the card on its old value, so it is treated as incomparable
        assertFalse(ForecastFreshness.isOlderDataDate("1997/12/15", "1997-12-18"))
        assertFalse(ForecastFreshness.isOlderDataDate("1997-12-15", "12-18"))
        assertFalse(ForecastFreshness.isOlderDataDate("", "1997-12-18"))
    }
}
