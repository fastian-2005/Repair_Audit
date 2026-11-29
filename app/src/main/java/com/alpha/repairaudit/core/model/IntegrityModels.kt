package com.alpha.repairaudit.core.model

data class ChainEntry(
    val sessionId: String,
    val sequence: Int,
    val evidenceId: String,
    val previousHash: String?,
    val recordHash: String,
    val serializationVersion: Int = 1
)

data class SignedHead(
    val sessionId: String,
    val headSequence: Int,
    val headHash: String,
    val entryCount: Int,
    val signatureBase64: String?,
    val keyAlias: String?,
    val algorithm: String?,
    val signedAtEpochMillis: Long
)

data class BaselineReceipt(
    val sessionId: String,
    val baselineScanId: String,
    val inventoryDigest: String,
    val receiptHash: String,
    val signatureBase64: String?,
    val keyAlias: String?,
    val issuedAtEpochMillis: Long
)

sealed interface BaselineReceiptResult {
    data class Issued(val receipt: BaselineReceipt, val alreadyIssued: Boolean) : BaselineReceiptResult
    data class Rejected(val reason: BaselineReceiptRejection, val message: String?) : BaselineReceiptResult
}

enum class BaselineReceiptRejection { SESSION_NOT_FOUND, BASELINE_NOT_FOUND, RECEIPT_CONFLICT }

sealed interface SealResult {
    data class Sealed(
        val sessionId: String,
        val chainLength: Int,
        val headSequence: Int,
        val headHash: String,
        val signature: SignatureStatus,
        val alreadySealed: Boolean
    ) : SealResult

    data class Rejected(val reason: SealRejection, val message: String?) : SealResult
}

enum class SealRejection { SESSION_NOT_FOUND, SESSION_NOT_COMPLETED, CHAIN_CONFLICT, EVIDENCE_REFERENCE_INVALID }
enum class SignatureStatus { SIGNED, UNAVAILABLE }

sealed interface ChainAppendResult {
    data class Appended(val entries: List<ChainEntry>, val alreadyPresent: Boolean) : ChainAppendResult
    data object ChainConflict : ChainAppendResult
}

sealed interface SignedHeadSaveResult {
    data class Stored(val head: SignedHead, val alreadyStored: Boolean) : SignedHeadSaveResult
    data object ImmutableConflict : SignedHeadSaveResult
}

sealed interface BaselineReceiptSaveResult {
    data class Stored(val receipt: BaselineReceipt, val alreadyStored: Boolean) : BaselineReceiptSaveResult
    data object ImmutableConflict : BaselineReceiptSaveResult
}

sealed interface ChainVerification {
    data class Valid(val length: Int, val headHash: String, val signature: ChainSignature) : ChainVerification
    data class Invalid(val failures: List<ChainFailure>) : ChainVerification
}

enum class ChainSignature { VALID, NOT_SIGNED, UNAVAILABLE }

sealed interface ChainFailure {
    data object EmptyChain : ChainFailure
    data class SequenceGap(val expected: Int, val found: Int) : ChainFailure
    data class LinkMismatch(val sequence: Int) : ChainFailure
    data class HashMismatch(val sequence: Int) : ChainFailure
    data class MissingEvidence(val evidenceId: String) : ChainFailure
    data class UnchainedEvidence(val evidenceId: String) : ChainFailure
    data object HeadMismatch : ChainFailure
    data object SignatureInvalid : ChainFailure
    data object SigningKeyMissing : ChainFailure
}
