package com.alpha.repairaudit.security.integrity

sealed interface SignResult {
    data class Signed(
        val signatureBase64: String,
        val keyAlias: String,
        val algorithm: String,
        val hardwareBacked: Boolean?
    ) : SignResult

    data class Unavailable(val reason: String) : SignResult
}

enum class SignatureCheck { VALID, INVALID, KEY_MISSING, UNAVAILABLE }

interface Signer {
    suspend fun sign(message: ByteArray): SignResult
    suspend fun verify(message: ByteArray, signatureBase64: String, keyAlias: String): SignatureCheck
}
