package com.alpha.repairaudit.security.integrity

import com.alpha.repairaudit.core.model.EvidenceRecord
import com.alpha.repairaudit.core.model.FileScanItem
import com.alpha.repairaudit.core.model.RecordReference
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

object CanonicalSerializer {
    private val evidenceFieldOrder = listOf(
        "tag", "id", "sessionId", "eventAtEpochMillis", "collectedAtEpochMillis", "source",
        "type", "operatingMode", "belongsToRepairSession", "classification",
        "sourceReferenceType", "sourceReferenceId",
        "supportingReferences", "details"
    )

    fun evidence(record: EvidenceRecord): ByteArray {
        val sourceReferences = record.supportingReferences
            .sortedWith(compareBy<RecordReference> { it.type.name }.thenBy { it.id })
        val values = mapOf(
            "tag" to text("RA-EVIDENCE-V1"),
            "id" to text(record.id),
            "sessionId" to nullableText(record.sessionId),
            "eventAtEpochMillis" to nullableLong(record.eventAtEpochMillis),
            "collectedAtEpochMillis" to long(record.collectedAtEpochMillis),
            "source" to text(record.source.name),
            "type" to text(record.type.name),
            "operatingMode" to text(record.operatingMode.name),
            "belongsToRepairSession" to bool(record.belongsToRepairSession),
            "classification" to text(record.classification.name),
            "sourceReferenceType" to text(record.sourceReference.type.name),
            "sourceReferenceId" to text(record.sourceReference.id),
            "supportingReferences" to fields(int(sourceReferences.size), *sourceReferences.flatMap {
                listOf(text(it.type.name), text(it.id))
            }.toTypedArray()),
            "details" to stringMap(record.details)
        )
        return fields(*evidenceFieldOrder.map(values::getValue).toTypedArray())
    }

    fun chainHashInput(
        sessionId: String,
        sequence: Int,
        previousHash: String?,
        canonicalEvidence: ByteArray
    ): ByteArray = fields(
        text("RA-CHAIN-V1"),
        text(sessionId),
        int(sequence),
        nullableText(previousHash),
        field(canonicalEvidence)
    )

    fun headMessage(sessionId: String, headSequence: Int, headHash: String, entryCount: Int): ByteArray =
        fields(text("RA-HEAD-V1"), text(sessionId), int(headSequence), text(headHash), int(entryCount))

    fun baselineReceiptMessage(
        sessionId: String,
        baselineScanId: String,
        status: String,
        endedAtEpochMillis: Long,
        partialBaselineAcceptedAtEpochMillis: Long?,
        targetIds: List<String>,
        inventoryDigest: String,
        itemCount: Int,
        hashedCount: Int
    ): ByteArray = fields(
        text("RA-RECEIPT-V1"),
        text(sessionId),
        text(baselineScanId),
        text(status),
        long(endedAtEpochMillis),
        nullableLong(partialBaselineAcceptedAtEpochMillis),
        list(targetIds.map(::text)),
        text(inventoryDigest),
        int(itemCount),
        int(hashedCount)
    )

    fun inventoryItem(item: FileScanItem): ByteArray = fields(
        text(item.id),
        text(item.targetId),
        nullableText(item.documentUri),
        nullableText(item.relativePath),
        nullableText(item.sha256),
        text(item.hashStatus.name)
    )

    fun inventoryDigest(items: List<FileScanItem>): String =
        ChainBuilder.sha256Hex(fields(*items.sortedBy { it.id }.map(::inventoryItem).toTypedArray()))

    fun fields(vararg fields: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        fields.forEach { write(it) }
    }.toByteArray()

    fun field(value: ByteArray): ByteArray = ByteArrayOutputStream(value.size + 4).apply {
        write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(value.size).array())
        write(value)
    }.toByteArray()

    fun text(value: String): ByteArray = field(value.toByteArray(Charsets.UTF_8))
    fun nullableText(value: String?): ByteArray = value?.let(::text) ?: nullField()
    fun long(value: Long): ByteArray = text(value.toString())
    fun nullableLong(value: Long?): ByteArray = value?.let(::long) ?: nullField()
    fun int(value: Int): ByteArray = text(value.toString())
    fun bool(value: Boolean): ByteArray = text(value.toString())

    fun list(items: List<ByteArray>): ByteArray = fields(int(items.size), *items.toTypedArray())

    fun stringMap(values: Map<String, String>): ByteArray {
        val sorted = values.toSortedMap()
        val parts = ArrayList<ByteArray>(1 + sorted.size * 2)
        parts += int(sorted.size)
        sorted.forEach { (key, value) ->
            parts += text(key)
            parts += text(value)
        }
        return fields(*parts.toTypedArray())
    }

    private fun nullField(): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(-1).array()
}
