package com.llpop.koil.data.oil

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The retry decision after a worker failure.
 *
 * `runAttemptCount` is which attempt of this task it is (zero-based): at [MAX_SYNC_RETRY] it no longer retries.
 * Both wrong directions are real failures: giving up too early → one network blip means waiting 8 hours;
 * never giving up → repeated wake-ups drain the battery when offline (exponential backoff cannot hold back a long-running failure either).
 */
class SyncRetryDecisionTest {

    @Test
    fun `the first three failures keep retrying`() {
        assertTrue(shouldRetrySync(0))
        assertTrue(shouldRetrySync(1))
        assertTrue(shouldRetrySync(2))
    }

    @Test
    fun `after the limit it wraps up and waits for the next cycle`() {
        assertFalse(shouldRetrySync(MAX_SYNC_RETRY))
        assertFalse(shouldRetrySync(MAX_SYNC_RETRY + 1))
        assertFalse(shouldRetrySync(99))
    }

    @Test
    fun `the limit is three`() {
        // this number is written into the KDoc and the PR description, so a change must be deliberate
        assertTrue(MAX_SYNC_RETRY == 3)
    }
}
