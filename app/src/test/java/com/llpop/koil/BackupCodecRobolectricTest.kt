package com.llpop.koil

import com.llpop.koil.data.local.entity.KOiLRecordEntity
import com.llpop.koil.data.sync.BackupCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * BackupCodec uses Android's org.json, and the android.jar in plain JVM unit tests is only a stub.
 * Robolectric provides the real org.json implementation, which is what lets us verify NaN/Infinity and explicit null behaviour.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class BackupCodecRobolectricTest {

    private fun rec(actual: Double, payable: Double, oilPrice: Double?) = KOiLRecordEntity(
        reoilDate = "2026-03-01",
        mileage = 1000.0,
        oilAmount = 40.0,
        payableAmount = payable,
        actualAmount = actual,
        oilPrice = oilPrice,
        oilGrade = "92",
        province = "\u5E7F\u4E1C",
        source = "entry_page",
    )

    @Test
    fun `non-finite values do not fail serialization of the whole backup`() {
        val bad = rec(
            actual = Double.POSITIVE_INFINITY,
            payable = Double.NaN,
            oilPrice = Double.NEGATIVE_INFINITY,
        )
        val json = BackupCodec.buildBackup(listOf(bad), "test")
        assertTrue(json.contains("\"actualAmount\":null"))
        // the restore side skips that row by the common validation instead of writing Infinity back locally
        val parsed = BackupCodec.parse(json)
        assertEquals(0, parsed.records.size)
    }

    @Test
    fun `an explicit null optional field is still null after restore, not the string null`() {
        val json = """
            {"records":[{
              "date":"2026-03-01","mileage":1000,"oilAmount":40,
              "payableAmount":300,"actualAmount":300,
              "oilPrice":null,"oilGrade":null,"province":null,"source":null
            }]}
        """.trimIndent()
        val parsed = BackupCodec.parse(json)
        assertEquals(1, parsed.records.size)
        val r = parsed.records.single()
        assertNull(r.oilPrice)
        assertNull(r.oilGrade)
        assertNull(r.province)
        assertNull(r.source)
    }

    @Test
    fun `a missing source field still uses the cloud sync default`() {
        val json = """
            {"records":[{
              "date":"2026-03-01","mileage":1000,"oilAmount":40,
              "payableAmount":300,"actualAmount":300
            }]}
        """.trimIndent()
        val parsed = BackupCodec.parse(json)
        assertEquals("cloud_sync", parsed.records.single().source)
    }

    /** oilPrice parsing follows the uniform optNullableDouble discipline — missing / explicit null / 0 / negative all become null, valid values are kept */
    @Test
    fun `oilPrice parsing returns null for a missing value, null and non-positive values`() {
        val rec = """
            {"date":"%s","mileage":1000,"oilAmount":40,
             "payableAmount":300,"actualAmount":300%s}
        """.trimIndent()
        val json = """
            {"records":[
              ${rec.format("2026-03-01", ", \"oilPrice\":3.50")},
              ${rec.format("2026-03-02", "")},
              ${rec.format("2026-03-03", ", \"oilPrice\":null")},
              ${rec.format("2026-03-04", ", \"oilPrice\":0")},
              ${rec.format("2026-03-05", ", \"oilPrice\":-2.5")},
              ${rec.format("2026-03-06", ", \"oilPrice\":\"null\"")}
            ]}
        """.trimIndent()
        val parsed = BackupCodec.parse(json)
        assertEquals(6, parsed.records.size)
        assertEquals(
            listOf(3.50, null, null, null, null, null),
            parsed.records.map { it.oilPrice },
        )
    }
}
