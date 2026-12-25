package com.llpop.koil

import com.llpop.koil.data.oil.CrudeOilEstimate
import com.llpop.koil.data.oil.ForecastSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Encoding and decoding of the forecast snapshot.
 *
 * The only reason this code exists is those 2–3 seconds of a cold start: after a process restart the in-memory forecast is gone, and if the snapshot parses
 * wrongly (an extra segment, a missing segment, an empty date string handled wrong), the UI either falls back to "waiting for the network" or shows a fake
 * record with shifted fields — the latter is worse, because the user cannot tell it is wrong.
 */
class ForecastSnapshotTest {

    private fun estimate(
        amount: Double = -934.0,
        source: String = "EIA",
        dataDate: String? = "1998-11-09",
        releaseDate: String? = "1998-11-10",
        sampleDays: Int? = 7,
    ) = CrudeOilEstimate(
        amountPerTon = amount,
        sourceLabel = source,
        dataDate = dataDate,
        sampleDays = sampleDays,
        sourceReleaseDate = releaseDate,
    )

    @Test
    fun `encode then decode restores everything`() {
        val encoded = ForecastSnapshot.encode(estimate())
        val decoded = ForecastSnapshot.decode(encoded, at = 1_000L, now = 2_000L)
        assertEquals(-934.0, decoded!!.amountPerTon, 0.0)
        assertEquals("EIA", decoded.sourceLabel)
        assertEquals("1998-11-09", decoded.dataDate)
        assertEquals("1998-11-10", decoded.sourceReleaseDate)
        assertEquals(7, decoded.sampleDays)
    }

    @Test
    fun `a nullable field encoded as an empty string decodes back to null`() {
        val decoded = ForecastSnapshot.decode(
            ForecastSnapshot.encode(estimate(dataDate = null, releaseDate = null, sampleDays = null)),
            at = 1_000L,
            now = 2_000L,
        )
        assertEquals(-934.0, decoded!!.amountPerTon, 0.0)
        assertNull(decoded.dataDate)
        assertNull(decoded.sourceReleaseDate)
        assertNull(decoded.sampleDays)
    }

    @Test
    fun `a snapshot older than twenty-four hours is discarded`() {
        val encoded = ForecastSnapshot.encode(estimate())
        val at = 1_000L
        assertNull(ForecastSnapshot.decode(encoded, at = at, now = at + ForecastSnapshot.MAX_AGE_MS + 1))
    }

    @Test
    fun `exactly at twenty-four hours is still usable`() {
        val encoded = ForecastSnapshot.encode(estimate())
        val at = 1_000L
        assertEquals(
            -934.0,
            ForecastSnapshot.decode(encoded, at = at, now = at + ForecastSnapshot.MAX_AGE_MS)!!.amountPerTon,
            0.0,
        )
    }

    @Test
    fun `never written or an invalid write time counts as no snapshot`() {
        val encoded = ForecastSnapshot.encode(estimate())
        assertNull(ForecastSnapshot.decode("", at = 1_000L, now = 2_000L))
        assertNull(ForecastSnapshot.decode(encoded, at = 0L, now = 2_000L))
        assertNull(ForecastSnapshot.decode(encoded, at = -1L, now = 2_000L))
    }

    @Test
    fun `too few segments or a non-numeric amount counts as no snapshot`() {
        // one segment short: an old version or a truncated write; rather fall back to waiting for the network than show a shifted field as a date
        assertNull(ForecastSnapshot.decode("-934.0|EIA|1998-11-09|1998-11-10", at = 1_000L, now = 2_000L))
        assertNull(ForecastSnapshot.decode("abc|EIA|1998-11-09|1998-11-10|7", at = 1_000L, now = 2_000L))
        // empty source: the UI uses it to tell "estimate" from "single-day reference", and an empty label reads as a conclusion with no source
        assertNull(ForecastSnapshot.decode("-934.0||1998-11-09|1998-11-10|7", at = 1_000L, now = 2_000L))
    }
}
