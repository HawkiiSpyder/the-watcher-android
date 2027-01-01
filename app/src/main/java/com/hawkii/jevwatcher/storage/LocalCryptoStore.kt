package com.hawkii.jevwatcher.storage

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed device-bound AES-256-GCM encryption via Android Keystore.
 * Encrypts all saved visual snapshots (.enc) and OCR/guard log text at rest,
 * and wipes transient plaintext byte arrays promptly.
 */
object LocalCryptoStore {

    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "jev_watcher_local_aes256"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_LENGTH = 12
    private const val TAG_LENGTH_BITS = 128
    private const val ENC_PREFIX = "enc:v1:"

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    fun encryptBytes(plaintext: ByteArray): ByteArray? {
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(plaintext)
            ByteArray(iv.size + ciphertext.size).also { out ->
                System.arraycopy(iv, 0, out, 0, iv.size)
                System.arraycopy(ciphertext, 0, out, iv.size, ciphertext.size)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun decryptBytes(blob: ByteArray): ByteArray? {
        if (blob.size <= IV_LENGTH) return null
        return try {
            val iv = blob.copyOfRange(0, IV_LENGTH)
            val ciphertext = blob.copyOfRange(IV_LENGTH, blob.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_LENGTH_BITS, iv))
            cipher.doFinal(ciphertext)
        } catch (_: Exception) {
            null
        }
    }

    private const val REDACTED_FALLBACK = "[encryption unavailable - redacted]"

    fun encryptString(plaintext: String): String {
        if (plaintext.isEmpty() || plaintext.startsWith(ENC_PREFIX) || plaintext == REDACTED_FALLBACK) return plaintext
        val raw = plaintext.toByteArray(StandardCharsets.UTF_8)
        return try {
            // Fail-closed: NEVER fall back to storing unencrypted plaintext if Keystore is unavailable
            val enc = encryptBytes(raw) ?: return REDACTED_FALLBACK
            ENC_PREFIX + Base64.encodeToString(enc, Base64.NO_WRAP)
        } finally {
            Arrays.fill(raw, 0.toByte())
        }
    }

    fun decryptString(stored: String): String {
        if (!stored.startsWith(ENC_PREFIX)) return stored
        val b64 = stored.removePrefix(ENC_PREFIX)
        return try {
            val blob = Base64.decode(b64, Base64.NO_WRAP)
            val plain = decryptBytes(blob) ?: return "[encrypted record]"
            try {
                String(plain, StandardCharsets.UTF_8)
            } finally {
                Arrays.fill(plain, 0.toByte())
            }
        } catch (_: Exception) {
            "[encrypted record]"
        }
    }
}

