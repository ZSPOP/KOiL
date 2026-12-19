package com.llpop.koil.data.sync

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.get
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.ContentType
import java.util.Base64
import com.llpop.koil.data.net.KOiLHttpClient

/** The cloud snapshot was rewritten by another device before the push: the caller must re-pull, merge and retry */
class WebDavConflictException : IllegalStateException("WebDAV precondition failed (412): cloud snapshot changed")

/** The cloud file's content and ETag; a null content means there is no cloud file yet */
data class CloudSnapshot(val content: String?, val etag: String?)

/**
 * The outcome of a connection probe. [ok] is the old true/false answer; [authDenied] separates "the server refused these
 * credentials" (401/403, permanent until the config changes) from "unreachable / not WebDAV" (may recover on its own).
 * Only the first kind may switch cloud sync off.
 */
data class ConnectionCheck(
    val ok: Boolean,
    val authDenied: Boolean = false,
    val statusCode: Int = 0,
)

/**
 * WebDAV transport client (Jianguoyun's dav.jianguoyun.com is standard WebDAV; self-hosted Nextcloud and compatible services work too).
 * - Auth: Basic Auth (account + app password, the app password is requested separately from Jianguoyun)
 * - Upload: MKCOL the directory (405 already exists is ignored; 409 = parent missing, created level by level) → a conditional PUT; If-Match when an ETag exists,
 *   If-None-Match: * when there is no cloud file yet, and a 412 from the server raises [WebDavConflictException]
 * - Download: GET, returning the ETag for the upload's precondition; 404 = no cloud backup yet
 * 15s timeout (the oil-price network uses 8s; large JSON uploads/downloads are relaxed).
 */
class WebDavClient(engine: HttpClientEngine? = null) {

    companion object {
        const val TIMEOUT_MS = 15000L
    }

    // The engine only exists so tests can inject a MockEngine; production callers always use the no-arg constructor and behaviour is unchanged
    private val client: HttpClient by lazy {
        KOiLHttpClient.create(TIMEOUT_MS, engine)
    }

    /** Directory URL (e.g. https://dav.jianguoyun.com/dav/KOiL/) joined with the file name to form the full target URL */
    private fun targetUrl(dirUrl: String, fileName: String): String {
        val base = dirUrl.trim().let {
            if (it.endsWith("/")) it else "$it/"
        }
        return base + fileName
    }

    private fun authHeader(username: String, password: String): String {
        val raw = "$username:$password".toByteArray(Charsets.UTF_8)
        val token = Base64.getEncoder().encodeToString(raw)
        return "Basic $token"
    }

    private suspend fun mkcol(url: String, auth: String): Int =
        client.request(url) {
            method = HttpMethod("MKCOL")
            header(HttpHeaders.Authorization, auth)
        }.status.value

    /** MKCOL's "acceptable" codes: 2xx = created, 405 = already exists. 409 = parent missing, **not accepted**, left to the caller to fill in level by level; 3xx not accepted, it means a wrong URL or a login redirect */
    private fun acceptableMkcol(code: Int): Boolean =
        code in 200..299 || code == 405

    /**
     * Makes sure the target directory exists.
     *
     * WebDAV's MKCOL creates **one level** only and returns 409 when the parent is missing. With a user-entered nested path
     * (e.g. `.../dav/a/b/KOiL/`) a single MKCOL on the last level fails and the following PUT returns 404/409,
     * leaving the user with a generic failure. Here a 409 fills in the ancestor directories level by level.
     */
    private suspend fun ensureCollection(dirUrl: String, auth: String) {
        val base = dirUrl.trim().let { if (it.endsWith("/")) it.dropLast(1) else it }
        val code = mkcol(base, auth)
        if (acceptableMkcol(code)) return
        if (code == 401 || code == 403) {
            throw IllegalStateException("webdav:mkdir_denied:$code")
        }
        if (code != 409) throw IllegalStateException("webdav:mkdir_failed:$code")

        // 409: the parent directory is missing. MKCOL level by level (root to target); the last level's status code decides success.
        val uri = runCatching { java.net.URI(base) }.getOrNull()
            ?: throw IllegalStateException("webdav:url_invalid")
        val authority = uri.rawAuthority ?: throw IllegalStateException("webdav:url_no_host")
        val segments = (uri.rawPath ?: "").split('/').filter { it.isNotBlank() }
        if (segments.isEmpty()) throw IllegalStateException("webdav:url_no_path")
        var lastCode = code
        for (i in segments.indices) {
            val path = segments.take(i + 1).joinToString("/", prefix = "/")
            lastCode = mkcol("${uri.scheme}://$authority$path", auth)
            // An auth/permission error on an intermediate level is reported at once; the last level goes through the unified verdict below
            if (i < segments.lastIndex && (lastCode == 401 || lastCode == 403)) {
                throw IllegalStateException("webdav:mkdir_denied:$lastCode")
            }
        }
        if (!acceptableMkcol(lastCode)) {
            throw IllegalStateException("webdav:mkdir_failed:$lastCode")
        }
    }

