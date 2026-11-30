package com.alpha.repairaudit.monitoring.background

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.fake.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class IntegrityServiceTest {
    @Test fun retryAfterAppendFailureReusesSavedEvidenceAndFinishesTheSameChain() = runBlocking {
        val fixture = Fixture()
        fixture.chains.failNextAppend = true
        try {
            fixture.service.sealSession(SESSION)
            fail("Expected injected repository failure")
        } catch (_: IllegalStateException) {
            // The evidence and immutable baseline receipt were saved before append failed.
        }
        val savedEvidence = fixture.evidence.getEvidence(RecordScope.Session(SESSION))
        val retry = fixture.service.sealSession(SESSION)
        assertTrue(retry is SealResult.Sealed && retry.signature == SignatureStatus.SIGNED)
        val savedChain = fixture.chains.getChain(SESSION)
        assertTrue(savedChain.isNotEmpty())
        assertEquals(savedEvidence, fixture.evidence.getEvidence(RecordScope.Session(SESSION)))
        val repeated = fixture.service.sealSession(SESSION)
        assertTrue(repeated is SealResult.Sealed && repeated.alreadySealed)
        assertEquals(savedChain, fixture.chains.getChain(SESSION))
    }

    @Test fun unsignedHeadCanBeUpgradedOnceAndSignedHeadIsImmutable() = runBlocking {
        val fixture = Fixture()
        fixture.signer.available = false
        val unsigned = fixture.service.sealSession(SESSION)
        assertTrue(unsigned is SealResult.Sealed && unsigned.signature == SignatureStatus.UNAVAILABLE)
        assertNull(fixture.chains.getSignedHead(SESSION))
        fixture.signer.available = true
        val upgraded = fixture.service.sealSession(SESSION)
        assertTrue(upgraded is SealResult.Sealed && upgraded.signature == SignatureStatus.SIGNED)
        val signedHead = fixture.chains.getSignedHead(SESSION)
        assertNotNull(signedHead)
        val repeated = fixture.service.sealSession(SESSION)
        assertTrue(repeated is SealResult.Sealed && repeated.signature == SignatureStatus.SIGNED)
        assertEquals(signedHead, fixture.chains.getSignedHead(SESSION))
    }

    @Test fun baselineReceiptIsStableAndUsesTheFrozenBaseline() = runBlocking {
        val fixture = Fixture()
        val first = fixture.service.issueBaselineReceipt(SESSION) as BaselineReceiptResult.Issued
        val second = fixture.service.issueBaselineReceipt(SESSION) as BaselineReceiptResult.Issued
        assertFalse(first.alreadyIssued)
        assertTrue(second.alreadyIssued)
        assertEquals(first.receipt, second.receipt)
        assertEquals("baseline-$SESSION", first.receipt.baselineScanId)
    }

    @Test fun onlyCompletedSessionsCanBeSealed() = runBlocking {
        val fixture = Fixture(status = SessionStatus.ACTIVE)
        val result = fixture.service.sealSession(SESSION)
        assertEquals(SealResult.Rejected(SealRejection.SESSION_NOT_COMPLETED, null), result)
        assertTrue(fixture.chains.getChain(SESSION).isEmpty())
    }

    private class Fixture(status: SessionStatus = SessionStatus.COMPLETED) {
        val store = FakeStore()
        val sessions = FakeSessionRepository(store)
        val inventory = FakeFileInventoryRepository(store)
        val appActivity = FakeAppActivityRepository(store)
        val usb = FakeUsbObservationRepository(store)
        val evidence = FakeEvidenceRepository(store)
        val chains = FakeIntegrityChainRepository()
        val signer = FakeSigner()
        val service: IntegrityService

        init {
            val config = MonitoringConfiguration(emptyList(), listOf(ScanTarget(
                "target", ScanTargetType.SAF_FOLDER, "Docs", "content://test/tree")), null, false)
            val session = RepairSession(
                SESSION, status, 1L, 2L, if (status == SessionStatus.COMPLETED) 10L else null,
                config, baselineScanId = "baseline-$SESSION",
                finalScanId = if (status == SessionStatus.COMPLETED) "final-$SESSION" else null,
                reportId = if (status == SessionStatus.COMPLETED) "report-$SESSION" else null,
                finalScanRequestedAtEpochMillis = if (status == SessionStatus.COMPLETED) 8L else null)
            val baseline = scan(session.id, session.baselineScanId!!, ScanType.BASELINE, 4L)
            val final = scan(session.id, "final-$SESSION", ScanType.FINAL, 9L)
            runBlocking {
                store.update { it.copy(sessions = mapOf(session.id to session),
                    scans = mapOf(baseline.id to baseline, final.id to final)) }
            }
            service = IntegrityService(sessions, inventory, appActivity, usb, evidence, chains, signer) { 20L }
        }

        private fun scan(sessionId: String, id: String, type: ScanType, ended: Long) = ScanRun(
            id, sessionId, type, ScanStatus.COMPLETED, ended - 2, ended - 1, ended,
            listOf("target"), listOf(TargetScanOutcome("target", TargetScanStatus.COMPLETE, 0, 0)), 0, 0)
    }

    companion object { private const val SESSION = "session-seal" }
}
