package com.alpha.repairaudit.security.integrity

import com.alpha.repairaudit.core.model.ChainEntry
import com.alpha.repairaudit.core.model.EvidenceRecord
import java.security.MessageDigest

object ChainBuilder {
    fun build(sessionId: String, records: List<EvidenceRecord>): List<ChainEntry> {
        require(sessionId.isNotBlank())
        require(records.all { it.sessionId == sessionId })
        require(records.map { it.id }.distinct().size == records.size)
        val orderedRecords = records.sortedWith(compareBy<EvidenceRecord> {
            it.eventAtEpochMillis ?: it.collectedAtEpochMillis
        }.thenBy { it.collectedAtEpochMillis }.thenBy { it.id })
        var previousHash: String? = null
        return orderedRecords.mapIndexed { sequence, record ->
            val hashInput = CanonicalSerializer.chainHashInput(
                sessionId, sequence, previousHash, CanonicalSerializer.evidence(record))
            val recordHash = sha256Hex(hashInput)
            ChainEntry(sessionId, sequence, record.id, previousHash, recordHash, SERIALIZATION_VERSION)
                .also { previousHash = recordHash }
        }
    }

    fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { byte ->
            val value = byte.toInt() and 0xff
            HEX[value ushr 4].toString() + HEX[value and 0x0f]
        }

    const val SERIALIZATION_VERSION = 1
    private const val HEX = "0123456789abcdef"
}
