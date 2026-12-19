package com.llpop.koil

import com.llpop.koil.data.sync.CloudSyncManager
import com.llpop.koil.data.sync.shouldWorkerPush
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The periodic worker's gate.
 *
 * The Worker needs a WorkManager environment and cannot run here, so the decision itself is what gets tested — each case
 * below is a state the app can genuinely be in, and a wrong answer is a real bug: pushing before the panel choice retires
 * the three reconciliation options, pushing on a corrupt cloud spins a request six times a day that can never succeed.
 */
class SyncPushGateTest {

    private val throttle = 30_000L
    private val now = 1_800_000_000_000L

    private fun gate(
        configured: Boolean = true,
        firstPairDone: Boolean = true,
        lastStatus: String = "ok@12-16 08:26",
        lastPushAt: Long = now - throttle - 1,
    ) = shouldWorkerPush(
        configured = configured,
        firstPairDone = firstPairDone,
        lastStatus = lastStatus,
        lastPushAt = lastPushAt,
        now = now,
    )

    @Test
    fun `all conditions met pushes`() {
        assertTrue(gate())
    }

    @Test
    fun `a never-synced device is not configured`() {
        assertFalse(gate(configured = false))
    }

    @Test
    fun `the reconciliation panel choice gates automatic pushes`() {
        assertFalse(gate(firstPairDone = false))
    }

    @Test
    fun `an unreadable cloud is never pushed over by a timer`() {
        assertFalse(gate(lastStatus = CloudSyncManager.STATUS_FAIL_CORRUPT))
    }

    @Test
    fun `a push inside the change-trigger throttle window is skipped`() {
        // exactly at the boundary the gate opens: the throttle window has ended
        assertFalse(gate(lastPushAt = now - 1_000L))
        assertTrue(gate(lastPushAt = now - throttle))
    }

    @Test
    fun `a device that never pushed counts as outside the window`() {
        assertTrue(gate(lastPushAt = 0L))
    }
}
