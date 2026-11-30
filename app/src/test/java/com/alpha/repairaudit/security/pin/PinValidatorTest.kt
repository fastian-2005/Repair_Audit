package com.alpha.repairaudit.security.pin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PinValidatorTest {

    @Test
    fun validate_bothValid_returnsValid() {
        assertTrue(PinValidator.validate("2580", "2580") is PinValidationResult.Valid)
        assertTrue(PinValidator.validate("123578", "123578") is PinValidationResult.Valid)
        assertTrue(PinValidator.validate("97531246", "97531246") is PinValidationResult.Valid)
    }

    @Test
    fun validate_emptyPin_returnsErrorOnPinField() {
        val result = PinValidator.validate("", "") as PinValidationResult.Invalid
        assertTrue(result.pinError != null)
    }

    @Test
    fun validate_shortPin_returnsLengthError() {
        val result = PinValidator.validate("12", "12") as PinValidationResult.Invalid
        assertTrue(result.pinError!!.contains("at least ${PinValidator.MIN_PIN_LENGTH}"))
    }

    @Test
    fun validate_longPin_returnsLengthError() {
        val result = PinValidator.validate("123456789", "123456789") as PinValidationResult.Invalid
        assertTrue(result.pinError!!.contains("at most ${PinValidator.MAX_PIN_LENGTH}"))
    }

    @Test
    fun validate_nonNumericPin_returnsError() {
        val result = PinValidator.validate("ab12", "ab12") as PinValidationResult.Invalid
        assertTrue(result.pinError!!.lowercase().contains("numeric") || result.pinError!!.lowercase().contains("digit"))
    }

    @Test
    fun validate_repeatedDigits_returnsStrengthError() {
        val result = PinValidator.validate("0000", "0000") as PinValidationResult.Invalid
        assertTrue(result.pinError != null)
    }

    @Test
    fun validate_ascendingSequence_returnsStrengthError() {
        val result = PinValidator.validate("1234", "1234") as PinValidationResult.Invalid
        assertTrue(result.pinError != null)
    }

    @Test
    fun validate_descendingSequence_returnsStrengthError() {
        val result = PinValidator.validate("4321", "4321") as PinValidationResult.Invalid
        assertTrue(result.pinError != null)
    }

    @Test
    fun validate_mismatchedConfirm_returnsConfirmError() {
        val result = PinValidator.validate("2580", "2581") as PinValidationResult.Invalid
        assertNull(result.pinError)
        assertTrue(result.confirmError!!.contains("match"))
    }

    @Test
    fun validate_emptyConfirm_returnsConfirmError() {
        val result = PinValidator.validate("2580", "") as PinValidationResult.Invalid
        assertNull(result.pinError)
        assertTrue(result.confirmError != null)
    }

    @Test
    fun validateSinglePin_acceptsEdgeCaseBoundaryPins() {
        // Exactly 4 digits non-sequential, non-repeating
        assertNull(PinValidator.validateSinglePin("2580"))
        // Exactly 8 digits
        assertNull(PinValidator.validateSinglePin("97531246"))
    }

    @Test
    fun validateSinglePin_ascending5digit_returnsError() {
        // 5-digit ascending sequence
        assertTrue(PinValidator.validateSinglePin("12345") != null)
    }

    @Test
    fun validateSinglePin_nonSequentialAfterEdge_returnsNull() {
        // Not all same, not ascending, not descending
        assertNull(PinValidator.validateSinglePin("1357"))
        assertNull(PinValidator.validateSinglePin("9630"))
    }
}
