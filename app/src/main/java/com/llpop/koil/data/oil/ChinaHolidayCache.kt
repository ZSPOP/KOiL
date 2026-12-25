package com.llpop.koil.data.oil

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantReadWriteLock

/**
 * Per-year raw JSON cache for the chinese-days holiday source.
 *
 * The cache stores the upstream response verbatim so parsing stays identical between online and offline reads.
 * File IO failures are non-fatal: online holiday data must still be returned when the cache cannot be written,
 * and an unreadable cache behaves like a cache miss rather than crashing holiday resolution.
 *
 * Read and write access for the same year is serialized because the file replacement fallback can briefly remove
 * the target or write it directly. Different years use independent locks.
 */
internal class ChinaHolidayCache(directory: File) {

    private val cacheDirectory = directory
    private val locks = ConcurrentHashMap<Int, ReentrantReadWriteLock>()

    fun readRaw(year: Int): String? {
        val readLock = lockFor(year).readLock()
        readLock.lock()
        return try {
            val file = fileFor(year)
            if (!file.isFile) return null
            file.readText(Charsets.UTF_8).takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        } finally {
            readLock.unlock()
        }
    }

    fun writeRaw(year: Int, raw: String) {
        if (raw.isBlank()) return
        val writeLock = lockFor(year).writeLock()
        writeLock.lock()
        try {
            if (!cacheDirectory.exists() && !cacheDirectory.mkdirs()) return

            val target = fileFor(year)
            val temporary = File.createTempFile(target.name, TEMP_SUFFIX, cacheDirectory)
            try {
                temporary.writeText(raw, Charsets.UTF_8)
                if (!temporary.renameTo(target)) {
                    // renameTo can fail when replacing an existing file on some filesystems. Remove the target first,
                    // and fall back to a direct write if the second rename still fails.
                    if (target.exists() && !target.delete()) return
                    if (!temporary.renameTo(target)) {
                        target.writeText(raw, Charsets.UTF_8)
                    }
                }
            } finally {
                if (temporary.exists()) temporary.delete()
            }
        } catch (_: Exception) {
            // Cache writes are best-effort; the parsed online response is already available to the caller.
        } finally {
            writeLock.unlock()
        }
    }

    private fun lockFor(year: Int): ReentrantReadWriteLock =
        locks.computeIfAbsent(year) { ReentrantReadWriteLock() }

    private fun fileFor(year: Int): File =
        File(cacheDirectory, "$FILE_PREFIX$year$FILE_SUFFIX")

    private companion object {
        const val FILE_PREFIX = "china-days-"
        const val FILE_SUFFIX = ".json"
        const val TEMP_SUFFIX = ".tmp"
    }
}
