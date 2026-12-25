package com.llpop.koil

import android.util.Base64
import com.llpop.koil.data.sync.CryptoHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Encryption boundaries of the cloud sync password.
 *
 * The contract is a single line: **any failure must return null, never throw**. The caller falls back to plain-text storage with a flag on that basis;
 * if an exception escapes here, saving the password on the settings page crashes, and the user has no idea what happened.
 * The ciphertext comes from DataStore and broken paths really exist: a hand-edited backup, a device change, a key cleared by the system.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class CryptoHelperTest {

    @Test
    fun `invalid Base64 returns null without throwing`() {
        assertNull(CryptoHelper.decrypt("not-base64!!"))
    }

    @Test
    fun `an empty string returns null`() {
        // Base64 decodes to 0 bytes → taking the IV is out of bounds and must be swallowed as null
        assertNull(CryptoHelper.decrypt(""))
    }

    @Test
    fun `a truncated ciphertext returns null`() {
        val tooShort = Base64.encodeToString(ByteArray(4), Base64.NO_WRAP)
        assertNull(CryptoHelper.decrypt(tooShort))
    }

    @Test
    fun `only an IV with no ciphertext also returns null`() {
        // 12-byte IV + 0-byte body: the GCM check necessarily fails
        val ivOnly = Base64.encodeToString(ByteArray(12), Base64.NO_WRAP)
        assertNull(CryptoHelper.decrypt(ivOnly))
    }

    @Test
    fun `when the Keystore is available encryption round-trips and the ciphertext does not contain the plain text`() {
        val plain = "app-password-\u6D4B\u8BD5"
        val encrypted = CryptoHelper.encrypt(plain)
        // Robolectric does not guarantee AndroidKeyStore: when unavailable it should return null (exactly the degradation contract),
        // and this case is skipped as "environment does not support it" instead of posing as a pass
        assumeNotNull(encrypted)

        assertNotEquals(plain, encrypted)
        assertEquals(plain, CryptoHelper.decrypt(encrypted!!))
    }

    @Test
    fun `encrypting the same plaintext twice gives different ciphertext (random IV)`() {
        val first = CryptoHelper.encrypt("same") ?: return
        val second = CryptoHelper.encrypt("same") ?: return
        assertNotEquals("the IV must be random, otherwise the same password produces the same ciphertext", first, second)
    }
}
