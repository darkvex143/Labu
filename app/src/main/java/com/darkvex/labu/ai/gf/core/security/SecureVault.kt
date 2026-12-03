package com.darkvex.labu.ai.gf.core.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts and decrypts sensitive API keys / bot tokens using Android Keystore AES-256-GCM.
 * Encrypted blobs are stored inside the single main JSON config file so no extra secret files exist.
 */
class SecureVault(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) {
    private val lock = Any()

    fun encrypt(plaintext: String): String {
        if (plaintext.isBlank()) return ""
        return synchronized(lock) {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
            val combined = ByteArray(1 + iv.size + encrypted.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
            PREFIX_ENC + Base64.encodeToString(combined, Base64.NO_WRAP)
        }
    }

    fun decrypt(ciphertext: String): String {
        if (ciphertext.isBlank()) return ""
        if (!ciphertext.startsWith(PREFIX_ENC)) return ciphertext
        return synchronized(lock) {
            runCatching {
                val payload = Base64.decode(ciphertext.removePrefix(PREFIX_ENC), Base64.NO_WRAP)
                if (payload.size < 2) return@runCatching ""
                val ivLen = payload[0].toInt() and 0xFF
                if (payload.size <= 1 + ivLen) return@runCatching ""
                val iv = payload.copyOfRange(1, 1 + ivLen)
                val encrypted = payload.copyOfRange(1 + ivLen, payload.size)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
                String(cipher.doFinal(encrypted), StandardCharsets.UTF_8)
            }.getOrDefault("")
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "labu_ai_master_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val PREFIX_ENC = "enc:v1:"
    }
}
