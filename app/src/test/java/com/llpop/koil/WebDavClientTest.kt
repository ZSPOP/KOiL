package com.llpop.koil.data.sync

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * `ensureCollection`'s directory-creation behaviour (M-03):
 * - 409 = the parent directory is missing, so the ancestors must be created level by level before uploading;
 * - 405 = already exists, upload directly;
 * - auth failure (401) throws a clear exception at once, without entering the creation loop;
 * - after creation it still fails (409) throws an exception carrying the status code and does not PUT.
 */
class WebDavClientTest {

    private class Recorder {
        val methods = mutableListOf<String>()
        val paths = mutableListOf<String>()
        val counts = mutableMapOf<String, Int>()

        fun mkcolCount(): List<String> =
            paths.filterIndexed { i, _ -> methods[i] == "MKCOL" }
    }

    /** Builds a client with an injected MockEngine; mkcolHandler returns the status code by (path, which MKCOL on that path) */
    private fun makeClient(
        mkcolHandler: (path: String, nth: Int) -> HttpStatusCode,
        putStatus: HttpStatusCode = HttpStatusCode.Created,
        onPut: (headers: Map<String, String>) -> Unit = {},
    ): Pair<WebDavClient, Recorder> {
        val rec = Recorder()
        val engine = MockEngine { request ->
            rec.methods.add(request.method.value)
            rec.paths.add(request.url.encodedPath)
            when {
                request.method.value == "MKCOL" -> {
                    val nth = rec.counts.merge(request.url.encodedPath, 1, Int::plus)!!
                    respond("", mkcolHandler(request.url.encodedPath, nth))
                }
                request.method == HttpMethod.Put -> {
                    onPut(request.headers.entries().associate { it.key to (it.value.firstOrNull() ?: "") })
                    respond("", putStatus)
                }
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        return WebDavClient(engine) to rec
    }

    private val dirUrl = "https://dav.example.com/dav/a/b/"
    private val fileName = "backup.json"

    /** Nested path: the first MKCOL returns 409 → one creation MKCOL each for /dav, /dav/a, /dav/a/b, then the PUT succeeds */
    @Test
    fun `on 409 for a nested path it creates ancestors level by level then uploads`() = runBlocking {
        val (client, rec) = makeClient(mkcolHandler = { path, nth ->
            when {
                // the first MKCOL on the whole path: a missing parent returns 409
                path == "/dav/a/b" && nth == 1 -> HttpStatusCode.Conflict
                else -> HttpStatusCode.Created
            }
        })
        client.upload(dirUrl, fileName, "{}", "u", "p", cloudExists = false)

        // the first whole-path try + a creation per level (/dav, /dav/a, /dav/a/b)
        assertEquals(listOf("/dav/a/b", "/dav", "/dav/a", "/dav/a/b"), rec.mkcolCount())
        assertEquals(1, rec.methods.count { it == "PUT" })
    }

    /** Directory already exists (405) → one MKCOL only, then upload directly with no creation requests */
    @Test
    fun `on 405 for an existing directory it uploads directly`() = runBlocking {
        val (client, rec) = makeClient(mkcolHandler = { _, _ -> HttpStatusCode.MethodNotAllowed })
        client.upload(dirUrl, fileName, "{}", "u", "p", cloudExists = false)

        assertEquals(listOf("/dav/a/b"), rec.mkcolCount())
        assertEquals(1, rec.methods.count { it == "PUT" })
    }

    /** After creation the final level still returns 409 → throw an exception carrying the status code, no PUT */
    @Test
    fun `when it still returns 409 after creation it throws`() = runBlocking {
        val (client, rec) = makeClient(mkcolHandler = { _, _ -> HttpStatusCode.Conflict })
        try {
            client.upload(dirUrl, fileName, "{}", "u", "p", cloudExists = false)
            fail("should throw IllegalStateException")
        } catch (e: IllegalStateException) {
            assertTrue("the exception should carry the status code: ${e.message}", e.message!!.contains("409"))
        }
        assertEquals(0, rec.methods.count { it == "PUT" })
    }

    /** Auth failure (401) → throw a clear exception at once, without entering the creation loop */
    @Test
    fun `on a 401 auth failure it throws at once`() = runBlocking {
        val (client, rec) = makeClient(mkcolHandler = { _, _ -> HttpStatusCode.Unauthorized })
        try {
            client.upload(dirUrl, fileName, "{}", "u", "p", cloudExists = false)
            fail("should throw IllegalStateException")
        } catch (e: IllegalStateException) {
            assertTrue("the exception should carry the denied key with the status code: ${e.message}", e.message == "webdav:mkdir_denied:401")
        }
        // only the first MKCOL, with no per-level creation request
        assertEquals(1, rec.methods.count { it == "MKCOL" })
        assertEquals(0, rec.methods.count { it == "PUT" })
    }

    /** A successful upload carries the Basic auth header and If-None-Match (the cloud has no file case) */
    @Test
    fun `the upload carries auth and If-None-Match headers`() = runBlocking {
        var sawAuth = false
        var sawIfNoneMatch = false
        val (client, _) = makeClient(
            mkcolHandler = { _, _ -> HttpStatusCode.MethodNotAllowed },
            onPut = { headers ->
                sawAuth = headers["Authorization"]?.startsWith("Basic ") == true
                sawIfNoneMatch = headers["If-None-Match"] == "*"
            },
        )
        client.upload(dirUrl, fileName, "{}", "u", "p", cloudExists = false)
        assertTrue("the PUT should carry the Basic auth header", sawAuth)
        assertTrue("the first upload should carry If-None-Match: *", sawIfNoneMatch)
    }
}
