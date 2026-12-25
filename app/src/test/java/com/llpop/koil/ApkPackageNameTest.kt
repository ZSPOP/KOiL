package com.llpop.koil

import com.llpop.koil.data.update.apkFileNameFor
import com.llpop.koil.data.update.shouldPrunePackage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Criteria for install-package naming and old-package cleanup.
 *
 * Both are the whole basis for "can the user tell at a glance which version is on disk and which one to delete":
 * the filename used to be fixed as `KOiL-update.apk`, with no version information on disk, so an old package could never be identified.
 */
class ApkPackageNameTest {

    @Test
    fun `the filename carries an uppercase V and the version number`() {
        assertEquals("KOiL-V9.0.6.apk", apkFileNameFor("V9.0.6"))
    }

    @Test
    fun `a tag without the V prefix normalizes to the same form`() {
        // a tag may be written as lowercase v or with no prefix at all; that must not produce two different filenames
        assertEquals(apkFileNameFor("V9.0.6"), apkFileNameFor("9.0.6"))
        assertEquals(apkFileNameFor("V9.0.6"), apkFileNameFor("V9.0.6"))
    }

    @Test
    fun `packages of different versions must have different names — otherwise there is no telling which to delete`() {
        assertTrue(apkFileNameFor("V9.0.5") != apkFileNameFor("V9.0.6"))
    }

    @Test
    fun `cleanup keeps the one for the current tag`() {
        val keep = apkFileNameFor("V9.0.6")
        assertFalse(shouldPrunePackage(keep, keep))
    }

    @Test
    fun `apks of every other version are deleted`() {
        val keep = apkFileNameFor("V9.0.6")
        assertTrue(shouldPrunePackage(apkFileNameFor("V9.0.5"), keep))
        assertTrue(shouldPrunePackage("KOiL-update.apk", keep))
    }

    @Test
    fun `temporary files are not affected by cleanup — they belong to the download itself`() {
        val keep = apkFileNameFor("V9.0.6")
        assertFalse(shouldPrunePackage("KOiL-update.part", keep))
        assertFalse(shouldPrunePackage("KOiL-V9.0.6.apk.part", keep))
    }
}
