package com.llpop.koil

import com.llpop.koil.ui.screen.settings.isValidEffectiveDate
import com.llpop.koil.ui.screen.settings.isValidPriceGrade
import com.llpop.koil.ui.screen.settings.isValidPriceValue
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

/** 备份里油价库的油号校验：库里存的是中文标签，不是 "92" 这种键。 */
class BackupPriceGradeTest {

    @Test
    fun acceptsStoredLabels() {
        listOf("92号汽油", "95号汽油", "98号汽油", "0号柴油").forEach {
            assertTrue(it, isValidPriceGrade(it))
        }
    }

    @Test
    fun rejectsSettingsKeys() {
        // 设置里的 defaultGrade 是键形式；这些值出现在油价行里说明文件被手改坏了
        listOf("92", "95", "98", "0").forEach {
            assertFalse(it, isValidPriceGrade(it))
        }
    }

    @Test
    fun rejectsJunk() {
        assertFalse(isValidPriceGrade(""))
        assertFalse(isValidPriceGrade("汽油"))
        assertFalse(isValidPriceGrade("null"))
    }
}

/** 备份里油价的价格区间：0 是库内合法形态（源缺价），负值与异常值仍拒收。 */
class BackupPriceValueTest {

    @Test
    fun acceptsZeroAndNormal() {
        assertTrue(isValidPriceValue(0.0))
        assertTrue(isValidPriceValue(6.31))
        assertTrue(isValidPriceValue(99.0))
    }

    @Test
    fun rejectsNegativeAndOutOfRange() {
        assertFalse(isValidPriceValue(-0.01))
        assertFalse(isValidPriceValue(-6.3))
        assertFalse(isValidPriceValue(99.5))
        assertFalse(isValidPriceValue(Double.NaN))
        assertFalse(isValidPriceValue(Double.POSITIVE_INFINITY))
    }
}
