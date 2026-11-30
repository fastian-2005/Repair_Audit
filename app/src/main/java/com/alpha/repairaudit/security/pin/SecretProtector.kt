package com.alpha.repairaudit.security.pin

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.nio.ByteBuffer
import java.security.InvalidAlgorithmParameterException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.ProviderException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

/**
 * Security backing level reported by Android Keystore [KeyInfo] inspection.
 */
enum class KeySecurityLevel(
    val isHardwareBacked: Boolean,
    val displayLabel: String
) {
    /** Key resides in a dedicated StrongBox hardware security module (API 28+, verified on API 31+). */
    STRONGBOX(
        isHardwareBacked = true,
        displayLabel = "Hardware-backed (StrongBox)"
    ),

    /** Key resides in a Trusted Execution Environment (TEE) (verified on API 31+). */
    TRUSTED_ENVIRONMENT(
        isHardwareBacked = true,
        displayLabel = "Hardware-backed (Trusted Execution Environment)"
    ),

    /**
     * Key is inside secure hardware (API 26-30 `isInsideSecureHardware == true` or API 31+
     * `SECURITY_LEVEL_UNKNOWN_SECURE`), where TEE vs StrongBox cannot be distinguished by API.
     */
    HARDWARE_BACKED_UNSPECIFIED(
        isHardwareBacked = true,
        displayLabel = "Hardware-backed (Secure Hardware)"
    ),

    /**
     * Key is managed by software Android Keystore only (for example on emulators or devices
     * without hardware Keymaster/TEE). Provides OS/keystore boundary isolation, not hardware isolation.
     */
    SOFTWARE(
        isHardwareBacked = false,
        displayLabel = "Software-backed Android Keystore (Lower Assurance)"
    ),

    /** Key does not yet exist or its Keystore security level could not be determined. */
    UNKNOWN(
        isHardwareBacked = false,
        displayLabel = "Unknown Keystore Security Level"
    )
}

/**
 * Detailed Keystore security level report for [SecretProtector].
 */
data class KeystoreSecurityInfo(
    val securityLevel: KeySecurityLevel,
    val isHardwareBacked: Boolean,
    val keyAlias: String?,
    val keyExists: Boolean,
    val apiLevel: Int,
    val assuranceSummary: String,
    val lowerAssuranceDisclosure: String? = null
)

/**
 * Thrown when [AndroidKeystoreSecretProtector] is configured with `allowSoftwareFallback = false`
 * and the device cannot back the AES key in StrongBox or TEE secure hardware.
 */
class HardwareKeystoreRequiredException(message: String) : SecurityException(message)

/**
 * Encrypts and authenticates sensitive credential blobs before persisting to disk.
 */
interface SecretProtector {
    fun encrypt(plaintext: ByteArray): String
    fun decrypt(encodedPayload: String): ByteArray

    fun inspectKeySecurity(): KeystoreSecurityInfo = KeystoreSecurityInfo(
        securityLevel = KeySecurityLevel.UNKNOWN,
        isHardwareBacked = false,
        keyAlias = null,
        keyExists = false,
        apiLevel = Build.VERSION.SDK_INT,
        assuranceSummary = "Custom or test SecretProtector; Android Keystore hardware backing is not verified.",
        lowerAssuranceDisclosure = "Custom SecretProtector does not guarantee hardware-backed key storage."
    )
}

/**
 * Abstraction over Android Keystore key lifecycle and [KeyInfo] inspection so hardware vs
 * software-backed behavior and fallback can be verified deterministically in unit tests.
 */
interface KeyStoreOperations {
    fun getExistingKey(alias: String): SecretKey?
    fun generateKey(alias: String, requestStrongBox: Boolean): SecretKey
    fun deleteKey(alias: String)
    fun inspectKey(key: SecretKey): KeySecurityLevel
}

/**
 * Production [KeyStoreOperations] using `AndroidKeyStore`, StrongBox preference on API 28+,
 * and [KeyInfo] security-level inspection (`KeyInfo.getSecurityLevel()` on API 31+,
 * `KeyInfo.isInsideSecureHardware()` on API 26-30).
 */
