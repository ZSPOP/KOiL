package com.llpop.koil

import com.llpop.koil.data.update.isTrustedRedirectTarget
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The redirect whitelist is the only thing standing between "the release channel moved the asset to its CDN" and "somebody in the middle
 * pointed the download somewhere else". Pure string logic, so it is verified here instead of by watching a package arrive from an unknown host.
 */
class UpdateRedirectTrustTest {

    private fun trusts(target: String): Boolean = isTrustedRedirectTarget(target)

    @Test
    fun `gitee and github hosts are trusted over https`() {
        assertTrue(trusts("https://gitee.com/ZSPOP/KOiL/attach_files/1/download/a.apk"))
        assertTrue(trusts("https://foruda.gitee.com/attach_file/1/a.apk"))
        assertTrue(trusts("https://github.com/ZSPOP/KOiL/releases/download/V1.0.2/a.apk"))
        assertTrue(trusts("https://objects.githubusercontent.com/x/y/a.apk"))
    }

    @Test
    fun `plain http is refused even on a trusted host`() {
        assertFalse(trusts("http://gitee.com/a.apk"))
        assertFalse(trusts("http://objects.githubusercontent.com/a.apk"))
    }

    @Test
    fun `foreign hosts are refused`() {
        assertFalse(trusts("https://evil.example.com/a.apk"))
        assertFalse(trusts("https://gitee.com.evil.example/a.apk"))
        assertFalse(trusts("https://notgitee.com/a.apk"))
        assertFalse(trusts(""))
        assertFalse(trusts("not a url"))
    }
}
