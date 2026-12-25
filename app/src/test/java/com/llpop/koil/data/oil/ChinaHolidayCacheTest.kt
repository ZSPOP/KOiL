package com.llpop.koil.data.oil

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ChinaHolidayCacheTest {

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

    @Test
    fun `write to a path blocked by a file does not throw and remains a cache miss`() {
        val blockedDirectory = temporaryFolder.newFile("not-a-directory")
        val cache = ChinaHolidayCache(blockedDirectory)

        cache.writeRaw(TEST_YEAR, holidayJson)

        assertNull(cache.readRaw(TEST_YEAR))
    }

    @Test
    fun `write replacement blocked by a non empty directory does not throw`() {
        val cache = ChinaHolidayCache(temporaryFolder.root)
        val target = File(temporaryFolder.root, "china-days-$TEST_YEAR.json").apply { mkdirs() }
        File(target, "unexpected-child").writeText("keep")

        cache.writeRaw(TEST_YEAR, holidayJson)

        assertNull(cache.readRaw(TEST_YEAR))
        assertTrue(File(target, "unexpected-child").exists())
    }

    @Test
    fun `directory cache entry is treated as a miss`() {
        File(temporaryFolder.root, "china-days-$TEST_YEAR.json").mkdirs()
        val cache = ChinaHolidayCache(temporaryFolder.root)

        assertNull(cache.readRaw(TEST_YEAR))
    }

    @Test
    fun `blank payload is not written`() {
        val cache = ChinaHolidayCache(temporaryFolder.root)

        cache.writeRaw(TEST_YEAR, "   ")

        assertTrue(temporaryFolder.root.listFiles().isNullOrEmpty())
    }

    @Test
    fun `concurrent writes for one year always publish one complete payload`() = runBlocking {
        val cache = ChinaHolidayCache(temporaryFolder.root)
        val payloads = holidayPayloads()

        coroutineScope {
            payloads.forEach { payload ->
                launch(Dispatchers.IO) {
                    cache.writeRaw(TEST_YEAR, payload)
                }
            }
        }

        val raw = cache.readRaw(TEST_YEAR)
        assertTrue(raw in payloads)
    }

    @Test
    fun `concurrent reads never observe a missing or partial payload during replacement`() = runBlocking {
        val cache = ChinaHolidayCache(temporaryFolder.root)
        cache.writeRaw(TEST_YEAR, holidayJson)
        val payloads = holidayPayloads()
        val completePayloads = payloads + holidayJson

        coroutineScope {
            payloads.forEach { payload ->
                launch(Dispatchers.IO) {
                    repeat(WRITE_ITERATIONS) {
                        cache.writeRaw(TEST_YEAR, payload)
                    }
                }
            }
            repeat(READER_COUNT) {
                launch(Dispatchers.IO) {
                    repeat(READ_ITERATIONS) {
                        val raw = cache.readRaw(TEST_YEAR)
                        assertTrue(raw in completePayloads)
                    }
                }
            }
        }
    }

    private fun holidayPayloads(): List<String> =
        (0 until WRITER_COUNT).map { index ->
            holidayJson.replace("New Year", "New Year $index")
        }

    private companion object {
        const val TEST_YEAR = 1999
        const val WRITER_COUNT = 32
        const val WRITE_ITERATIONS = 5
        const val READER_COUNT = 16
        const val READ_ITERATIONS = 20
    }
}
