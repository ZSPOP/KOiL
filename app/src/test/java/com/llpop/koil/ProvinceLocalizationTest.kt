package com.llpop.koil

import com.llpop.koil.data.oil.FuelGrades
import com.llpop.koil.data.oil.Provinces
import com.llpop.koil.ui.component.gradeLabelRes
import com.llpop.koil.ui.component.provinceLabelRes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Display names for provinces / grades resolve through resources.
 *
 * Storage keys are codes (`GD`, `92`); every code must map to a resource-id and the ids must be distinct, otherwise one
 * province or grade would silently borrow another's label in every language.
 */
class ProvinceLocalizationTest {

    @Test
    fun `every province code maps to a distinct resource`() {
        assertEquals(31, Provinces.ALL.size)
        val ids = Provinces.ALL.map { provinceLabelRes(it) }
        assertTrue("province label resourceId 0 found", ids.none { it == 0 })
        assertEquals("duplicate province label resource", ids.size, ids.distinct().size)
    }

    @Test
    fun `every grade code maps to a distinct resource`() {
        val ids = FuelGrades.ALL.map { gradeLabelRes(it) }
        assertTrue("grade label resourceId 0 found", ids.none { it == 0 })
        assertEquals("duplicate grade label resource", ids.size, ids.distinct().size)
    }

    @Test
    fun `unknown codes fall back to the unknown resource`() {
        assertEquals(provinceLabelRes("ZZ"), provinceLabelRes("unknown-code"))
        assertEquals(gradeLabelRes("unknown-grade"), gradeLabelRes("X"))
    }
}
