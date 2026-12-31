package com.llpop.koil.data.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ReceiptVerifierTest {

    private fun lines(raw: String): List<String> =
        OcrTextNormalizer.normalize(
            Regex("""\\u([0-9a-fA-F]{4})""").replace(raw) { match ->
                match.groupValues[1].toInt(16).toChar().toString()
            }
        )

    @Test
    fun theHongyuanTicketMultipliesOut() {
        val verified = ReceiptVerifier.verify(
            lines(
                """
                \u5b8f\u8fdc\u52a0\u6cb9\u7ad9
                2026-12-28 08:15
                \u6d41\u6c34\u53f7 2026122808153
                95#\u6c7d\u6cb9
                \u5355\u4ef7 7.85
                \u6570\u91cf 32.45L
                \u91d1\u989d 254.73
                \u5fae\u4fe1\u652f\u4ed8
                \u603b\u91cc\u7a0b 42158 km
                """.trimIndent()
            )
        )

        assertNotNull(verified)
        assertEquals(7.85, verified!!.unitPrice, 0.001)
        assertEquals(32.45, verified.volume, 0.001)
        assertEquals(254.73, verified.amount, 0.001)
    }

    @Test
    fun theYuehaiTicketMultipliesOut() {
        val verified = ReceiptVerifier.verify(
            lines(
                """
                \u7ca4\u6d77\u80fd\u6e90\u4e09\u4e61\u7ad9
                2026-12-30 21:05
                \u6d41\u6c34\u53f7 2026123021057
                98#\u6c7d\u6cb9 \u5355\u4ef7 8.96
                \u6570\u91cf 40.00L \u91d1\u989d 358.40
                """.trimIndent()
            )
        )

        assertNotNull(verified)
        assertEquals(8.96, verified!!.unitPrice, 0.001)
        assertEquals(40.00, verified.volume, 0.001)
        assertEquals(358.40, verified.amount, 0.001)
    }

    @Test
    fun theChangtongTicketMultipliesOut() {
        val verified = ReceiptVerifier.verify(
            lines(
                """
                \u957f\u901a\u77f3\u6cb9\u57ce\u4e1c\u7ad9
                2026-12-29 18:42
                92#\u6c7d\u6cb9
                \u5355\u4ef7 7.52
                \u6570\u91cf 28.60L
                \u91d1\u989d 215.07
                """.trimIndent()
            )
        )

        assertNotNull(verified)
        assertEquals(7.52, verified!!.unitPrice, 0.001)
        assertEquals(28.60, verified.volume, 0.001)
        assertEquals(215.07, verified.amount, 0.001)
    }

    @Test
    fun aMisreadDigitLeavesTheTicketUnverified() {
        // 32.45 read as 3245: the multiplication no longer closes, so nothing may be filled in.
        val verified = ReceiptVerifier.verify(
            lines(
                """
                \u5355\u4ef7 7.85
                \u6570\u91cf 3245L
                \u91d1\u989d 254.73
                """.trimIndent()
            )
        )

        assertNull(verified)
    }

    @Test
    fun aTicketWithoutAPriceIsNotVerified() {
        val verified = ReceiptVerifier.verify(
            lines(
                """
                92#(\u53f7\u67aa)
                \u6570\u91cf 39.76L
                \u8ba2\u5355\u91d1\u989d 311.00
                """.trimIndent()
            )
        )

        assertNull(verified)
    }

    @Test
    fun theEvidenceShowsTheArithmetic() {
        val verified = ReceiptVerifier.Verified(8.96, 40.00, 358.40)

        assertEquals("8.96 x 40.00 = 358.40", verified.evidence())
    }
}
