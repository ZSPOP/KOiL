package com.llpop.koil

import com.llpop.koil.data.update.isReadyFor
import com.llpop.koil.data.update.shouldDropReadyPackage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The criteria for "is the package downloaded" and the fate of readyTag after a failure.
 *
 * This logic is the whole basis for "downloaded → no permission → grant it in settings → come back and tap again" not re-downloading 6.6MB;
 * nothing guarded it before: anyone reverting it to reading state kept CI green.
 */
class ApkReadyStateTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `ready only when the package exists and the tag matches`() {
        val f = tmp.newFile("KOiL-update.apk")
        f.writeBytes(ByteArray(8))   // not empty: 0 bytes does not count as downloaded, see the next case
        assertTrue(isReadyFor("V1.1.10", "V1.1.10", f))
    }

    @Test
    fun `a 0-byte shell is not ready — exists fools people, not the installer`() {
        // an empty file left by an interrupted download: testing exists alone shows "install package ready",
        // and tapping install is rejected by the system with "problem parsing the package"
        val f = tmp.newFile("KOiL-update.apk")
        assertFalse(isReadyFor("V1.1.10", "V1.1.10", f))
        f.writeBytes(ByteArray(8))
        assertTrue(isReadyFor("V1.1.10", "V1.1.10", f))
    }

    @Test
    fun `cleared by the system means not ready — the criterion is the file, not state`() {
        val f = tmp.newFile("KOiL-update.apk")
        assertTrue(f.delete())
        assertFalse(isReadyFor("V1.1.10", "V1.1.10", f))
    }

    @Test
    fun `the already installed version's package should be cleaned at start-up`() {
        // after an in-place update: the package is V1.0.9 while the app itself is already 1.0.9 — those 6.8MB are useless
        val f = tmp.newFile("KOiL-V1.0.9.apk")
        f.writeBytes(ByteArray(8))
        assertTrue(shouldDropReadyPackage("V1.0.9", "1.0.9", f))
    }

    @Test
    fun `a not-yet-installed newer package must not be cleaned`() {
        // downloaded but not installed yet, the app is still the old version — deleting it forces a 6.8MB re-download
        val f = tmp.newFile("KOiL-V1.0.9.apk")
        f.writeBytes(ByteArray(8))
        assertFalse(shouldDropReadyPackage("V1.0.9", "1.0.8", f))
    }

    @Test
    fun `nothing to clean when the file is missing or the tag is empty`() {
        assertFalse(shouldDropReadyPackage("", "1.0.9", null))
        val gone = tmp.newFile("KOiL-V1.0.9.apk")
        assertTrue(gone.delete())
        assertFalse(shouldDropReadyPackage("V1.0.9", "1.0.9", gone))
    }

    @Test
    fun `a different tag is not ready`() {
        val f = tmp.newFile("KOiL-update.apk")
        assertFalse(isReadyFor("V1.1.10", "V1.1.9", f))
    }

    @Test
    fun `process restart — the persisted tag and the file are both there, recovery must not re-download`() {
        // with readyTag kept only in memory, "downloaded, not installed, exit the app, come back" loses the only credential:
        val f = tmp.newFile("KOiL-update.apk")
        f.writeBytes(ByteArray(8))
        val saved = "V1.1.10"
        // recovery means taking the persisted tag as the memory tag and judging once more
        assertTrue(isReadyFor(saved, saved, f))
    }

    @Test
    fun `process restart — the file was cleared by the system, the persisted tag must not count as downloaded`() {
        val f = tmp.newFile("KOiL-update.apk")
        assertTrue(f.delete())
        val saved = "V1.1.10"
        assertFalse(isReadyFor(saved, saved, f))
    }
}
