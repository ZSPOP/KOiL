package com.llpop.koil

import com.llpop.koil.data.update.LatestAnswer
import com.llpop.koil.data.update.UpdatePersistAction
import com.llpop.koil.data.update.UpdateTarget
import com.llpop.koil.data.update.giteeSettles
import com.llpop.koil.data.update.planCheck
import com.llpop.koil.data.update.isNewerRelease
import com.llpop.koil.data.update.pickNewestTarget
import com.llpop.koil.data.update.resolveLatestTarget
import com.llpop.koil.data.update.resolvePersistAction
import com.llpop.koil.data.update.selectLatestRelease
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The choice when both update sources return a result.
 *
 * The most common production case is "both sources agree" (Gitee wins); what really breaks is a lagging mirror:
 * Gitee stops at V9.0.2 while GitHub already has V9.0.3 — GitHub must win then, or the dot never lights up.
 */
class UpdateSourcePickTest {

    private fun gitee(tag: String) = UpdateTarget(tag, "https://gitee.com/ZSPOP/KOiL/$tag.apk")
    private fun github(tag: String) = UpdateTarget(tag, "https://github.com/ZSPOP/KOiL/$tag.apk")

    @Test
    fun `the same version on both sources prefers Gitee`() {
        val picked = pickNewestTarget(gitee("V9.0.3"), github("V9.0.3"))
        assertEquals("https://gitee.com/ZSPOP/KOiL/V9.0.3.apk", picked?.apkUrl)
    }

    @Test
    fun `a lagging Gitee mirror takes GitHub's newer version`() {
        val picked = pickNewestTarget(gitee("V9.0.2"), github("V9.0.3"))
        assertEquals("V9.0.3", picked?.tag)
        // the direct link must come from the same source as the tag, otherwise the previous version downloads while the new one is marked read
        assertEquals("https://github.com/ZSPOP/KOiL/V9.0.3.apk", picked?.apkUrl)
    }

    @Test
    fun `a lagging GitHub still takes Gitee`() {
        val picked = pickNewestTarget(gitee("V9.0.4"), github("V9.0.3"))
        assertEquals("V9.0.4", picked?.tag)
    }

    @Test
    fun `with a single usable source it is used`() {
        assertEquals("V9.0.3", pickNewestTarget(gitee("V9.0.3"), null)?.tag)
        assertEquals("V9.0.3", pickNewestTarget(null, github("V9.0.3"))?.tag)
    }

    @Test
    fun `same version but Gitee's asset is not uploaded yet takes GitHub`() {
        // the ten-odd minutes when the mirror has just created the Release and the APK is still uploading: Gitee's tag is visible but apkUrl is empty.
        // A version-only tie-break would pick it, and the user tapping "update now" fails to download outright
        val giteeNoApk = UpdateTarget("V9.0.3", "")
        val picked = pickNewestTarget(giteeNoApk, github("V9.0.3"))
        assertEquals("https://github.com/ZSPOP/KOiL/V9.0.3.apk", picked?.apkUrl)
        // with no direct link on either side the original choice (Gitee) holds, rather than returning null and losing the version too
        assertEquals("V9.0.3", pickNewestTarget(giteeNoApk, UpdateTarget("V9.0.3", ""))?.tag)
    }

    @Test
    fun `a newer Gitee tag without an asset does not answer alone`() {
        // Measured: the mirror created Release V9.0.4 and its asset upload died halfway (HTTP 100 after 541s at 15 KB/s),
        // so Gitee reported a newer tag with an empty link. The shortcut used to return it, and every capsule tap re-checked,
        // found the same empty link and painted "download failed" without opening a connection — GitHub held the whole APK.
        assertFalse(giteeSettles(UpdateTarget("V9.0.4", ""), "9.0.3"))
        assertFalse(giteeSettles(UpdateTarget("V9.0.4", ""), "9.0.4"))
        // A usable link on a newer tag is still the fast path this shortcut exists for
        assertTrue(giteeSettles(gitee("V9.0.4"), "9.0.3"))
        // Nothing newer, or nothing at all, leaves the question to the other source as before
        assertFalse(giteeSettles(gitee("V9.0.3"), "9.0.3"))
        assertFalse(giteeSettles(null, "9.0.3"))
        // And the tie-break that follows picks the side that can really hand over a package
        val picked = pickNewestTarget(UpdateTarget("V9.0.4", ""), github("V9.0.4"))
        assertEquals("https://github.com/ZSPOP/KOiL/V9.0.4.apk", picked?.apkUrl)
    }

