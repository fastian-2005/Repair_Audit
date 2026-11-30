package com.alpha.repairaudit.security.pin

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

class Pbkdf2PinHasherTest {

    private val hasher = Pbkdf2PinHasher(
        iterations = 10_000,  // Low count for fast tests
        saltLengthBytes = 16,
        keyLengthBits = 256,
        secureRandom = SecureRandom()
    )

    @Test
    fun createVerifier_producesNonBlankFieldsAndDoesNotExposePinInOutput() {
        val record = hasher.createVerifier("2580".toCharArray())
        assertTrue(record.saltBase64.isNotBlank())
        assertTrue(record.derivedKeyBase64.isNotBlank())
        assertFalse(record.saltBase64.contains("2580"))
        assertFalse(record.derivedKeyBase64.contains("2580"))
        assertTrue(record.iterations >= 10_000)
        assertTrue(record.createdAtEpochMillis > 0L)
    }

    @Test
    fun createVerifier_twoCalls_produceDifferentSaltsAndDerivedKeys() {
        val r1 = hasher.createVerifier("2580".toCharArray())
        val r2 = hasher.createVerifier("2580".toCharArray())
        assertNotEquals(r1.saltBase64, r2.saltBase64)
        assertNotEquals(r1.derivedKeyBase64, r2.derivedKeyBase64)
    }

    @Test
    fun verify_correctPin_returnsTrue() {
        val record = hasher.createVerifier("7531".toCharArray())
        assertTrue(hasher.verify("7531".toCharArray(), record))
    }

    @Test
    fun verify_wrongPin_returnsFalse() {
        val record = hasher.createVerifier("7531".toCharArray())
        assertFalse(hasher.verify("7532".toCharArray(), record))
        assertFalse(hasher.verify("".toCharArray(), record))
        assertFalse(hasher.verify("12345".toCharArray(), record))
    }

    @Test
    fun verify_scrubsInputArrayAfterVerification() {
        val chars = "2580".toCharArray()
        val record = hasher.createVerifier("2580".toCharArray())
        hasher.verify(chars, record)
        // After verify, the char array should be scrubbed (all null/zero chars)
        assertTrue(chars.all { it == '\u0000' })
    }

    @Test
    fun createVerifier_scrubsCharArrayAfterCreation() {
        val chars = "9753".toCharArray()
        hasher.createVerifier(chars)
        assertTrue(chars.all { it == '\u0000' })
    }

    @Test
    fun encode_decode_roundtrip_preservesAllFields() {
        val original = hasher.createVerifier("4682".toCharArray())
        val encoded = original.encode()
        val decoded = PinVerifierRecord.decode(encoded)
        assertNotNull(decoded)
        checkNotNull(decoded)
        assertTrue(encoded.isNotBlank())
        // Decoded fields must match
        assert(decoded.algorithm == original.algorithm)
        assert(decoded.iterations == original.iterations)
        assert(decoded.saltBase64 == original.saltBase64)
        assert(decoded.derivedKeyBase64 == original.derivedKeyBase64)
        assert(decoded.createdAtEpochMillis == original.createdAtEpochMillis)
    }

    @Test
    fun decode_malformedString_returnsNull() {
        assertTrue(PinVerifierRecord.decode("") == null)
        assertTrue(PinVerifierRecord.decode("v1|algo|notanint|salt|key") == null)
        assertTrue(PinVerifierRecord.decode("v2|algo|10000|salt|key|12345") == null)
        assertTrue(PinVerifierRecord.decode("garbage") == null)
    }

    @Test
    fun verify_afterDecodeEncodeCycle_correctPinStillVerifies() {
        val record = hasher.createVerifier("3579".toCharArray())
        val reloaded = PinVerifierRecord.decode(record.encode())
        checkNotNull(reloaded)
        assertTrue(hasher.verify("3579".toCharArray(), reloaded))
        assertFalse(hasher.verify("3578".toCharArray(), reloaded))
    }
}
