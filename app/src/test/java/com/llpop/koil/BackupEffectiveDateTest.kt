package com.llpop.koil

import com.llpop.koil.ui.screen.settings.isValidEffectiveDate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 备份里油价库的生效日校验：只放行可解析的 ISO 日期。 */
class BackupEffectiveDateTest {

    @Test
    fun acceptsIsoDate() {
        assertTrue(isValidEffectiveDate("2026-12-10"))
        assertTrue(isValidEffectiveDate("2024-02-29"))
    }

    @Test
    fun rejectsInvalidMonthOrDay() {
        assertFalse(isValidEffectiveDate("2026-13-10"))
        assertFalse(isValidEffectiveDate("2026-02-30"))
        assertFalse(isValidEffectiveDate("2025-02-29"))
    }

    @Test
    fun rejectsMalformed() {
        assertFalse(isValidEffectiveDate("2026-1-5"))
        assertFalse(isValidEffectiveDate("20261210"))
        assertFalse(isValidEffectiveDate(""))
        assertFalse(isValidEffectiveDate("unknown"))
    }
}
