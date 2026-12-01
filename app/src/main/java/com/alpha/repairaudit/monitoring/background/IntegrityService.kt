package com.alpha.repairaudit.monitoring.background

import com.alpha.repairaudit.core.analysis.EvidenceJournalBuilder
import com.alpha.repairaudit.core.analysis.EvidenceJournalInputs
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.*
import com.alpha.repairaudit.security.integrity.CanonicalSerializer
import com.alpha.repairaudit.security.integrity.ChainBuilder
import com.alpha.repairaudit.security.integrity.ChainVerifier
import com.alpha.repairaudit.security.integrity.SignResult
import com.alpha.repairaudit.security.integrity.Signer

class IntegrityService(
    private val sessions: SessionRepository,
    private val inventory: FileInventoryRepository,
    private val appActivity: AppActivityRepository,
    private val usb: UsbObservationRepository,
    private val evidence: EvidenceRepository,
    private val chains: IntegrityChainRepository,
    private val signer: Signer,
    private val clock: () -> Long
) {
    private val verifier = ChainVerifier(chains, evidence, signer)

    suspend fun issueBaselineReceipt(sessionId: String): BaselineReceiptResult {
        val session = sessions.getSession(sessionId)
            ?: return BaselineReceiptResult.Rejected(BaselineReceiptRejection.SESSION_NOT_FOUND, null)
        val existing = chains.getBaselineReceipt(sessionId)
        if (existing != null) return BaselineReceiptResult.Issued(existing, alreadyIssued = true)
        val baselineId = session.baselineScanId
            ?: return BaselineReceiptResult.Rejected(BaselineReceiptRejection.BASELINE_NOT_FOUND, null)
        val scan = inventory.getScanRun(baselineId)
            ?: return BaselineReceiptResult.Rejected(BaselineReceiptRejection.BASELINE_NOT_FOUND, null)
        val items = inventory.getFileItems(baselineId).sortedBy { it.id }
        val inventoryDigest = CanonicalSerializer.inventoryDigest(items)
        val receiptMessage = CanonicalSerializer.baselineReceiptMessage(
            session.id, scan.id, scan.status.name, scan.endedAtEpochMillis
                ?: return BaselineReceiptResult.Rejected(BaselineReceiptRejection.BASELINE_NOT_FOUND, null),
            session.partialBaselineAcceptedAtEpochMillis, session.configuration.scanTargets.map { it.id },
            inventoryDigest, scan.itemCount, scan.hashedCount)
        val receiptHash = ChainBuilder.sha256Hex(receiptMessage)
        val signatureResult = signer.sign(hexToBytes(receiptHash))
        val receipt = when (signatureResult) {
            is SignResult.Signed -> BaselineReceipt(sessionId, baselineId, inventoryDigest, receiptHash,
                signatureResult.signatureBase64, signatureResult.keyAlias, clock())
            is SignResult.Unavailable -> BaselineReceipt(sessionId, baselineId, inventoryDigest, receiptHash,
                null, null, clock())
        }
        return when (val saved = chains.saveBaselineReceipt(receipt)) {
            is BaselineReceiptSaveResult.Stored -> BaselineReceiptResult.Issued(saved.receipt, saved.alreadyStored)
            BaselineReceiptSaveResult.ImmutableConflict ->
                BaselineReceiptResult.Rejected(BaselineReceiptRejection.RECEIPT_CONFLICT, null)
        }
    }

    suspend fun sealSession(sessionId: String): SealResult {
        val session = sessions.getSession(sessionId)
            ?: return SealResult.Rejected(SealRejection.SESSION_NOT_FOUND, null)
        if (session.status != SessionStatus.COMPLETED || session.reportId.isNullOrBlank())
            return SealResult.Rejected(SealRejection.SESSION_NOT_COMPLETED, null)
        if (chains.getBaselineReceipt(sessionId) == null) {
            when (val receipt = issueBaselineReceipt(sessionId)) {
                is BaselineReceiptResult.Rejected -> return SealResult.Rejected(
                    SealRejection.CHAIN_CONFLICT, receipt.message ?: receipt.reason.name)
                is BaselineReceiptResult.Issued -> Unit
            }
        }
        val scope = RecordScope.Session(sessionId)
        val inputs = EvidenceJournalInputs(
            session = session,
            appActivity = appActivity.getEvents(scope),
            usbObservations = usb.getObservations(scope),
            findings = inventory.getFindings(sessionId),
            gaps = evidence.getMonitoringGaps(scope),
            health = evidence.getMonitoringHealth(scope),
            scans = inventory.getScans(sessionId),
            permissionSnapshots = sessions.getPermissionSnapshots(sessionId),
            device = session.deviceObservationId?.let { sessions.getDeviceObservation(it) })
        val journal = (EvidenceJournalBuilder.build(inputs) +
            evidence.getEvidence(scope).filter { it.type == EvidenceType.PACKAGE_CHANGE })
            .sortedWith(compareBy<EvidenceRecord> { it.eventAtEpochMillis ?: it.collectedAtEpochMillis }
                .thenBy { it.collectedAtEpochMillis }.thenBy { it.id })
        try {
            evidence.saveEvidence(journal)
        } catch (failure: IllegalArgumentException) {
            if (failure.message?.startsWith("Evidence source") != true) throw failure
            return SealResult.Rejected(SealRejection.EVIDENCE_REFERENCE_INVALID, "Evidence source reference is invalid.")
        }

        val priorChain = chains.getChain(sessionId)
        var alreadySealed = priorChain.isNotEmpty()
        var verification: ChainVerification.Valid? = null
        val entries = if (alreadySealed) priorChain else {
            val built = ChainBuilder.build(sessionId, journal)
            when (val appended = chains.appendChain(sessionId, built)) {
                is ChainAppendResult.Appended -> {
                    alreadySealed = appended.alreadyPresent
                    appended.entries
                }
                ChainAppendResult.ChainConflict ->
                    return SealResult.Rejected(SealRejection.CHAIN_CONFLICT, "The session chain conflicts with the journal.")
            }
        }
        if (entries.isEmpty()) return SealResult.Rejected(SealRejection.CHAIN_CONFLICT, "The session journal is empty.")
        if (alreadySealed) {
            when (val result = verifier.verify(sessionId)) {
                is ChainVerification.Invalid -> return SealResult.Rejected(
                    SealRejection.CHAIN_CONFLICT, "Existing chain verification failed: ${result.failures.joinToString()}")
                is ChainVerification.Valid -> verification = result
            }
        }
        val headEntry = chains.getHead(sessionId)
            ?: return SealResult.Rejected(SealRejection.CHAIN_CONFLICT, "The chain head is missing.")
        val existingSignedHead = chains.getSignedHead(sessionId)
        if (existingSignedHead != null) {
            val verified = verification ?: when (val result = verifier.verify(sessionId)) {
                is ChainVerification.Invalid ->
                    return SealResult.Rejected(SealRejection.CHAIN_CONFLICT, "The signed chain head is invalid.")
                is ChainVerification.Valid -> result
            }
            return SealResult.Sealed(sessionId, entries.size, headEntry.sequence, headEntry.recordHash,
                if (verified.signature == ChainSignature.VALID) SignatureStatus.SIGNED else SignatureStatus.UNAVAILABLE,
                alreadySealed)
        }
        val message = CanonicalSerializer.headMessage(sessionId, headEntry.sequence, headEntry.recordHash, entries.size)
        return when (val result = signer.sign(message)) {
            is SignResult.Unavailable -> SealResult.Sealed(sessionId, entries.size, headEntry.sequence,
                headEntry.recordHash, SignatureStatus.UNAVAILABLE, alreadySealed)
            is SignResult.Signed -> {
                val signedHead = SignedHead(sessionId, headEntry.sequence, headEntry.recordHash, entries.size,
                    result.signatureBase64, result.keyAlias, result.algorithm, clock())
                when (chains.saveSignedHead(signedHead)) {
                    is SignedHeadSaveResult.Stored -> SealResult.Sealed(sessionId, entries.size, headEntry.sequence,
                        headEntry.recordHash, SignatureStatus.SIGNED, alreadySealed)
                    SignedHeadSaveResult.ImmutableConflict ->
                        SealResult.Rejected(SealRejection.CHAIN_CONFLICT, "The signed chain head is immutable.")
                }
            }
        }
    }

    private fun hexToBytes(hex: String): ByteArray = ByteArray(hex.length / 2) { index ->
        hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
    }
}
