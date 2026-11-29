package com.alpha.repairaudit.security.integrity

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.fake.FakeEvidenceRepository
import com.alpha.repairaudit.fake.FakeIntegrityChainRepository
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeSigner
import com.alpha.repairaudit.fake.FakeStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class IntegrityCoreTest {
    @Test fun genesisHashMatchesTheV1GoldenValue() {
        val entry = ChainBuilder.build("s", listOf(goldenRecord())).single()
        assertNull(entry.previousHash)
        assertEquals(0, entry.sequence)
        assertEquals("366bdc0af024594a0eb38d6487dc46066f5251078fc3287aeeb832b139af626a", entry.recordHash)
    }

    @Test fun canonicalEncodingDistinguishesNullAndEmptyText() {
        assertFalse(CanonicalSerializer.nullableText(null).contentEquals(CanonicalSerializer.nullableText("")))
    }

    @Test fun mapAndSupportingReferenceOrderDoNotChangeCanonicalBytes() {
        val first = goldenRecord().copy(
            supportingReferences = listOf(
                RecordReference(SourceRecordType.SCAN_RUN, "z"),
                RecordReference(SourceRecordType.SCAN_RUN, "a")),
            details = linkedMapOf("z" to "last", "a" to "first"))
        val second = first.copy(
            supportingReferences = first.supportingReferences.reversed(),
            details = linkedMapOf("a" to "first", "z" to "last"))
        assertArrayEquals(CanonicalSerializer.evidence(first), CanonicalSerializer.evidence(second))
    }

    @Test fun identicalRecordsProduceIdenticalChainBytesAndHeadSigningMessage() {
        val records = listOf(goldenRecord(), goldenRecord().copy(id = "ev-app-second", collectedAtEpochMillis = 3L))
        val first = ChainBuilder.build("s", records)
        val second = ChainBuilder.build("s", records)
        assertEquals(first, second)
        assertArrayEquals(
            CanonicalSerializer.headMessage("s", first.last().sequence, first.last().recordHash, first.size),
            CanonicalSerializer.headMessage("s", second.last().sequence, second.last().recordHash, second.size))
    }

    @Test fun chainLinksAndAppendIsIdempotentButConflictingAppendIsRejected() = runBlocking {
        val records = listOf(goldenRecord(), goldenRecord().copy(id = "ev-app-second", collectedAtEpochMillis = 3L))
        val entries = ChainBuilder.build("s", records)
        assertEquals(entries[0].recordHash, entries[1].previousHash)
        val repository = FakeIntegrityChainRepository()
        assertFalse((repository.appendChain("s", entries) as ChainAppendResult.Appended).alreadyPresent)
        assertTrue((repository.appendChain("s", entries) as ChainAppendResult.Appended).alreadyPresent)
        assertEquals(ChainAppendResult.ChainConflict,
            repository.appendChain("s", listOf(entries.first().copy(recordHash = "0".repeat(64)))))
    }

    @Test fun verifierAcceptsAValidSignedChain() = runBlocking {
        val fixture = VerificationFixture()
        fixture.appendAndSign()
        val result = fixture.verifier().verify(SESSION)
        assertTrue(result.toString(), result is ChainVerification.Valid &&
            result.signature == ChainSignature.VALID && result.length == 2)
    }

    @Test fun verifierDetectsEditedEvidence() = runBlocking {
        val fixture = VerificationFixture()
        fixture.appendAndSign()
        val changed = fixture.evidenceRecords.associateBy { it.id }.toMutableMap().also {
            it[fixture.evidenceRecords.first().id] = fixture.evidenceRecords.first().copy(details = mapOf("event" to "EDITED"))
        }
        val result = fixture.verifier(records = changed.values.toList()).verify(SESSION)
        assertTrue(result is ChainVerification.Invalid && result.failures.any { it is ChainFailure.HashMismatch })
    }

    @Test fun verifierDetectsRemovedEvidence() = runBlocking {
        val fixture = VerificationFixture()
        fixture.appendAndSign()
        val result = fixture.verifier(records = fixture.evidenceRecords.dropLast(1)).verify(SESSION)
        assertTrue(result is ChainVerification.Invalid && result.failures.any { it is ChainFailure.MissingEvidence })
    }

    @Test fun verifierDetectsReorderedSequenceAndTruncatedChain() = runBlocking {
        val reordered = VerificationFixture()
        reordered.appendAndSign()
        reordered.chains.tamperEntry(0) { it.copy(sequence = 1) }
        val reorderedResult = reordered.verifier().verify(SESSION)
        assertTrue(reorderedResult is ChainVerification.Invalid &&
            reorderedResult.failures.any { it is ChainFailure.SequenceGap || it is ChainFailure.LinkMismatch })

        val truncated = VerificationFixture()
        truncated.appendAndSign()
        truncated.chains.removeEntry(SESSION, 1)
        val truncatedResult = truncated.verifier().verify(SESSION)
        assertTrue(truncatedResult is ChainVerification.Invalid &&
            truncatedResult.failures.any { it is ChainFailure.HeadMismatch })
    }

    @Test fun verifierDetectsBadSignatureAndReportsUnavailableSigner() = runBlocking {
        val fixture = VerificationFixture()
        fixture.appendAndSign()
        fixture.chains.tamperSignedHead(SESSION) { it.copy(signatureBase64 = "bad") }
        val invalid = fixture.verifier().verify(SESSION)
        assertTrue(invalid is ChainVerification.Invalid &&
            invalid.failures.any { it == ChainFailure.SignatureInvalid })

        val unavailable = VerificationFixture()
        unavailable.appendAndSign()
        unavailable.signer.available = false
        val unavailableResult = unavailable.verifier().verify(SESSION)
        assertTrue(unavailableResult is ChainVerification.Valid &&
            unavailableResult.signature == ChainSignature.UNAVAILABLE)
    }

    @Test fun baselineInventoryDigestChangesWhenAnItemHashChanges() {
        val item = FileScanItem("i", "baseline", SESSION, "target", "name", null, null, null, null, null,
            "a".repeat(64), FileHashStatus.SUCCESS, FileAccessStatus.READABLE, 4L,
            classification = EvidenceClassification.OBSERVED, relativePath = "dir/name")
        val hashedA = item
        val hashedB = hashedA.copy(sha256 = "b".repeat(64))
        assertNotEquals(CanonicalSerializer.inventoryDigest(listOf(hashedA)),
            CanonicalSerializer.inventoryDigest(listOf(hashedB)))
    }

    private fun goldenRecord() = EvidenceRecord(
        "ev-app-golden", "s", 1L, 2L, EvidenceSource.USAGE_STATS_EVENTS, EvidenceType.APP_ACTIVITY,
        OperatingMode.FULL_REPAIR_SESSION, true, EvidenceClassification.OBSERVED,
        RecordReference(SourceRecordType.APP_ACTIVITY, "source-1"))

    private class VerificationFixture {
        val store = FakeStore()
        private val sessionRepository = FakeSessionRepository(store)
        val evidenceRepository = FakeEvidenceRepository(store)
        val chains = FakeIntegrityChainRepository()
        val signer = FakeSigner()
        val evidenceRecords = listOf(
            sessionEvent("event-1", 1L), sessionEvent("event-2", 2L))

        init {
            runBlocking {
                sessionRepository.createSession(RepairSession(
                    SESSION, SessionStatus.PREPARING, 1L, null, null,
                    MonitoringConfiguration(emptyList(), listOf(ScanTarget(
                        "target", ScanTargetType.SAF_FOLDER, "Docs", "content://test/tree")), null, false)))
                evidenceRepository.saveEvidence(evidenceRecords)
            }
        }

        suspend fun appendAndSign() {
            val entries = ChainBuilder.build(SESSION, evidenceRecords)
            chains.appendChain(SESSION, entries)
            val head = entries.last()
            val message = CanonicalSerializer.headMessage(SESSION, head.sequence, head.recordHash, entries.size)
            val result = signer.sign(message) as SignResult.Signed
            chains.saveSignedHead(SignedHead(SESSION, head.sequence, head.recordHash, entries.size,
                result.signatureBase64, result.keyAlias, result.algorithm, 5L))
        }

        suspend fun verifier(records: List<EvidenceRecord> = evidenceRecords): ChainVerifier {
            val filtered = object : com.alpha.repairaudit.core.repository.EvidenceRepository by evidenceRepository {
                override suspend fun getEvidence(
                    scope: RecordScope,
                    range: TimeRange?
                ): List<EvidenceRecord> = records
            }
            return ChainVerifier(chains, filtered, signer)
        }
    }

    companion object {
        private const val SESSION = "session-integrity"
        private fun sessionEvent(id: String, time: Long) = EvidenceRecord(
            id, SESSION, time, time, EvidenceSource.SESSION_CONTROLLER, EvidenceType.SESSION_EVENT,
            OperatingMode.FULL_REPAIR_SESSION, true, EvidenceClassification.OBSERVED,
            RecordReference(SourceRecordType.SESSION, SESSION), details = mapOf("event" to id))
    }
}