class DefaultAndroidKeyStoreOperations(
    private val apiLevel: Int = Build.VERSION.SDK_INT
) : KeyStoreOperations {

    override fun getExistingKey(alias: String): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return keyStore.getKey(alias, null) as? SecretKey
    }

    override fun generateKey(alias: String, requestStrongBox: Boolean): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val builder = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(AES_KEY_SIZE_BITS)
            .setRandomizedEncryptionRequired(true)

        if (requestStrongBox &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            apiLevel >= Build.VERSION_CODES.P
        ) {
            builder.setIsStrongBoxBacked(true)
        }

        generator.init(builder.build())
        return generator.generateKey()
    }

    override fun deleteKey(alias: String) {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (keyStore.containsAlias(alias)) {
            keyStore.deleteEntry(alias)
        }
    }

    override fun inspectKey(key: SecretKey): KeySecurityLevel {
        return try {
            val algorithm = key.algorithm.ifBlank { KeyProperties.KEY_ALGORITHM_AES }
            val factory = SecretKeyFactory.getInstance(algorithm, ANDROID_KEYSTORE)
            val keyInfo = factory.getKeySpec(key, KeyInfo::class.java) as KeyInfo
            mapKeyInfoSecurityLevel(keyInfo, apiLevel)
        } catch (_: Exception) {
            KeySecurityLevel.UNKNOWN
        }
    }

    internal companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val AES_KEY_SIZE_BITS = 256

        fun mapKeyInfoSecurityLevel(keyInfo: KeyInfo, apiLevel: Int): KeySecurityLevel {
            return if (
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                apiLevel >= Build.VERSION_CODES.S
            ) {
                when (keyInfo.securityLevel) {
                    KeyProperties.SECURITY_LEVEL_STRONGBOX -> KeySecurityLevel.STRONGBOX
                    KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> KeySecurityLevel.TRUSTED_ENVIRONMENT
                    KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE -> KeySecurityLevel.HARDWARE_BACKED_UNSPECIFIED
                    KeyProperties.SECURITY_LEVEL_SOFTWARE -> KeySecurityLevel.SOFTWARE
                    else -> KeySecurityLevel.UNKNOWN
                }
            } else {
                @Suppress("DEPRECATION")
                if (keyInfo.isInsideSecureHardware) {
                    KeySecurityLevel.HARDWARE_BACKED_UNSPECIFIED
                } else {
                    KeySecurityLevel.SOFTWARE
                }
            }
        }
    }
}

/**
 * Android Keystore AES-256-GCM protector wrapping stored PBKDF2 PIN verifiers (B5.2).
 *
 * Security behavior:
 * - On API 28+, requests StrongBox backing when [preferStrongBox] is true and falls back to
 *   standard Android Keystore (TEE or software depending on device hardware) if StrongBox is
 *   unavailable.
 * - Inspects actual key backing via [KeyInfo] rather than assuming hardware storage.
 * - Supports software-backed Android Keystore encryption by default ([allowSoftwareFallback] = true)
 *   while explicitly reporting lower assurance in [inspectKeySecurity], or rejects non-hardware
 *   keys when [allowSoftwareFallback] is set to false.
 */
