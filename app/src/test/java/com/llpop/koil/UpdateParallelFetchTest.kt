package com.llpop.koil

import com.llpop.koil.data.update.fetchBothSources
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Scheduling verification of the parallel two-source request.
 *
 * Serially, both sources timing out takes 12 seconds (6 each), and the about page's on-entry automatic check is all spinner — this is review item P3.
 * Here CompletableDeferred makes the two sources wait for each other: a serial implementation blocks on the first source until timeout, a parallel one
 * has both arrive together and release each other. No wall clock is used, and scheduling jitter on a shared runner cannot cause a false report.
 * It also verifies that one source failing does not affect the other.
 */
class UpdateParallelFetchTest {

    @Test
    fun `in parallel the two sources arrive for each other instead of blocking serially`() = runBlocking {
        val giteeArrived = CompletableDeferred<Unit>()
        val githubArrived = CompletableDeferred<Unit>()
        val result = withTimeout(1000) {
            fetchBothSources(
                gitee = { giteeArrived.complete(Unit); githubArrived.await(); "gitee" },
                github = { githubArrived.complete(Unit); giteeArrived.await(); "github" },
                pick = { g, h -> "$g+$h" },
            )
        }
        // both sources must be running at once to release each other: a serial implementation blocks on the first lambda's await until timeout.
        // No wall clock is used, and scheduling jitter on a 2-core shared runner cannot cause a false report.
        assertEquals("gitee+github", result)
    }

    @Test
    fun `one source returning null still takes the other`() = runBlocking {
        val result = fetchBothSources(
            gitee = { null },
            github = { delay(20); "github-new" },
            pick = { g, h -> h ?: g },
        )
        assertEquals("github-new", result)
    }

    @Test
    fun `both sources failing returns null`() = runBlocking {
        val result = fetchBothSources(
            gitee = { null },
            github = { null },
            pick = { g, h -> h ?: g },
        )
        assertNull(result)
    }
}
