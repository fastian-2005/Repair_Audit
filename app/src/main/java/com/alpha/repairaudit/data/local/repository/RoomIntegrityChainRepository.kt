package com.alpha.repairaudit.data.local.repository

import androidx.room.withTransaction
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.IntegrityChainRepository
import com.alpha.repairaudit.data.local.AppDatabase
import com.alpha.repairaudit.data.local.entity.SignedHeadEntity
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toEntity
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toModel

class RoomIntegrityChainRepository(private val db: AppDatabase) : IntegrityChainRepository {
    override suspend fun appendChain(sessionId: String, entries: List<ChainEntry>): ChainAppendResult =
        db.withTransaction {
            if (entries.any { it.sessionId != sessionId } ||
                entries.map { it.sequence } != entries.indices.toList() ||
                entries.map { it.evidenceId }.distinct().size != entries.size ||
                entries.any { it.serializationVersion != 1 || !it.recordHash.matches(HASH_PATTERN) ||
                    (it.sequence == 0 && it.previousHash != null) ||
                    (it.sequence > 0 && it.previousHash != entries[it.sequence - 1].recordHash) })
                return@withTransaction ChainAppendResult.ChainConflict
            val existing = db.integrityChain().bySession(sessionId).map { it.toModel() }
            if (existing.isNotEmpty()) {
                if (existing == entries) ChainAppendResult.Appended(existing, alreadyPresent = true)
                else ChainAppendResult.ChainConflict
            } else {
                db.integrityChain().insertAll(entries.map { it.toEntity() })
                ChainAppendResult.Appended(entries, alreadyPresent = false)
            }
        }

    override suspend fun getChain(sessionId: String): List<ChainEntry> =
        db.integrityChain().bySession(sessionId).map { it.toModel() }

    override suspend fun getHead(sessionId: String): ChainEntry? =
        db.integrityChain().head(sessionId)?.toModel()

    override suspend fun saveSignedHead(head: SignedHead): SignedHeadSaveResult = db.withTransaction {
        val signature = head.signatureBase64 ?: return@withTransaction SignedHeadSaveResult.ImmutableConflict
        val alias = head.keyAlias ?: return@withTransaction SignedHeadSaveResult.ImmutableConflict
        val algorithm = head.algorithm ?: return@withTransaction SignedHeadSaveResult.ImmutableConflict
        val chain = db.integrityChain().bySession(head.sessionId)
        if (chain.isEmpty() || head.headSequence != chain.last().sequence ||
            head.headHash != chain.last().recordHash || head.entryCount != chain.size ||
            head.entryCount != head.headSequence + 1)
            return@withTransaction SignedHeadSaveResult.ImmutableConflict
        val prior = db.integrityChain().signedHead(head.sessionId)?.toModel()
        if (prior != null) {
            if (prior == head) SignedHeadSaveResult.Stored(prior, alreadyStored = true)
            else SignedHeadSaveResult.ImmutableConflict
        } else {
            db.integrityChain().insertSignedHead(SignedHeadEntity(
                head.sessionId, head.headSequence, head.headHash, head.entryCount,
                signature, alias, algorithm, head.signedAtEpochMillis))
            SignedHeadSaveResult.Stored(head, alreadyStored = false)
        }
    }

    override suspend fun getSignedHead(sessionId: String): SignedHead? =
        db.integrityChain().signedHead(sessionId)?.toModel()

    override suspend fun saveBaselineReceipt(receipt: BaselineReceipt): BaselineReceiptSaveResult =
        db.withTransaction {
            val prior = db.integrityChain().baselineReceipt(receipt.sessionId)?.toModel()
            if (prior != null) {
                if (prior == receipt) BaselineReceiptSaveResult.Stored(prior, alreadyStored = true)
                else BaselineReceiptSaveResult.ImmutableConflict
            } else {
                db.integrityChain().insertBaselineReceipt(receipt.toEntity())
                BaselineReceiptSaveResult.Stored(receipt, alreadyStored = false)
            }
        }

    override suspend fun getBaselineReceipt(sessionId: String): BaselineReceipt? =
        db.integrityChain().baselineReceipt(sessionId)?.toModel()

    private companion object {
        val HASH_PATTERN = Regex("[0-9a-f]{64}")
    }
}
