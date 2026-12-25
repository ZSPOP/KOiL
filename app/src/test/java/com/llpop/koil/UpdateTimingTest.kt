package com.llpop.koil

import com.llpop.koil.data.update.DownloadPlan
import com.llpop.koil.data.update.FetchResult
import com.llpop.koil.data.update.Transfer
import com.llpop.koil.data.update.UpdateDownloadState
import com.llpop.koil.data.update.UpdateFailure
import com.llpop.koil.data.update.planDownload
import com.llpop.koil.data.update.runCandidates
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sequencing of the update download: what a capsule tap means, and what the candidate walk does after a stall, a rejection or a fallback.
 *
 * These were the on-device bugs that could not be reproduced on demand — "pause, then resume sometimes moves and sometimes sits still",
 * "the capsule freezes at one percentage", "resume looks like a fresh download" — because every rule lived inside the socket read loop.
 * Both decisions are extracted as pure/driven functions now, so the order of events is asserted here instead of watched on a phone.
 */
class UpdateTimingTest {

    private val gitee = "https://gitee.com/ZSPOP/KOiL/attach_files/1/download/KOiL.apk"
    private val github = "https://github.com/ZSPOP/KOiL/releases/download/V9.0.2/KOiL.apk"
    private val total = 8_587_165L

    private fun plan(
        resume: Boolean,
        rangeHonoured: Boolean?,
        diskBytes: Long = 4_294_000L,
        altUrl: String = github,
    ): DownloadPlan = planDownload(
        url = gitee,
        altUrl = altUrl,
        resume = resume,
        rangeHonoured = rangeHonoured,
        diskBytes = diskBytes,
        total = total,
    )

    // ===== what a tap on the capsule means =====

    @Test
    fun `an unasked resume shows the indeterminate capsule and stays on one host`() {
        val plan = plan(resume = true, rangeHonoured = null)
        assertTrue(plan.continuing)
        assertEquals(listOf(gitee), plan.candidates)
        assertEquals(
            UpdateDownloadState.Downloading(4_294_000L, total, probing = true),
            plan.startingState,
        )
        // No percentage while the handshake is in flight, otherwise the capsule freezes at the pause figure and then jumps to 0
        assertEquals(-1, plan.startingState?.let { (it as UpdateDownloadState.Downloading).percent })
        assertFalse(plan.discardPartial)
    }

    @Test
    fun `a resume from a source known to serve ranges behaves exactly like the unknown one`() {
        val plan = plan(resume = true, rangeHonoured = true)
        assertEquals(plan, plan(resume = true, rangeHonoured = null))
    }

    @Test
    fun `a resume from a source known to ignore ranges restarts at once and keeps the other channel as a fallback`() {
        val plan = plan(resume = true, rangeHonoured = false)
        assertFalse(plan.continuing)
        assertEquals(listOf(gitee, github), plan.candidates)
        // 0% from the first frame: the restart is already decided, so probing would only freeze the pause figure first
        assertEquals(UpdateDownloadState.Downloading(0, total), plan.startingState)
        assertEquals(0, (plan.startingState as UpdateDownloadState.Downloading).percent)
        assertTrue(plan.discardPartial)
    }

    @Test
    fun `a fresh download keeps the current state and may still fall back to the other channel`() {
        val plan = plan(resume = false, rangeHonoured = null)
        assertNull(plan.startingState)
        assertFalse(plan.continuing)
        assertFalse(plan.discardPartial)
        assertEquals(listOf(gitee, github), plan.candidates)
    }

    @Test
    fun `the other channel is not listed when it is the same link`() {
        assertEquals(listOf(gitee), plan(resume = false, rangeHonoured = null, altUrl = gitee).candidates)
        assertEquals(listOf(gitee), plan(resume = false, rangeHonoured = null, altUrl = "").candidates)
    }

    // ===== the candidate walk =====

    private class Walker(val candidates: List<String>, val startAt: Long = 0L) {
        val calls = mutableListOf<Pair<String, Long>>()
        var discards = 0
        var outcome: suspend (String, Long) -> Transfer = { _, _ -> done() }

        fun done(received: Long = 8_587_165L, total: Long = 8_587_165L): Transfer =
            Transfer.Done(received, total)

        fun failed(
            detail: String = "read interrupted",
            wroteAny: Boolean = false,
            stalled: Boolean = false,
        ): Transfer = Transfer.Failed(
            FetchResult.Bad(UpdateFailure.DOWNLOAD, detail),
            wroteAny = wroteAny,
            stalled = stalled,
        )

