package com.alpha.repairaudit.security.pin

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Serialized PBKDF2 verifier metadata. Never holds the original PIN.
 */
data class PinVerifierRecord(
    val algorithm: String,
    val iterations: Int,
    val saltBase64: String,
    val derivedKeyBase64: String,
    val createdAtEpochMillis: Long
) {
    fun encode(): String = listOf(
        FORMAT_VERSION,
        algorithm,
        iterations.toString(),
        saltBase64,
        derivedKeyBase64,
        createdAtEpochMillis.toString()
    ).joinToString(SEPARATOR)

    companion object {
        private const val FORMAT_VERSION = "v1"
        private const val SEPARATOR = "|"

        fun decode(encoded: String): PinVerifierRecord? {
            val parts = encoded.split(SEPARATOR)
            if (parts.size != 6 || parts[0] != FORMAT_VERSION) return null
            val iterations = parts[2].toIntOrNull() ?: return null
            val createdAt = parts[5].toLongOrNull() ?: return null
            if (parts[1].isBlank() || parts[3].isBlank() || parts[4].isBlank()) return null
            return PinVerifierRecord(
                algorithm = parts[1],
                iterations = iterations,
                saltBase64 = parts[3],
                derivedKeyBase64 = parts[4],
                createdAtEpochMillis = createdAt
            )
        }
    }
}

/**
 * Generates random cryptographic salts and derives/verifies PIN verifiers using PBKDF2-HMAC-SHA256
 * with constant-time comparison (B5.2).
 */
class Pbkdf2PinHasher(
    private val algorithm: String = DEFAULT_ALGORITHM,
    private val iterations: Int = DEFAULT_ITERATIONS,
    private val saltLengthBytes: Int = DEFAULT_SALT_BYTES,
    private val keyLengthBits: Int = DEFAULT_KEY_LENGTH_BITS,
    private val secureRandom: SecureRandom = SecureRandom(),
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    init {
        require(iterations >= 10_000) { "PBKDF2 iteration count must be >= 10,000" }
        require(saltLengthBytes >= 16) { "Salt length must be at least 16 bytes (128 bits)" }
        require(keyLengthBits >= 128) { "Derived key length must be at least 128 bits" }
    }

    /**
     * Generates a fresh random salt and computes a PBKDF2 verifier for [pinChars].
     * Scrubs [pinChars] in a `finally` block after derivation.
     */
    fun createVerifier(pinChars: CharArray): PinVerifierRecord {
        val salt = ByteArray(saltLengthBytes)
        secureRandom.nextBytes(salt)
        val derivedKey = deriveKey(pinChars, salt, iterations, algorithm, keyLengthBits)
        return try {
            val encoder = Base64.getEncoder()
            PinVerifierRecord(
                algorithm = algorithm,
                iterations = iterations,
                saltBase64 = encoder.encodeToString(salt),
                derivedKeyBase64 = encoder.encodeToString(derivedKey),
                createdAtEpochMillis = clock()
            )
        } finally {
            salt.fill(0)
            derivedKey.fill(0)
            pinChars.fill('\u0000')
        }
    }

    /**
     * Verifies [candidatePinChars] against [record] using constant-time byte comparison.
     * Scrubs [candidatePinChars] in a `finally` block.
     */
    fun verify(candidatePinChars: CharArray, record: PinVerifierRecord): Boolean {
        val decoder = Base64.getDecoder()
        val salt = try {
            decoder.decode(record.saltBase64)
        } catch (_: IllegalArgumentException) {
            candidatePinChars.fill('\u0000')
            return false
        }
        val expectedKey = try {
            decoder.decode(record.derivedKeyBase64)
        } catch (_: IllegalArgumentException) {
            salt.fill(0)
            candidatePinChars.fill('\u0000')
            return false
        }
        if (salt.isEmpty() || expectedKey.isEmpty() || record.iterations <= 0) {
            salt.fill(0)
            expectedKey.fill(0)
            candidatePinChars.fill('\u0000')
            return false
        }

        val candidateKey = deriveKey(
            pinChars = candidatePinChars,
            salt = salt,
            iterations = record.iterations,
            algorithm = record.algorithm,
            keyLengthBits = expectedKey.size * 8
        )
        return try {
            MessageDigest.isEqual(expectedKey, candidateKey)
        } finally {
            salt.fill(0)
            expectedKey.fill(0)
            candidateKey.fill(0)
            candidatePinChars.fill('\u0000')
        }
    }

    private fun deriveKey(
        pinChars: CharArray,
        salt: ByteArray,
        iterations: Int,
        algorithm: String,
        keyLengthBits: Int
    ): ByteArray {
        val spec = PBEKeySpec(pinChars, salt, iterations, keyLengthBits)
        return try {
            val factory = SecretKeyFactory.getInstance(algorithm)
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    companion object {
        const val DEFAULT_ALGORITHM = "PBKDF2WithHmacSHA256"
        const val DEFAULT_ITERATIONS = 120_000
        const val DEFAULT_SALT_BYTES = 16
        const val DEFAULT_KEY_LENGTH_BITS = 256
    }
}
