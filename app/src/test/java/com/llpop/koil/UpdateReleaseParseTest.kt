package com.llpop.koil

import com.llpop.koil.data.update.UpdateDownloadState
import com.llpop.koil.data.update.selectLatestRelease
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Selection logic over the Gitee release list.
 *
 * Production only ever sees "three stable releases, normally ordered", while what really derails is the other cases:
 * a late-uploaded old version pushing out "latest", a prerelease mixed in, assets holding only a source package, a gateway returning HTML.
 * Each one is pinned here, and the PR says which real scenario it corresponds to.
 */
class UpdateReleaseParseTest {

    /** Built by concatenation rather than a triple-quoted template: hand-writing the commas between assets is easy to miss, and a miss makes the whole JSON invalid with every assertion null */
    private fun release(
        tag: String,
        id: Int,
        apk: String? = "https://gitee.com/x/KOiL-$tag-release.apk",
        pre: Boolean = false,
    ): String {
        val assets = buildList {
            if (apk != null) {
                add("""{"browser_download_url":"$apk","name":"KOiL-$tag-release.apk"}""")
            }
            add("""{"browser_download_url":"https://gitee.com/ZSPOP/KOiL/archive/refs/tags/$tag.zip","name":"$tag.zip"}""")
        }.joinToString(",")
        return """{"id":$id,"tag_name":"$tag","prerelease":$pre,"name":"$tag","body":"notes","assets":[$assets]}"""
    }

    @Test
    fun `three stable releases pick the highest version V1_1_9`() {
        val json = "[" + listOf(
            release("V9.1.7", 1302003),
            release("V9.1.8", 1302198),
            release("V9.1.9", 1302471),
        ).joinToString(",") + "]"
        val r = selectLatestRelease(json)!!
        assertEquals("V9.1.9", r.tag)
        assertEquals("https://gitee.com/x/KOiL-V9.1.9-release.apk", r.apkUrl)
    }

    @Test
    fun `a late-uploaded old version placed last does not push out the latest`() {
        // this is the real scenario review pointed out: a late upload = a new id + a new created_at,
        // so /releases/latest returns V9.1.5 (the old version) → not newer than this build → the dot silently goes dark.
        // Here the list order puts the old version last, simulating "newest created", and the assertion still picks V9.1.9.
        val json = "[" + listOf(
            release("V9.1.7", 1302003),
            release("V9.1.8", 1302198),
            release("V9.1.9", 1302471),
            release("V9.1.5", 1302888),
        ).joinToString(",") + "]"
        assertEquals("V9.1.9", selectLatestRelease(json)?.tag)
    }

    @Test
    fun `a prerelease does not override a stable release`() {
        val json = "[" + listOf(
            release("V9.1.9", 1302471),
            release("V9.2.3-beta", 1302900, pre = true),
        ).joinToString(",") + "]"
        assertEquals("V9.1.9", selectLatestRelease(json)?.tag)
    }

    @Test
    fun `with only a source package the tag is kept but there is no direct link`() {
        // when the mirror only received the source package (the APK upload failed) it must still report a newer version, and a tap re-checks on the spot waiting for the asset;
        // if this returned null, the user would never receive an update hint.
        val json = "[" + release("V9.1.9", 1302471, apk = null) + "]"
        val r = selectLatestRelease(json)!!
        assertEquals("V9.1.9", r.tag)
        assertEquals("", r.apkUrl)
    }

    @Test
    fun `an apk link pasted into the body is not treated as an asset`() {
        // parse assets structurally instead of regex-scanning the whole text: a download link in the body must not become the download target
        val json = """
            [{"id":1,"tag_name":"V9.1.9","prerelease":false,
              "body":"manual download: https://evil.example.com/KOiL-fake.apk or https://gitee.com/a.zip",
              "assets":[{"browser_download_url":"https://gitee.com/real/KOiL-real.apk","name":"KOiL-real.apk"}]}]
        """.trimIndent()
        assertEquals("https://gitee.com/real/KOiL-real.apk", selectLatestRelease(json)?.apkUrl)
    }

    @Test
    fun `an empty list and an error page return null rather than crashing`() {
        // rate limiting / a gateway error gives 200 + HTML
        assertNull(selectLatestRelease("[]"))
        assertNull(selectLatestRelease("<html>rate limited</html>"))
        assertNull(selectLatestRelease(""))
        assertNull(selectLatestRelease("""{"message":"403 rate limit"}"""))
    }

    @Test
    fun `all prereleases return null — no stable release means no hint at all`() {
        val json = "[" + listOf(
            release("V9.2.3", 9001, pre = true),
            release("V9.1.9", 9002, pre = true),
        ).joinToString(",") + "]"
        assertNull(selectLatestRelease(json))
    }

    @Test
    fun `with several apks the KOiL- prefixed package wins, not the server order`() {
        // with keep=5 there is one package per version, so this case was pure luck; putting the KOiL package **second** proves the choice is by name
        val json = """[{"id":9,"tag_name":"V9.1.10","prerelease":false,"assets":[
            {"browser_download_url":"https://gitee.com/x/other.apk","name":"other.apk"},
            {"browser_download_url":"https://gitee.com/x/KOiL-V9.1.10-vc100-release.apk","name":"KOiL-V9.1.10-vc100-release.apk"}
        ]}]"""
        assertEquals(
            "https://gitee.com/x/KOiL-V9.1.10-vc100-release.apk",
            selectLatestRelease(json)?.apkUrl,
        )
    }

    @Test
    fun `an unknown download total gives percent -1 and never above 100`() {
        assertEquals(-1, UpdateDownloadState.Downloading(1024, -1).percent)
        assertEquals(-1, UpdateDownloadState.Downloading(1024, 0).percent)
        assertEquals(50, UpdateDownloadState.Downloading(50, 100).percent)
        assertEquals(100, UpdateDownloadState.Downloading(120, 100).percent)
    }
}
