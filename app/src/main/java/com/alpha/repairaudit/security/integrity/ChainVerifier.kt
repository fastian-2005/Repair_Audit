package com.alpha.repairaudit.security.integrity

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.EvidenceRepository
import com.alpha.repairaudit.core.repository.IntegrityChainRepository
class ChainVerifier(
    private val chains: IntegrityChainRepository,
    private val evidence: EvidenceRepository,
    private val signer: Signer
) {
    suspend fun verify(sessionId: String): ChainVerification {
        val entries = chains.getChain(sessionId).sortedBy { it.sequence }
        if (entries.isEmpty()) return ChainVerification.Invalid(listOf(ChainFailure.EmptyChain))
        val failures = mutableListOf<ChainFailure>()
        var signatureStatus = ChainSignature.NOT_SIGNED
        val records = evidence.getEvidence(RecordScope.Session(sessionId)).associateBy { it.id }
        var previousHash: String? = null
        entries.forEachIndexed { expectedSequence, entry ->
            if (entry.sequence != expectedSequence) {
                failures += ChainFailure.SequenceGap(expectedSequence, entry.sequence)
            }
            if (entry.serializationVersion != ChainBuilder.SERIALIZATION_VERSION)
                failures += ChainFailure.HashMismatch(entry.sequence)
            if (entry.previousHash != previousHash) failures += ChainFailure.LinkMismatch(entry.sequence)
            val record = records[entry.evidenceId]
            if (record == null) {
                failures += ChainFailure.MissingEvidence(entry.evidenceId)
            } else {
                val calculated = ChainBuilder.sha256Hex(CanonicalSerializer.chainHashInput(
                    sessionId, entry.sequence, entry.previousHash, CanonicalSerializer.evidence(record)))
                if (calculated != entry.recordHash) failures += ChainFailure.HashMismatch(entry.sequence)
            }
            previousHash = entry.recordHash
        }
        val chainIds = entries.mapTo(mutableSetOf()) { it.evidenceId }
        records.keys.filter { it !in chainIds }.sorted().forEach { failures += ChainFailure.UnchainedEvidence(it) }
        val storedHead = chains.getSignedHead(sessionId)
        if (storedHead != null) {
            if (storedHead.headSequence != entries.last().sequence ||
                storedHead.headHash != entries.last().recordHash ||
                storedHead.entryCount != entries.size ||
                storedHead.signatureBase64 == null || storedHead.keyAlias == null ||
                storedHead.algorithm != "SHA256withECDSA") {
                failures += ChainFailure.HeadMismatch
            } else {
                when (signer.verify(
                    CanonicalSerializer.headMessage(sessionId, storedHead.headSequence,
                        storedHead.headHash, storedHead.entryCount),
                    storedHead.signatureBase64, storedHead.keyAlias
                )) {
                    SignatureCheck.VALID -> signatureStatus = ChainSignature.VALID
                    SignatureCheck.INVALID -> failures += ChainFailure.SignatureInvalid
                    SignatureCheck.KEY_MISSING -> failures += ChainFailure.SigningKeyMissing
                    SignatureCheck.UNAVAILABLE -> signatureStatus = ChainSignature.UNAVAILABLE
                }
            }
        }
        if (failures.isNotEmpty()) return ChainVerification.Invalid(failures.distinct())
        return ChainVerification.Valid(entries.size, entries.last().recordHash, signatureStatus)
    }
}
