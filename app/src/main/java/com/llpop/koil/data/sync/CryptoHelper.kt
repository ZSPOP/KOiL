package com.llpop.koil.data.sync

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore AES-GCM encryption (for the cloud-sync app password).
 * - The key never leaves the hardware security area, so the ciphertext can safely live in DataStore;
 * - encryption failures (Keystore exception / unsupported device) return null, and the caller falls back to plaintext storage and flags it.
 */
object CryptoHelper {

    private const val KEY_ALIAS = "KOiL-sync-app-password"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_LENGTH_BYTES = 12
    private const val TAG_LENGTH_BITS = 128

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return kg.generateKey()
    }

    /** Encrypts plaintext → Base64(IV + ciphertext); null on failure */
    fun encrypt(plain: String): String? = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        Base64.encodeToString(iv + ct, Base64.NO_WRAP)
    }.getOrNull()

    /** Decrypts Base64(IV + ciphertext) → plaintext; null on failure (key changed / corrupted ciphertext) */
    fun decrypt(encoded: String): String? = runCatching {
        val raw = Base64.decode(encoded, Base64.NO_WRAP)
        // There must be room for at least the IV and one GCM tag, otherwise copyOfRange throws IllegalArgumentException.
        // Anything this short can only be a truncated backup or one not encrypted with this device's key, so return null as a "decryption failure"
        // and let the caller fall back — do not let the exception cross runCatching's semantic boundary (callers treat any null as failure).
        if (raw.size < IV_LENGTH_BYTES + TAG_LENGTH_BITS / 8) return@runCatching null
        val iv = raw.copyOfRange(0, IV_LENGTH_BYTES)
        val ct = raw.copyOfRange(IV_LENGTH_BYTES, raw.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_LENGTH_BITS, iv))
        String(cipher.doFinal(ct), Charsets.UTF_8)
    }.getOrNull()
}
