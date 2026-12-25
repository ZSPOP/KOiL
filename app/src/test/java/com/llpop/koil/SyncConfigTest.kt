package com.llpop.koil

import com.llpop.koil.data.sync.SyncConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression of the cloud sync "effective config" basis.
 *
 * What is pinned here is PR 1's core promise: **defaults appear only in computation and never enter storage**.
 * So the key assertion is not "reads back as the default" (that still passes when the fallback writes storage),
 * but "only when storage is empty does the effective value equal the default" — see the storage-side tests.
 */
class SyncConfigTest {

    @Test
    fun `only an empty address falls back to the default`() {
        assertEquals(SyncConfig.DEFAULT_URL, SyncConfig.effectiveUrl(""))
        assertEquals("https://example.com/dav/", SyncConfig.effectiveUrl("https://example.com/dav/"))
    }

    @Test
    fun `only an empty account falls back to the default`() {
        assertEquals(SyncConfig.DEFAULT_USERNAME, SyncConfig.effectiveUsername(""))
        assertEquals("someone@example.com", SyncConfig.effectiveUsername("someone@example.com"))
    }

    @Test
    fun `an account the user cleared stays empty instead of refilling with the built-in one`() {
        // Same rule as the password: "never set" may use the built-in account, "set then cleared" must read as empty,
        // otherwise tapping clear empties the box and the built-in account pops straight back in.
        assertEquals("", SyncConfig.effectiveUsername("", everSet = true))
        assertEquals("someone@example.com", SyncConfig.effectiveUsername("someone@example.com", everSet = true))
    }

    @Test
    fun `only when the password was never set does it fall back to the built-in default`() {
        assertEquals(SyncConfig.DEFAULT_APP_PASSWORD, SyncConfig.effectivePassword("", everSet = false))
    }

    @Test
    fun `set once then cleared must not fall back to the default`() {
        // the user tapping "clear password" means actively disabling: it must be empty here, or the default password sneaks a connection in
        assertEquals("", SyncConfig.effectivePassword("", everSet = true))
    }

    @Test
    fun `with a configured password the user's own is always used`() {
        assertEquals("my-own-pwd", SyncConfig.effectivePassword("my-own-pwd", everSet = false))
        assertEquals("my-own-pwd", SyncConfig.effectivePassword("my-own-pwd", everSet = true))
    }

    @Test
    fun `all three present is what counts as configured`() {
        assertTrue(
            SyncConfig.isComplete(SyncConfig.DEFAULT_URL, SyncConfig.DEFAULT_USERNAME, SyncConfig.DEFAULT_APP_PASSWORD)
        )
        assertFalse(SyncConfig.isComplete("", SyncConfig.DEFAULT_USERNAME, SyncConfig.DEFAULT_APP_PASSWORD))
        assertFalse(SyncConfig.isComplete(SyncConfig.DEFAULT_URL, "", SyncConfig.DEFAULT_APP_PASSWORD))
        assertFalse(SyncConfig.isComplete(SyncConfig.DEFAULT_URL, SyncConfig.DEFAULT_USERNAME, ""))
    }

    @Test
    fun `the persistence guard recognizes the three built-in defaults`() {
        // this group is the criterion for the persistence path: anything equal to a default is never written to storage.
        // the old `assertNotEquals(stored, effective)` was tautological, pinning nothing, and has been removed.
        assertTrue(SyncConfig.isBuiltInUrl(SyncConfig.DEFAULT_URL))
        assertTrue(SyncConfig.isBuiltInUsername(SyncConfig.DEFAULT_USERNAME))
        assertTrue(SyncConfig.isBuiltInPassword(SyncConfig.DEFAULT_APP_PASSWORD))

        // whitespace must be recognized too (a field may carry leading and trailing spaces)
        assertTrue(SyncConfig.isBuiltInUrl("  ${SyncConfig.DEFAULT_URL}  "))
        assertTrue(SyncConfig.isBuiltInUsername(" ${SyncConfig.DEFAULT_USERNAME} "))

        // a user-defined value must not be wrongly blocked
        assertFalse(SyncConfig.isBuiltInUrl("https://example.com/dav/"))
        assertFalse(SyncConfig.isBuiltInUsername("someone@example.com"))
        assertFalse(SyncConfig.isBuiltInPassword("my-own-pwd"))
        // an empty string is not equal to a default either: it means "the user cleared it" and should be written as-is (after clearing the address the Flow falls back to the default itself)
        assertFalse(SyncConfig.isBuiltInUrl(""))
        assertFalse(SyncConfig.isBuiltInUsername(""))
    }
}
