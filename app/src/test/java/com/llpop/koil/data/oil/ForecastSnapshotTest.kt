package com.llpop.koil.data.oil

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The snapshot is what a cold start shows before any network answer arrives, so it has to survive its own format shrinking.
 *
 * The format lost the rolled-back window date. Ordinary six-part rows without a stand-in date still parse, while a row
 * that explicitly substituted an earlier window must not be restored as the current round.
 */
class ForecastSnapshotTest {

    private val estimate = CrudeOilEstimate(
        amountPerTon = -547.0,
        sourceLabel = "EIA",
        dataDate = "1997-12-18",
        sampleDays = 6,
        sourceReleaseDate = "1997-12-20",
    )

    @Test
    fun encodeDecode_roundTripsEveryField() {
        val encoded = ForecastSnapshot.encode(estimate)

        val decoded = ForecastSnapshot.decode(encoded, at = 1_000L, now = 2_000L)

        assertEquals(estimate, decoded)
    }

    @Test
    fun encodeDecode_keepsNullsAsNulls() {
        val bare = CrudeOilEstimate(amountPerTon = 12.0, sourceLabel = "Tencent")

        val decoded = ForecastSnapshot.decode(ForecastSnapshot.encode(bare), at = 1_000L, now = 2_000L)

        assertEquals(bare, decoded)
        assertNull(decoded?.dataDate)
    }

    @Test
    fun decode_rejectsASixPartStandInRowFromTheRolledBackBuild() {
        // The non-blank sixth part marks an earlier round substituted for an empty current window.
        val legacyStandIn = "-547.0|EIA|1997-12-18|1997-12-20|6|1997-12-11"

        assertNull(ForecastSnapshot.decode(legacyStandIn, at = 1_000L, now = 2_000L))
    }

    @Test
    fun decode_acceptsAnOrdinarySixPartRowWithoutAStandInDate() {
        // The sixth field existed on every row, but only stand-in estimates wrote a date into it.
        val ordinaryLegacy = "-547.0|EIA|1997-12-18|1997-12-20|6|"

        val decoded = ForecastSnapshot.decode(ordinaryLegacy, at = 1_000L, now = 2_000L)

        assertEquals(estimate, decoded)
    }

    @Test
    fun encode_writesFivePartsSoTheDroppedFieldNeverComesBack() {
        assertEquals(5, ForecastSnapshot.encode(estimate).split("|").size)
    }

    @Test
    fun decode_rejectsExpiredAndMalformedSnapshots() {
        val encoded = ForecastSnapshot.encode(estimate)

        // Older than the validity window: an app left unopened must not pop an old number
        assertNull(ForecastSnapshot.decode(encoded, at = 1_000L, now = 1_000L + ForecastSnapshot.MAX_AGE_MS + 1))
        // Never written
        assertNull(ForecastSnapshot.decode(encoded, at = 0L, now = 2_000L))
        assertNull(ForecastSnapshot.decode("", at = 1_000L, now = 2_000L))
        // Too few parts, blank source, non-numeric amount
        assertNull(ForecastSnapshot.decode("12.0|EIA|1997-12-18", at = 1_000L, now = 2_000L))
        assertNull(ForecastSnapshot.decode("12.0||1997-12-18||", at = 1_000L, now = 2_000L))
        assertNull(ForecastSnapshot.decode("abc|EIA|1997-12-18||", at = 1_000L, now = 2_000L))
    }
}
