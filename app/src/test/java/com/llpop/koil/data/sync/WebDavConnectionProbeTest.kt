package com.llpop.koil.data.sync

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `checkConnection` must judge the answer, not merely the final status code after a redirect.
 *
 * The KDoc is explicit that a 3xx "may be a login page or an ordinary web page and must not count as a successful
 * connection", while the implementation only looked at `resp.status` — and the shared client follows redirects
 * (OkHttp's default), so a URL that 302s to a login page returning 200 was scored as connected. These cases pin the
 * WebDAV signature instead: a real PROPFIND answer is 207, or at least carries a `DAV` header.
 */
class WebDavConnectionProbeTest {

    private val dirUrl = "https://dav.example.com/dav/KOiL/"

    private fun clientWith(
        status: HttpStatusCode,
        dav: String? = null,
    ): WebDavClient {
        val engine = MockEngine { _ ->
            val headers = mutableListOf<Pair<String, List<String>>>(
                HttpHeaders.ContentType to listOf("text/html"),
            )
            if (dav != null) headers += "DAV" to listOf(dav)
            respond("", status, headersOf(*headers.toTypedArray()))
        }
        return WebDavClient(engine)
    }

    /** The failing shape: the first request is answered with a redirect, and the target is an ordinary page */
    private fun redirectingClient(loginStatus: HttpStatusCode, davOnLogin: String? = null): WebDavClient {
        val engine = MockEngine { request ->
            val headers = mutableListOf<Pair<String, List<String>>>(
                HttpHeaders.ContentType to listOf("text/html"),
            )
            if (davOnLogin != null) headers += "DAV" to listOf(davOnLogin)
            if (request.url.encodedPath.endsWith("/login")) {
                respond("", loginStatus, headersOf(*headers.toTypedArray()))
            } else {
                respond(
                    "",
                    HttpStatusCode.Found,
                    headersOf(
                        HttpHeaders.ContentType to listOf("text/html"),
                        HttpHeaders.Location to listOf("https://dav.example.com/login"),
                    ),
                )
            }
        }
        return WebDavClient(engine)
    }

    @Test
    fun `a 207 multi status answer counts as connected`() = runBlocking {
        assertTrue(
            clientWith(HttpStatusCode.MultiStatus, dav = "1, 2").checkConnection(dirUrl, "u", "p"),
        )
    }

    @Test
    fun `a plain 200 page is not a WebDAV answer`() = runBlocking {
        assertFalse(clientWith(HttpStatusCode.OK).checkConnection(dirUrl, "u", "p"))
        assertTrue(
            "a server that answers 200 and declares DAV is still WebDAV",
            clientWith(HttpStatusCode.OK, dav = "1").checkConnection(dirUrl, "u", "p"),
        )
    }

    @Test
    fun `a redirect that lands on a login page is not a connection`() = runBlocking {
        // 302 -> 200 with no DAV header: the redirect is followed, so the final status alone would say "connected"
        assertFalse(redirectingClient(HttpStatusCode.OK).checkConnection(dirUrl, "u", "p"))
    }

    @Test
    fun `a 3xx itself never counts`() = runBlocking {
        // MockEngine answers the redirect as-is (the follow happens inside OkHttp in production), so this pins the code
        // path that sees a 3xx: it is neither a plain 2xx nor a directory state, and must be rejected.
        assertFalse(
            redirectingClient(HttpStatusCode.OK, davOnLogin = "1").checkConnection(dirUrl, "u", "p"),
        )
    }

    @Test
    fun `a missing directory still counts, the auth did pass`() = runBlocking {
        assertTrue(clientWith(HttpStatusCode.NotFound).checkConnection(dirUrl, "u", "p"))
        assertTrue(clientWith(HttpStatusCode.Conflict).checkConnection(dirUrl, "u", "p"))
    }

    @Test
    fun `wrong credentials are never a connection`() = runBlocking {
        assertFalse(clientWith(HttpStatusCode.Unauthorized).checkConnection(dirUrl, "u", "p"))
        assertFalse(clientWith(HttpStatusCode.Forbidden).checkConnection(dirUrl, "u", "p"))
    }
}