    @Test
    fun `the same version on both sources keeps the other link as a download fallback`() {
        // One host may die or be unreachable; the alternate must therefore be stored in the same snapshot,
        // not fetched again later from a possibly different release (that link would serve another build's bytes).
        val picked = pickNewestTarget(gitee("V9.0.3"), github("V9.0.3"))
        assertEquals("https://gitee.com/ZSPOP/KOiL/V9.0.3.apk", picked?.apkUrl)
        assertEquals("https://github.com/ZSPOP/KOiL/V9.0.3.apk", picked?.altUrl)
    }

    @Test
    fun `differing tags never carry an alternate — resuming would mix two builds' bytes`() {
        val picked = pickNewestTarget(gitee("V9.0.2"), github("V9.0.3"))
        assertEquals("", picked?.altUrl)
        val lagging = pickNewestTarget(gitee("V9.0.4"), github("V9.0.3"))
        assertEquals("", lagging?.altUrl)
    }

    @Test
    fun `both sources failing returns null`() {
        assertNull(pickNewestTarget(null, null))
    }

    @Test
    fun `different segment counts still compare by magnitude`() {
        // 9.0.10 > 9.0.9: comparing as strings gives the opposite conclusion
        assertEquals("V9.0.10", pickNewestTarget(gitee("V9.0.10"), github("V9.0.9"))?.tag)
        assertEquals("V9.1.0", pickNewestTarget(gitee("V9.0.10"), github("V9.1.0"))?.tag)
    }

    @Test
    fun `a tag that is not a version never counts as an update`() {
        // The measured incident: a benchmark Release on Gitee used the tag "bench-1797250621", compareVersionNames
        // kept only its numeric segment, and a phone running 9.0.4 was told a new version existed.
        assertFalse(isNewerRelease("bench-1797250621", "9.0.4"))
        assertFalse(isNewerRelease("159", "9.0.4"))
        assertFalse(isNewerRelease("V9.0.4-hotfix", "9.0.4"))
        assertFalse(isNewerRelease("", "9.0.4"))
        // a real version tag is still judged by its numbers
        assertTrue(isNewerRelease("V9.0.5", "9.0.4"))
        assertFalse(isNewerRelease("V9.0.4", "9.0.4"))
        // two and four segments are still versions (V9.2, V9.2.3.4)
        assertTrue(isNewerRelease("V9.1", "9.0.4"))
        assertTrue(isNewerRelease("V9.0.4.1", "9.0.4"))
    }

    @Test
    fun `the release list ignores non-version tags even when they sort highest`() {
        // bench-… sorts above V9.0.9 once its number is compared, so filtering must happen before the max
        val json = """
            [
              {"tag_name":"V9.0.5","prerelease":false,"assets":[{"name":"KOiL-V9.0.5-vc100-release.apk","browser_download_url":"https://gitee.com/ZSPOP/KOiL/V9.0.5.apk"}]},
              {"tag_name":"bench-1797250621","prerelease":false,"assets":[{"name":"KOiL-bench.apk","browser_download_url":"https://gitee.com/ZSPOP/KOiL/bench.apk"}]}
            ]
        """.trimIndent()
        val picked = selectLatestRelease(json)
        assertEquals("V9.0.5", picked?.tag)
        assertEquals("https://gitee.com/ZSPOP/KOiL/V9.0.5.apk", picked?.apkUrl)
    }

    @Test
    fun `a release list of nothing but non-version tags yields no target`() {
        val json = """[{"tag_name":"bench-1","prerelease":false,"assets":[{"name":"KOiL-bench.apk","browser_download_url":"https://gitee.com/ZSPOP/KOiL/bench.apk"}]}]"""
        assertNull(selectLatestRelease(json))
    }