    /**
     * Uploads the full snapshot.
     * [cloudExists] / [expectedEtag] describe the cloud state read before this push:
     * - no cloud file yet → If-None-Match: *, preventing two devices' first uploads from overwriting each other;
     * - a cloud file with an ETag → If-Match, preventing the later writer of two sequential pushes from overwriting the whole package;
     * - a cloud file without an ETag from the server → no precondition (some WebDAV implementations do this),
     *   and the caller's "merge before push" then guarantees no record is lost.
     * A 412 from the server raises [WebDavConflictException], and the caller re-pulls, merges and retries.
     */
    suspend fun upload(
        dirUrl: String,
        fileName: String,
        content: String,
        username: String,
        password: String,
        expectedEtag: String? = null,
        cloudExists: Boolean = true,
    ) {
        val auth = authHeader(username, password)
        // Make sure the directory exists first: MKCOL creates a single level, so a 409 fills in the parents level by level (a failure passes the status code into the exception message)
        ensureCollection(dirUrl, auth)
        val resp = client.put(targetUrl(dirUrl, fileName)) {
            header(HttpHeaders.Authorization, auth)
            contentType(ContentType.Application.Json)
            when {
                !cloudExists -> header(HttpHeaders.IfNoneMatch, "*")
                !expectedEtag.isNullOrBlank() -> header(HttpHeaders.IfMatch, expectedEtag)
            }
            setBody(content)
        }
        if (resp.status == HttpStatusCode.PreconditionFailed) throw WebDavConflictException()
        // 2xx (200/201/204) counts as success; an auth failure (401/403) raises an explicit exception.
        // 401/403 gets its own key: the settings switch turns itself off on a credentials failure, and "io" cannot tell
        // "wrong password" apart from "server hiccup".
        val code = resp.status.value
        if (code !in 200..299) {
            if (code == 401 || code == 403) throw IllegalStateException("webdav:auth_denied:$code")
            error("WebDAV upload failed: HTTP $code")
        }
    }

    /** Downloads the snapshot. Returns null when the cloud has no file (404); raises on auth/network failure */
    suspend fun download(dirUrl: String, fileName: String, username: String, password: String): String? =
        downloadWithMeta(dirUrl, fileName, username, password).content

    /** Downloads the snapshot with its ETag, for the upload's If-Match precondition */
    suspend fun downloadWithMeta(
        dirUrl: String,
        fileName: String,
        username: String,
        password: String,
    ): CloudSnapshot {
        val auth = authHeader(username, password)
        val resp = client.get(targetUrl(dirUrl, fileName)) {
            header(HttpHeaders.Authorization, auth)
        }
        return when {
            resp.status == HttpStatusCode.NotFound -> CloudSnapshot(null, null)
            resp.status.value in 200..299 -> CloudSnapshot(
                resp.bodyAsText(),
                resp.headers[HttpHeaders.ETag]?.takeIf { it.isNotBlank() },
            )
            resp.status.value == 401 || resp.status.value == 403 ->
                throw IllegalStateException("webdav:auth_denied:${resp.status.value}")
            else -> error("WebDAV download failed: HTTP ${resp.status.value}")
        }
    }

    /**
     * Connection test (the settings page's "save and test connection"):
     * sends PROPFIND (Depth: 0) to the directory root; auth passes → 207 (or 404 = directory not created yet but auth OK, it is created on backup),
     * 401/403 = wrong account or app password; any other exception goes to the caller.
     *
     * Verdict basis: a **WebDAV signature** plus the accepted status classes.
     *
     * The status code alone is not enough. `207` is unmistakably WebDAV, but an ordinary web page answers `200` just as
     * willingly — a login page, a homepage, a redirect target — so "2xx counts" showed "connected" for a URL that is not
     * a WebDAV endpoint at all, and the user only found out when a real backup failed. A 200 therefore counts only when
     * the response declares `DAV`; 404/409 still count as "directory missing / exists, auth passed" (that is the state a
     * brand-new account is in, and it is not a wrong-URL symptom).
     *
     * Redirects are deliberately not turned off: the client is shared by every WebDAV operation, and Jianguoyun's entry
     * points legitimately answer with a 30x. A followed redirect lands on whatever it lands on, and that target now has to
     * carry the WebDAV signature like any other answer.
     */
    suspend fun checkConnection(dirUrl: String, username: String, password: String): Boolean =
        checkConnectionDetailed(dirUrl, username, password).ok

    /**
     * The probe again, keeping **why** it failed. A plain Boolean collapsed "the server rejected these credentials"
     * (401/403) into the same `false` as "unreachable", so the caller could not tell the two apart — and the cloud-sync
     * switch stayed on after the user saved a wrong account/password, because nothing treated it as a credentials
     * rejection. Rejection is permanent until the config changes; a network blip is not.
     */
    suspend fun checkConnectionDetailed(
        dirUrl: String,
        username: String,
        password: String,
    ): ConnectionCheck {
        val auth = authHeader(username, password)
        val resp = client.request(targetUrl(dirUrl, "").trimEnd('/')) {
            method = HttpMethod("PROPFIND")
            header(HttpHeaders.Authorization, auth)
            header("Depth", "0")
        }
        val code = resp.status.value
        // 207 is the WebDAV multi-status answer on its own; any other 2xx has to declare the protocol
        val webDavSignature = code == 207 || !resp.headers["DAV"].isNullOrBlank()
        return when {
            code == 404 || code == 409 -> ConnectionCheck(ok = true)
            code in 200..299 -> ConnectionCheck(ok = webDavSignature)
            // Credentials refused: the same permanent state a push reports as `webdav:auth_denied`
            code == 401 || code == 403 -> ConnectionCheck(ok = false, authDenied = true, statusCode = code)
            // 3xx (only reachable when the engine does not follow) and anything else: not a connection, but not an auth answer either
            else -> ConnectionCheck(ok = false, statusCode = code)
        }
    }
}
