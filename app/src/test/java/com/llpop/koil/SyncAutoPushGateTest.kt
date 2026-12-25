package com.llpop.koil

import com.llpop.koil.data.sync.autoPushAllowed
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The automatic push gate (regression: the first-pairing panel was left toothless).
 *
 * The scene: the user has just turned sync on and the reconcile panel is still up, while the background change subscription and the start-up catch-up push
 * see "config complete" and push straight away; both sides have already been merged back, and the panel's three choices are decoration.
 * The gate must require both "config complete" and "the first reconcile finished"; neither may be missing.
 */
class SyncAutoPushGateTest {

    @Test
    fun `it passes only when the config is complete and the reconcile is done`() {
        assertTrue(autoPushAllowed(configured = true, firstPairDone = true))
    }

    @Test
    fun `it is blocked while the first reconcile is unfinished`() {
        assertFalse(autoPushAllowed(configured = true, firstPairDone = false))
    }

    @Test
    fun `it is blocked when unconfigured too`() {
        assertFalse(autoPushAllowed(configured = false, firstPairDone = false))
        // config cleared after a history of syncing (a device change, or re-enable after disabling): it should not auto-push either
        assertFalse(autoPushAllowed(configured = false, firstPairDone = true))
    }
}
