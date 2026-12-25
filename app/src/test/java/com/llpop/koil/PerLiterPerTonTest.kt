package com.llpop.koil

import com.llpop.koil.ui.screen.add.perLiterPerTon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The density basis of yuan/tonne → yuan/litre.
 *
 * This conversion is shared by four paths (snapshot restore, background refresh, manual grade switch, automatic grade following),
 * but only the first three went through it before while the two automatic paths left the equivalent on the old grade, so the density values are pinned separately.
 */
class PerLiterPerTonTest {

    private val delta = 1e-9

    @Test
    fun `gasoline converts at 1316 litres per tonne`() {
        assertEquals(0.13, perLiterPerTon(170.0, "92"), delta)
        assertEquals(0.13, perLiterPerTon(170.0, "95"), delta)
        assertEquals(0.13, perLiterPerTon(170.0, "98"), delta)
    }

    @Test
    fun `diesel converts at 1205 litres per tonne`() {
        assertEquals(0.14, perLiterPerTon(170.0, "0"), delta)
    }

    @Test
    fun `the equivalent grows after switching to diesel`() {
        assertTrue(perLiterPerTon(170.0, "0") > perLiterPerTon(170.0, "92"))
    }

    @Test
    fun `two decimals are kept with rounding`() {
        // 345 / 1316 = 0.26215... → 0.26
        assertEquals(0.26, perLiterPerTon(345.0, "92"), delta)
        // -934 / 1316 = -0.70972... → -0.71
        assertEquals(-0.71, perLiterPerTon(-934.0, "92"), delta)
    }
}
