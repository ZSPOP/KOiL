package com.llpop.koil

import com.llpop.koil.data.sync.CloudSyncManager
import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure-logic regression of the cloud sync push schedule (no Room / WebDAV dependency). */
class CloudSyncPushTest {

    @Test
    fun `within the push throttle window wait instead of dropping the change`() {
        // only 20s since the last push: 10s more to wait, the change must not just return
        assertEquals(10_000L, CloudSyncManager.pushWaitMs(lastPushAt = 0L, now = 20_000L))
        // the window has passed: push is allowed at once
        assertEquals(0L, CloudSyncManager.pushWaitMs(lastPushAt = 0L, now = 40_000L))
        assertEquals(0L, CloudSyncManager.pushWaitMs(lastPushAt = 1_000L, now = 31_000L))
    }
}
