package com.llpop.koil.data.oil

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChinaHolidayCacheNetworkTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val holidayJson = """
        {
          "holidays": {
            "1999-01-01": "New Year"
          },
          "workdays": {}
        }
    """.trimIndent()

    private val olderHolidayJson = """
        {
          "holidays": {
            "1998-12-31": "Old cached holiday"
          },
          "workdays": {}
        }
    """.trimIndent()

    @Test
    fun `successful remote payload is cached verbatim`() = runBlocking {
        val cache = ChinaHolidayCache(temporaryFolder.root)
        val network = OilPriceNetwork(
            holidayCache = cache,
            httpEngine = MockEngine { respond(holidayJson, HttpStatusCode.OK) },
        )

        val result = network.fetchChinaHolidaysOrNull(TEST_YEAR)

        assertEquals(setOf("1999-01-01"), result?.holidayDates)
        assertEquals(holidayJson, cache.readRaw(TEST_YEAR))
    }

    @Test
    fun `failed remote sources fall back to cached payload`() = runBlocking {
        val cache = ChinaHolidayCache(temporaryFolder.root)
        cache.writeRaw(TEST_YEAR, holidayJson)
        val network = OilPriceNetwork(
            holidayCache = cache,
            httpEngine = MockEngine { respond("", HttpStatusCode.InternalServerError) },
        )

        val result = network.fetchChinaHolidaysOrNull(TEST_YEAR)

        assertEquals(setOf("1999-01-01"), result?.holidayDates)
    }

    @Test
    fun `successful remote payload replaces stale cache`() = runBlocking {
        val cache = ChinaHolidayCache(temporaryFolder.root)
        cache.writeRaw(TEST_YEAR, olderHolidayJson)
        val network = OilPriceNetwork(
            holidayCache = cache,
            httpEngine = MockEngine { respond(holidayJson, HttpStatusCode.OK) },
        )

        val result = network.fetchChinaHolidaysOrNull(TEST_YEAR)

        assertEquals(setOf("1999-01-01"), result?.holidayDates)
        assertEquals(holidayJson, cache.readRaw(TEST_YEAR))
    }

    @Test
    fun `corrupt cache is treated as a miss when remote sources fail`() = runBlocking {
        val cache = ChinaHolidayCache(temporaryFolder.root)
        cache.writeRaw(TEST_YEAR, "{broken-json")
        val network = OilPriceNetwork(
            holidayCache = cache,
            httpEngine = MockEngine { respond("", HttpStatusCode.InternalServerError) },
        )

        assertNull(network.fetchChinaHolidaysOrNull(TEST_YEAR))
    }

    @Test
    fun `missing cache returns null when remote sources fail`() = runBlocking {
        val cache = ChinaHolidayCache(temporaryFolder.root)
        val network = OilPriceNetwork(
            holidayCache = cache,
            httpEngine = MockEngine { respond("", HttpStatusCode.InternalServerError) },
        )

        assertNull(network.fetchChinaHolidaysOrNull(TEST_YEAR))
        assertTrue(temporaryFolder.root.listFiles().isNullOrEmpty())
    }

    private companion object {
        const val TEST_YEAR = 1999
    }
}
