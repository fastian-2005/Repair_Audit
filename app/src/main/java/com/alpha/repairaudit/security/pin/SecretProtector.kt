package com.alpha.repairaudit.security.pin

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.ByteBuffer
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts and authenticates sensitive credential blobs before persisting to disk.
 */
interface SecretProtector {
    fun encrypt(plaintext: ByteArray): String
    fun decrypt(encodedPayload: String): ByteArray
}

/**
 * Android Keystore AES-256-GCM protector wrapping stored PBKDF2 PIN verifiers (B5.2).
 */
class AndroidKeystoreSecretProtector(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : SecretProtector {

    private val lock = Any()

    override fun encrypt(plaintext: ByteArray): String = synchronized(lock) {
        val key = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)

        val buffer = ByteBuffer.allocate(4 + iv.size + ciphertext.size)
        buffer.putInt(iv.size)
        buffer.put(iv)
        buffer.put(ciphertext)
        Base64.getEncoder().encodeToString(buffer.array())
    }

    override fun decrypt(encodedPayload: String): ByteArray = synchronized(lock) {
        val raw = Base64.getDecoder().decode(encodedPayload)
        val buffer = ByteBuffer.wrap(raw)
        require(buffer.remaining() >= 4) { "Corrupted encrypted payload header" }
        val ivLength = buffer.getInt()
        require(ivLength in 12..32 && buffer.remaining() > ivLength) {
            "Invalid GCM IV length"
        }
        val iv = ByteArray(ivLength)
        buffer.get(iv)
        val ciphertext = ByteArray(buffer.remaining())
        buffer.get(ciphertext)

        val key = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        cipher.doFinal(ciphertext)
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(AES_KEY_SIZE_BITS)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "repair_audit_pin_verifier_aes_gcm"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
        private const val AES_KEY_SIZE_BITS = 256
    }
}
