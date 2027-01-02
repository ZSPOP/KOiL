package com.llpop.koil.data.oil

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The "update failed" notice localizes its argument, so it must receive one of [PriceDbFailure]'s codes and never the
 * upstream's own message. A failed check does not always throw — both live sources failing comes back as
 * `success = false` with a [PriceDbOutcome] — so this mapping is the only thing standing between that path and silence.
 */
class PriceDbOutcomeFailureCodeTest {

    @Test
    fun `both live sources failing maps to the network code`() {
        assertEquals(PriceDbFailure.NETWORK, PriceDbOutcome.FetchFailed("timeout").failureCode())
    }

    @Test
    fun `a thrown check maps to the exception code`() {
        assertEquals(PriceDbFailure.EXCEPTION, PriceDbOutcome.Failed("boom").failureCode())
    }

    @Test
    fun `an upstream message is never passed through as a code`() {
        val raw = "Server said: <html>502 Bad Gateway</html>"
        // The raw detail must not leak into the UI: it would be shown verbatim in three-language builds
        assertEquals(PriceDbFailure.EXCEPTION, PriceDbOutcome.Failed(raw).failureCode())
        assertEquals(PriceDbFailure.NETWORK, PriceDbOutcome.FetchFailed(raw).failureCode())
    }

    @Test
    fun `non failure outcomes carry no failure code`() {
        assertNull(PriceDbOutcome.NoNewRecords.failureCode())
        assertNull(PriceDbOutcome.Busy.failureCode())
        assertNull(PriceDbOutcome.Updated(added = 3, fixed = 0, holding = 0, failedProvinces = 0).failureCode())
        assertNull(PriceDbOutcome.Stranded(date = "1998-12-17", inserted = 1).failureCode())
    }
}
