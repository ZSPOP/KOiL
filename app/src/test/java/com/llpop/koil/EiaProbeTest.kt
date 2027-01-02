package com.llpop.koil

import com.llpop.koil.data.oil.EiaProbe
import com.llpop.koil.data.oil.EiaProbeStatus
import com.llpop.koil.ui.screen.EiaRowStatus
import com.llpop.koil.ui.screen.eiaRowStatusOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The settings row states a verdict about a remote endpoint, so both halves are pinned here:
 * the persisted form must survive a round trip (a broken decoder shows "untested" forever), and the
 * precedence must stay deliberate — "off" beating a stale "connected", "no key" beating an old success.
 */
class EiaProbeTest {

    @Test
    fun `encode and decode round trip with the full payload`() {
        val probe = EiaProbe(EiaProbeStatus.OK, 1_767_225_600_000L, "1998-12-15", 3)
        val decoded = EiaProbe.decode(probe.encode())
        assertEquals(probe, decoded)
    }

    @Test
    fun `encode and decode round trip with the optional fields missing`() {
        val probe = EiaProbe(EiaProbeStatus.REJECTED, 1_767_225_600_000L)
        val decoded = EiaProbe.decode(probe.encode())
        assertEquals(probe, decoded)
        assertNull(decoded?.dataDate)
        assertNull(decoded?.sampleDays)
    }

    @Test
    fun `increment diagnostics survive a round trip`() {
        val probe = EiaProbe(
            EiaProbeStatus.OK, 1L, "1998-12-15", 3,
            incHttp = 200, incPoints = 6,
            incReleaseRaw = "1998-12-15", incReleaseValidated = "1998-12-15",
        )
        assertEquals(probe, EiaProbe.decode(probe.encode()))
    }

    @Test
    fun `old four-segment snapshot decodes with increment fields null`() {
        val decoded = EiaProbe.decode("OK|123|1998-12-15|3")
        assertEquals(EiaProbeStatus.OK, decoded?.status)
        assertNull(decoded?.incHttp)
        assertNull(decoded?.incPoints)
        assertNull(decoded?.incReleaseRaw)
        assertNull(decoded?.incReleaseValidated)
    }

    @Test
    fun `decode rejects garbage instead of inventing a state`() {
        assertNull(EiaProbe.decode(""))
        assertNull(EiaProbe.decode("OK|123"))
        assertNull(EiaProbe.decode("NOPE|123||"))
        assertNull(EiaProbe.decode("OK|not-a-number||"))
    }

    @Test
    fun `off outranks a stale success`() {
        val stale = EiaProbe(EiaProbeStatus.OK, 1L, "1998-12-15", 3)
        assertEquals(EiaRowStatus.DISABLED, eiaRowStatusOf(enabled = false, keySet = true, probe = stale))
    }

    @Test
    fun `no key outranks an old success`() {
        val stale = EiaProbe(EiaProbeStatus.OK, 1L, "1998-12-15", 3)
        assertEquals(EiaRowStatus.UNSET, eiaRowStatusOf(enabled = true, keySet = false, probe = stale))
    }

    @Test
    fun `never probed reads as untested rather than as a failure`() {
        assertEquals(EiaRowStatus.UNTESTED, eiaRowStatusOf(enabled = true, keySet = true, probe = null))
    }

    @Test
    fun `each recorded status maps to its own word`() {
        assertEquals(
            EiaRowStatus.CONNECTED,
            eiaRowStatusOf(true, true, EiaProbe(EiaProbeStatus.OK, 1L)),
        )
        assertEquals(
            EiaRowStatus.REFUSED,
            eiaRowStatusOf(true, true, EiaProbe(EiaProbeStatus.REJECTED, 1L)),
        )
        assertEquals(
            EiaRowStatus.TIMEOUT,
            eiaRowStatusOf(true, true, EiaProbe(EiaProbeStatus.FAILED, 1L)),
        )
    }
}