    @Test
    fun `a Gitee claim that GitHub does not know is not an update`() {
        // GitHub builds the packages; Gitee only holds copies. A version that only Gitee knows is not this project's release,
        // so it must not reach the user even when the tag is shaped like a version.
        val picked = resolveLatestTarget(gitee("V9.9.9"), github("V9.0.6"), "9.0.4")
        assertEquals("V9.0.6", picked?.tag)
        assertEquals("https://github.com/ZSPOP/KOiL/V9.0.6.apk", picked?.apkUrl)
    }

    @Test
    fun `a Gitee claim with nothing newer on GitHub says nothing instead of offering it`() {
        // GitHub's highest is this device's own version: the unbacked claim is dropped, and null keeps what is stored
        // (returning an older entry would clear the target and put the red dot out silently).
        assertNull(resolveLatestTarget(gitee("V9.9.9"), github("V9.0.4"), "9.0.4"))
    }

    @Test
    fun `a backed Gitee claim keeps the domestic link`() {
        val picked = resolveLatestTarget(gitee("V9.0.6"), github("V9.0.6"), "9.0.4")
        assertEquals("https://gitee.com/ZSPOP/KOiL/V9.0.6.apk", picked?.apkUrl)
        // the same version on GitHub is carried as the alternate link
        assertEquals("https://github.com/ZSPOP/KOiL/V9.0.6.apk", picked?.altUrl)
    }

    @Test
    fun `an unreachable GitHub still lets the mirror answer`() {
        // api.github.com is often unreachable from the mainland; a missing answer is not "this version does not exist",
        // so the mirror's claim stands rather than withholding a real update
        assertEquals("V9.0.6", resolveLatestTarget(gitee("V9.0.6"), null, "9.0.4")?.tag)
        // a mirror without a link cannot settle alone, even with GitHub absent: the version survives (pickNewestTarget keeps it
        // rather than losing it) but carries no link, so the About page re-checks in place instead of failing a download
        val noLink = UpdateTarget("V9.0.6", "")
        val kept = resolveLatestTarget(noLink, null, "9.0.4")
        assertEquals("V9.0.6", kept?.tag)
        assertEquals("", kept?.apkUrl)
    }

    @Test
    fun `a lagging mirror still takes GitHub's newer version`() {
        assertEquals("V9.0.6", resolveLatestTarget(gitee("V9.0.3"), github("V9.0.6"), "9.0.4")?.tag)
    }

    @Test
    fun `a GitHub version whose asset is still uploading is kept, not stored as a dead link`() {
        // GitHub builds the package and can create the Release a few minutes before the APK asset lands. The version is
        // real and higher, so it must not be dropped, but storing it with an empty link gives "shows an update, every tap
        // opens a browser, no re-check inside the throttle window". The round therefore keeps what is stored.
        val noAsset = UpdateTarget("V9.0.6", "")
        val picked = resolveLatestTarget(gitee("V9.0.3"), noAsset, "9.0.4")
        assertEquals("V9.0.6", picked?.tag)
        assertEquals("", picked?.apkUrl)
        assertTrue(
            resolvePersistAction(picked!!.tag, picked.apkUrl, isNewerRelease(picked.tag, "9.0.4")) is UpdatePersistAction.Keep,
        )
    }

    @Test
    fun `an answered check without a usable target is not a failure`() {
        // Both sources can answer perfectly and still offer nothing usable (a Release whose asset is not uploaded yet).
        // Reading that as a network failure wrote a failure timestamp, left the throttle unmoved and painted
        // "check failed" on the settings page for as long as the window lasted.
        val none = planCheck(LatestAnswer.None)
        assertEquals(false, none.failed)
        assertNull(none.target)
        val failed = planCheck(LatestAnswer.Failed)
        assertEquals(true, failed.failed)
        assertNull(failed.target)
        val found = planCheck(LatestAnswer.Found(UpdateTarget("V9.0.6", "https://gitee.com/a.apk")))
        assertEquals(false, found.failed)
        assertEquals("V9.0.6", found.target?.tag)
    }
}
