package com.llpop.koil

import com.llpop.koil.data.update.isVersionTag
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tag shape accepted by the update pipeline (audit item A3: [isVersionTag] had no test at all).
 *
 * This one regex guards every downstream assumption: isNewerRelease short-circuits on it, so a tag that passes but is
 * not really a version makes the whole "is this newer" comparison meaningless; a real version rejected by it means the
 * app never sees that release, silently and forever. Both directions are pinned here.
 */
class UpdateVersionTagTest {

    @Test
    fun `a three-segment tag with either prefix case is a version`() {
        assertTrue(isVersionTag("V9.0.0"))
        assertTrue(isVersionTag("V9.0.0"))
    }

    @Test
    fun `two to four numeric segments are accepted`() {
        // "V9.2" is what a hand-cut tag looks like; "V9.2.3.4" is a hotfix segment. Both must still be comparable
        assertTrue(isVersionTag("V9.2"))
        assertTrue(isVersionTag("V9.2.3"))
        assertTrue(isVersionTag("V9.2.3.4"))
    }

    @Test
    fun `surrounding whitespace is tolerated`() {
        // Tags come from a JSON field, and a trailing newline must not make a release invisible
        assertTrue(isVersionTag("  V9.0.0  "))
    }

    @Test
    fun `a tag without the V prefix is not a version`() {
        // "9.0.0" is the release *name* on some forges; accepting it would make branch names and dates compete
        assertFalse(isVersionTag("9.0.0"))
    }

    @Test
    fun `a single number is not a version`() {
        assertFalse(isVersionTag("V1"))
        assertFalse(isVersionTag("V"))
    }

    @Test
    fun `more than four segments is not a version`() {
        assertFalse(isVersionTag("V9.2.3.4.5"))
    }

    @Test
    fun `a suffix makes the tag not a version`() {
        // A prerelease tag must never be offered as the latest release: the download would replace a stable build
        assertFalse(isVersionTag("V9.0.0-beta"))
        assertFalse(isVersionTag("V9.0.0+2"))
        assertFalse(isVersionTag("nightly"))
        assertFalse(isVersionTag("1998-12-20"))
    }

    @Test
    fun `an empty tag is not a version`() {
        assertFalse(isVersionTag(""))
        assertFalse(isVersionTag("   "))
    }
}