class AndroidKeystoreSecretProtector(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
    private val preferStrongBox: Boolean = true,
    private val allowSoftwareFallback: Boolean = true,
    private val apiLevel: Int = Build.VERSION.SDK_INT,
    private val keyStoreOps: KeyStoreOperations = DefaultAndroidKeyStoreOperations(apiLevel)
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

    override fun inspectKeySecurity(): KeystoreSecurityInfo = synchronized(lock) {
        val existing = try {
            keyStoreOps.getExistingKey(keyAlias)
        } catch (_: Exception) {
            null
        }
        if (existing == null) {
            return@synchronized KeystoreSecurityInfo(
                securityLevel = KeySecurityLevel.UNKNOWN,
                isHardwareBacked = false,
                keyAlias = keyAlias,
                keyExists = false,
                apiLevel = apiLevel,
                assuranceSummary = "Key '$keyAlias' has not been generated yet.",
                lowerAssuranceDisclosure = "Hardware backing can only be verified after key generation on device."
            )
        }
        val level = keyStoreOps.inspectKey(existing)
        buildSecurityInfo(level = level)
    }

    /**
     * Ensures the key exists and returns its verified [KeystoreSecurityInfo].
     */
    fun ensureKeyAndInspectSecurity(): KeystoreSecurityInfo = synchronized(lock) {
        val key = getOrCreateKey()
        val level = keyStoreOps.inspectKey(key)
        buildSecurityInfo(level = level)
    }

    private fun getOrCreateKey(): SecretKey {
        val existing = keyStoreOps.getExistingKey(keyAlias)
        if (existing != null) {
            if (!allowSoftwareFallback) {
                val existingLevel = keyStoreOps.inspectKey(existing)
                if (!existingLevel.isHardwareBacked) {
                    throw HardwareKeystoreRequiredException(
                        "Existing Keystore key '$keyAlias' is ${existingLevel.displayLabel}, " +
                            "which does not satisfy mandatory hardware-backed storage."
                    )
                }
            }
            return existing
        }

        val generated = if (preferStrongBox && apiLevel >= Build.VERSION_CODES.P) {
            try {
                keyStoreOps.generateKey(keyAlias, requestStrongBox = true)
            } catch (ex: Exception) {
                if (isStrongBoxUnavailable(ex)) {
                    keyStoreOps.generateKey(keyAlias, requestStrongBox = false)
                } else {
                    throw ex
                }
            }
        } else {
            keyStoreOps.generateKey(keyAlias, requestStrongBox = false)
        }

        val generatedLevel = keyStoreOps.inspectKey(generated)
        if (!allowSoftwareFallback && !generatedLevel.isHardwareBacked) {
            runCatching { keyStoreOps.deleteKey(keyAlias) }
            throw HardwareKeystoreRequiredException(
                "Device Android Keystore generated '${generatedLevel.displayLabel}' for '$keyAlias', " +
                    "and software fallback is disabled."
            )
        }

        return generated
    }

    private fun isStrongBoxUnavailable(ex: Exception): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && ex is StrongBoxUnavailableException) {
            return true
        }
        if (ex is ProviderException || ex is KeyStoreException || ex is InvalidAlgorithmParameterException) {
            return true
        }
        return ex.cause is Exception && ex.cause != ex && isStrongBoxUnavailable(ex.cause as Exception)
    }

    private fun buildSecurityInfo(level: KeySecurityLevel): KeystoreSecurityInfo {
        val summary = when (level) {
            KeySecurityLevel.STRONGBOX ->
                "AES-256-GCM key '$keyAlias' is verified StrongBox hardware-backed."
            KeySecurityLevel.TRUSTED_ENVIRONMENT ->
                "AES-256-GCM key '$keyAlias' is verified TEE hardware-backed (StrongBox unavailable or unused)."
            KeySecurityLevel.HARDWARE_BACKED_UNSPECIFIED ->
                "AES-256-GCM key '$keyAlias' is inside secure hardware (API $apiLevel)."
            KeySecurityLevel.SOFTWARE ->
                "AES-256-GCM key '$keyAlias' is software-backed in Android Keystore (not hardware-backed)."
            KeySecurityLevel.UNKNOWN ->
                "AES-256-GCM key '$keyAlias' security backing level could not be verified."
        }
        val disclosure = if (!level.isHardwareBacked) {
            "Lower assurance: hardware backing (StrongBox/TEE) is unavailable or unverified on this device; " +
                "keys reside in software Android Keystore only and cannot claim hardware isolation."
        } else {
            null
        }
        return KeystoreSecurityInfo(
            securityLevel = level,
            isHardwareBacked = level.isHardwareBacked,
            keyAlias = keyAlias,
            keyExists = true,
            apiLevel = apiLevel,
            assuranceSummary = summary,
            lowerAssuranceDisclosure = disclosure
        )
    }

    companion object {
        private const val DEFAULT_KEY_ALIAS = "repair_audit_pin_verifier_aes_gcm"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
    }
}
