package com.alpha.repairaudit.fake

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.IntegrityChainRepository
import com.alpha.repairaudit.security.integrity.SignResult
import com.alpha.repairaudit.security.integrity.SignatureCheck
import com.alpha.repairaudit.security.integrity.Signer
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CancellationException

class FakeIntegrityChainRepository : IntegrityChainRepository {
    private val mutex = Mutex()
    private val chainBySession = mutableMapOf<String, List<ChainEntry>>()
    private val signedHeads = mutableMapOf<String, SignedHead>()
    private val receipts = mutableMapOf<String, BaselineReceipt>()
    var failNextAppend: Boolean = false
    var rejectNextAppend: Boolean = false
    var failNextReceiptSave: Boolean = false

    override suspend fun appendChain(sessionId: String, entries: List<ChainEntry>): ChainAppendResult =
        mutex.withLock {
            if (failNextAppend) {
                failNextAppend = false
                throw IllegalStateException("Injected append failure")
            }
            if (rejectNextAppend) {
                rejectNextAppend = false
                return@withLock ChainAppendResult.ChainConflict
            }
            val existing = chainBySession[sessionId].orEmpty()
            when {
                entries.any { it.sessionId != sessionId } ||
                    entries.map { it.sequence } != entries.indices.toList() -> ChainAppendResult.ChainConflict
                existing.isNotEmpty() && existing == entries ->
                    ChainAppendResult.Appended(existing, alreadyPresent = true)
                existing.isNotEmpty() -> ChainAppendResult.ChainConflict
                else -> {
                    chainBySession[sessionId] = entries.toList()
                    ChainAppendResult.Appended(entries, alreadyPresent = false)
                }
            }
        }

    override suspend fun getChain(sessionId: String): List<ChainEntry> =
        mutex.withLock { chainBySession[sessionId].orEmpty().sortedBy { it.sequence } }

    override suspend fun getHead(sessionId: String): ChainEntry? =
        mutex.withLock { chainBySession[sessionId].orEmpty().maxByOrNull { it.sequence } }

    override suspend fun saveSignedHead(head: SignedHead): SignedHeadSaveResult = mutex.withLock {
        val existing = signedHeads[head.sessionId]
        if (existing != null) {
            if (existing == head) SignedHeadSaveResult.Stored(existing, true)
            else SignedHeadSaveResult.ImmutableConflict
        } else if (head.signatureBase64 == null || head.keyAlias == null || head.algorithm == null) {
            SignedHeadSaveResult.ImmutableConflict
        } else {
            signedHeads[head.sessionId] = head
            SignedHeadSaveResult.Stored(head, false)
        }
    }

    override suspend fun getSignedHead(sessionId: String): SignedHead? =
        mutex.withLock { signedHeads[sessionId] }

    override suspend fun saveBaselineReceipt(receipt: BaselineReceipt): BaselineReceiptSaveResult =
        mutex.withLock {
            if (failNextReceiptSave) {
                failNextReceiptSave = false
                throw IllegalStateException("Injected baseline receipt failure")
            }
            val existing = receipts[receipt.sessionId]
            when {
                existing == null -> {
                    receipts[receipt.sessionId] = receipt
                    BaselineReceiptSaveResult.Stored(receipt, false)
                }
                existing == receipt -> BaselineReceiptSaveResult.Stored(existing, true)
                else -> BaselineReceiptSaveResult.ImmutableConflict
            }
        }

    override suspend fun getBaselineReceipt(sessionId: String): BaselineReceipt? =
        mutex.withLock { receipts[sessionId] }

    suspend fun tamperEntry(sequence: Int, transform: (ChainEntry) -> ChainEntry) {
        mutex.withLock {
            val entries = chainBySession.values.firstOrNull { list -> list.any { it.sequence == sequence } }
                ?: return@withLock
            val owner = entries.first().sessionId
            chainBySession[owner] = entries.map { if (it.sequence == sequence) transform(it) else it }
        }
    }

    suspend fun removeEntry(sessionId: String, sequence: Int) {
        mutex.withLock {
            chainBySession[sessionId] = chainBySession[sessionId].orEmpty().filterNot { it.sequence == sequence }
        }
    }

    suspend fun tamperSignedHead(sessionId: String, transform: (SignedHead) -> SignedHead) {
        mutex.withLock { signedHeads[sessionId]?.let { signedHeads[sessionId] = transform(it) } }
    }
}

class FakeSigner(
    var available: Boolean = true,
    private val alias: String = "test_integrity_key"
) : Signer {
    var cancelNextSign = false

    override suspend fun sign(message: ByteArray): SignResult {
        if (cancelNextSign) {
            cancelNextSign = false
            throw CancellationException("fake signing cancelled")
        }
        if (!available) return SignResult.Unavailable("fake keystore unavailable")
        val signature = Base64.getEncoder().encodeToString(digest(alias.toByteArray() + message))
        return SignResult.Signed(signature, alias, "SHA256withECDSA", false)
    }

    override suspend fun verify(message: ByteArray, signatureBase64: String, keyAlias: String): SignatureCheck {
        if (!available) return SignatureCheck.UNAVAILABLE
        if (keyAlias != alias) return SignatureCheck.KEY_MISSING
        val expected = Base64.getEncoder().encodeToString(digest(alias.toByteArray() + message))
        return if (expected == signatureBase64) SignatureCheck.VALID else SignatureCheck.INVALID
    }

    private fun digest(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
}
