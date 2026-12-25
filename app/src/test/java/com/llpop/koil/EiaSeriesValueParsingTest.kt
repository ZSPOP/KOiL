package com.llpop.koil

import com.llpop.koil.data.oil.OilPriceNetwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression for the EIA v2 `value` field.
 *
 * The live endpoint returns the price **quoted** — `"value":"83.33"` — while the field used to be declared `Double?` and the
 * client's Json is strict. kotlinx then threw `Expected numeric literal`, the surrounding catch turned that into an empty
 * series, and the forecast card silently degraded to the Tencent single-day reference: no failure anywhere, no hint on
 * screen, and a pull-to-refresh could never fix it because the payload never changed shape.
 *
 * Nothing covered this decode before, because the only entry point was a real HTTP call.
 */
class EiaSeriesValueParsingTest {

    private val network = OilPriceNetwork()

    /** The exact shape observed from api.eia.gov/v2 on 1998-12-19: values quoted, unknown fields present. */
    private val quotedPayload = """
        {"warnings":[{"warning":"incomplete return"}],
         "response":{"total":"10043","dateFormat":"YYYY-MM-DD","frequency":"daily","data":[
           {"period":"1998-12-15","duoarea":"ZEU","area-name":"NA","product":"EPCBRENT",
            "product-name":"UK Brent Crude Oil","process":"PF4","process-name":"Spot Price FOB",
            "series":"RBRTE","series-description":"Europe Brent Spot Price FOB (Dollars per Barrel)",
            "value":"83.33","units":"$/BBL"},
           {"period":"1998-12-12","series":"RBRTE","value":"81.20"},
           {"period":"1998-12-11","series":"RBRTE","value":"82.05"}
         ]}}
    """.trimIndent()

    @Test
    fun `quoted values are read as numbers`() {
        val points = network.parseEiaSeriesBody(quotedPayload)
        assertEquals(listOf(82.05, 81.20, 83.33), points.map { it.second })
    }

    @Test
    fun `points come back ascending by date`() {
        val points = network.parseEiaSeriesBody(quotedPayload)
        assertEquals(listOf("1998-12-11", "1998-12-12", "1998-12-15"), points.map { it.first })
        assertTrue(points.zipWithNext().all { (a, b) -> a.first < b.first })
    }

    /** Older payloads / other deployments sent a bare number; that shape must keep working. */
    @Test
    fun `bare numbers are read as numbers`() {
        val body = """{"response":{"data":[
            {"period":"1998-12-15","value":83.33},
            {"period":"1998-12-12","value":81.2}
        ]}}"""
        assertEquals(listOf(81.2, 83.33), network.parseEiaSeriesBody(body).map { it.second })
    }

    @Test
    fun `non numeric and non positive values are dropped`() {
        val body = """{"response":{"data":[
            {"period":"1998-12-15","value":"N/A"},
            {"period":"1998-12-12","value":null},
            {"period":"1998-12-11","value":"0"},
            {"period":"1998-12-10","value":"-1.5"},
            {"period":"1998-12-09","value":"79.9"}
        ]}}"""
        assertEquals(listOf(79.9), network.parseEiaSeriesBody(body).map { it.second })
    }

    @Test
    fun `short periods are dropped`() {
        val body = """{"response":{"data":[
            {"period":"1998-12","value":"80.0"},
            {"period":"1998-12-15","value":"83.33"}
        ]}}"""
        assertEquals(listOf("1998-12-15" to 83.33), network.parseEiaSeriesBody(body))
    }

    @Test
    fun `an error payload yields nothing instead of throwing`() {
        val body = """{"error":{"code":"API_KEY_MISSING","message":"No api_key was supplied"}}"""
        assertEquals(emptyList<Pair<String, Double>>(), network.parseEiaSeriesBody(body))
    }
}