        suspend fun run() = runCandidates(
            candidates = candidates,
            startAt = startAt,
            onPartialDiscarded = { discards++ },
            attempt = { url, offset ->
                calls += url to offset
                outcome(url, offset)
            },
        )
    }

    @Test
    fun `a stalled resume burns one voucher and restarts from zero on the same host`() = runBlocking {
        val walker = Walker(listOf(gitee), startAt = 4_294_000L)
        walker.outcome = { _, _ ->
            if (walker.calls.size == 1) walker.failed("resume rejected: 4294000 bytes already on disk", stalled = true)
            else walker.done(8_587_165L, 8_587_165L)
        }
        val result = walker.run()
        assertEquals(listOf(gitee to 4_294_000L, gitee to 0L), walker.calls)
        assertEquals(1, walker.discards)
        assertEquals(Transfer.Done(8_587_165L, 8_587_165L), result)
    }

    @Test
    fun `a second stall ends the attempt instead of restarting again`() = runBlocking {
        val walker = Walker(listOf(gitee), startAt = 4_294_000L)
        walker.outcome = { _, _ -> walker.failed("stalled", wroteAny = true, stalled = true) }
        val result = walker.run()
        // Exactly two attempts: the one at the offset on disk, and the single restart it paid for. A third tap must be a user action.
        assertEquals(listOf(gitee to 4_294_000L, gitee to 0L), walker.calls)
        assertEquals(1, walker.discards)
        assertTrue(result is Transfer.Failed)
    }

    @Test
    fun `a stalled fresh download jumps to the last channel and clears the partial bytes`() = runBlocking {
        val walker = Walker(listOf(gitee, github))
        walker.outcome = { url, _ ->
            if (url == gitee) walker.failed("stalled", wroteAny = true, stalled = true) else walker.done()
        }
        val result = walker.run()
        assertEquals(listOf(gitee to 0L, github to 0L), walker.calls)
        assertEquals(1, walker.discards)
        assertTrue(result is Transfer.Done)
    }

    @Test
    fun `a source that died before writing is skipped at the same offset`() = runBlocking {
        val walker = Walker(listOf(gitee, github), startAt = 1_000_000L)
        walker.outcome = { url, _ -> if (url == gitee) walker.failed("HTTP 503") else walker.done() }
        val result = walker.run()
        // Same offset: nothing was written, so the bytes on disk are still the offset the next source must continue from
        assertEquals(listOf(gitee to 1_000_000L, github to 1_000_000L), walker.calls)
        assertEquals(0, walker.discards)
        assertTrue(result is Transfer.Done)
    }

    @Test
    fun `once bytes landed the fallback is refused`() = runBlocking {
        val walker = Walker(listOf(gitee, github))
        walker.outcome = { _, _ -> walker.failed("read interrupted", wroteAny = true) }
        val result = walker.run()
        // A second range appended onto the first half is a package no check could pass: fail honestly instead
        assertEquals(listOf(gitee to 0L), walker.calls)
        assertEquals(0, walker.discards)
        assertTrue(result is Transfer.Failed)
    }

    @Test
    fun `the last source's failure is what the user is told`() = runBlocking {
        val walker = Walker(listOf(gitee, github))
        walker.outcome = { url, _ -> walker.failed(if (url == gitee) "HTTP 503" else "HTTP 404") }
        val result = walker.run()
        assertEquals(2, walker.calls.size)
        assertEquals("HTTP 404", (result as Transfer.Failed).result.detail)
        assertFalse(result.wroteAny)
    }

    @Test
    fun `a single successful transfer is returned untouched`() = runBlocking {
        val walker = Walker(listOf(gitee), startAt = 0L)
        walker.outcome = { _, _ -> walker.done(8_587_165L, 8_587_165L) }
        assertEquals(Transfer.Done(8_587_165L, 8_587_165L), walker.run())
        assertEquals(listOf(gitee to 0L), walker.calls)
    }

    // ===== the two capsule figures the states produce =====

    @Test
    fun `a paused capsule reports the bytes actually on disk`() {
        assertEquals(50, UpdateDownloadState.Paused(4_294_000L, 8_587_165L).percent)
    }

    @Test
    fun `an unknown length shows no percentage in either state`() {
        assertEquals(-1, UpdateDownloadState.Downloading(1_000L, -1L).percent)
        assertEquals(-1, UpdateDownloadState.Paused(1_000L, 0L).percent)
        assertEquals(-1, UpdateDownloadState.Downloading(1_000L, 8_587_165L, probing = true).percent)
    }
}
