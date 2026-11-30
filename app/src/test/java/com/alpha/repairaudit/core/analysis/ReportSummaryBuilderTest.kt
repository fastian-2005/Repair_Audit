package com.alpha.repairaudit.core.analysis

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.fixtures.RepairAuditFixtures as Fixtures
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ReportSummaryBuilderTest {
    @Test fun completeScopesUseCompleteCoverageAndOnlyTheTwoBaseLimitations() = runBlocking<Unit> {
        val input = inputs()
        val summary = ReportSummaryBuilder.build(input, GENERATED)
        assertEquals("report-$SID", summary.id)
        assertEquals(SID, summary.sessionId)
        assertEquals(GENERATED, summary.generatedAtEpochMillis)
        assertEquals(input.session.configuration, summary.monitoredScope)
        assertEquals("baseline", summary.baselineScanId)
        assertEquals("final", summary.finalScanId)
        assertEquals(ReportCoverage.COMPLETE_SELECTED_SCOPE, summary.coverage)
        assertEquals(BASE_LIMITATIONS, summary.limitations)
        assertEquals(1, summary.fileChangeCount)
        assertEquals(1, summary.appActivityCount)
        assertEquals(0, summary.monitoringGapCount)
        assertEquals(VerificationStatus.NOT_PERFORMED, summary.verificationStatus)
        assertEquals(mapOf(EvidenceClassification.OBSERVED to 2, EvidenceClassification.INFERRED to 1,
            EvidenceClassification.UNAVAILABLE to 0), summary.evidenceCounts)
    }

    @Test fun finalUnavailableAddsItsLimitationWithoutIncreasingTheChangeCount() = runBlocking<Unit> {
        val input = inputs()
        val summary = ReportSummaryBuilder.build(input.copy(findings = input.findings + listOf(
            finding("final-unavailable", "final", FileChangeType.UNAVAILABLE),
            finding("periodic-unavailable", "periodic", FileChangeType.UNAVAILABLE))), GENERATED)
        assertEquals(1, summary.fileChangeCount)
        assertEquals(BASE_LIMITATIONS + "1 file comparison(s) could not be concluded.", summary.limitations)
        assertEquals(1, summary.evidenceCounts[EvidenceClassification.UNAVAILABLE])
    }

    @Test fun acceptedPartialBaselineNamesUncoveredTargetAndExplainsAcceptance() = runBlocking<Unit> {
        val input = inputs()
        val baseline = scan("baseline", ScanType.BASELINE, completeTargets = setOf(A))
        val session = input.session.copy(partialBaselineAcceptedAtEpochMillis = BASE)
        val summary = ReportSummaryBuilder.build(input.copy(session = session,
            scans = listOf(baseline, input.finalScan), findings = emptyList()), GENERATED)
        assertEquals(ReportCoverage.PARTIAL, summary.coverage)
        assertEquals(BASE_LIMITATIONS + listOf("Baseline did not fully cover: B.", ACCEPTANCE_LIMITATION),
            summary.limitations)
    }

    @Test fun acceptanceFlagPreventsCompleteCoverageEvenWhenBothScansAreComplete() = runBlocking<Unit> {
        val input = inputs()
        val summary = ReportSummaryBuilder.build(input.copy(
            session = input.session.copy(partialBaselineAcceptedAtEpochMillis = BASE)), GENERATED)
        assertEquals(ReportCoverage.PARTIAL, summary.coverage)
        assertEquals(BASE_LIMITATIONS + ACCEPTANCE_LIMITATION, summary.limitations)
    }

    @Test fun partialFinalNamesItsUncoveredTarget() = runBlocking<Unit> {
        val input = inputs()
        val final = scan("final", ScanType.FINAL, completeTargets = setOf(A))
        val summary = ReportSummaryBuilder.build(input.copy(finalScan = final,
            scans = listOf(input.scans.first(), final), findings = emptyList()), GENERATED)
        assertEquals(ReportCoverage.PARTIAL, summary.coverage)
        assertEquals(BASE_LIMITATIONS + "Final scan did not fully cover: B.", summary.limitations)
    }

    @Test fun uncoveredTargetNamesFollowFrozenConfigurationOrder() = runBlocking<Unit> {
        val input = inputs()
        val baseline = scan("baseline", ScanType.BASELINE, completeTargets = emptySet())
        val session = input.session.copy(configuration = input.session.configuration.copy(scanTargets = TARGETS.reversed()))
        val summary = ReportSummaryBuilder.build(input.copy(session = session,
            scans = listOf(baseline, input.finalScan), findings = emptyList()), GENERATED)
        assertEquals(BASE_LIMITATIONS + "Baseline did not fully cover: B, A.", summary.limitations)
    }

    @Test fun interruptionsUseGapCountsAndCollectorEnumOrder() = runBlocking<Unit> {
        val input = inputs()
        val gaps = listOf(Fixtures.monitoringGap().copy(id = "gap-1", reason = GapReason.PROCESS_RESTART),
            Fixtures.monitoringGap().copy(id = "gap-2", reason = GapReason.REBOOT_DETECTED))
        val health = listOf(
            health("file", CollectorType.FILE_SCAN, MonitoringStatus.INTERRUPTED),
            health("usb", CollectorType.USB, MonitoringStatus.INTERRUPTED),
            health("usage-1", CollectorType.USAGE, MonitoringStatus.INTERRUPTED),
            health("usage-running", CollectorType.USAGE, MonitoringStatus.RUNNING),
            health("controller", CollectorType.SESSION_CONTROLLER, MonitoringStatus.RECOVERED),
            health("usage-2", CollectorType.USAGE, MonitoringStatus.INTERRUPTED))
        val summary = ReportSummaryBuilder.build(input.copy(gaps = gaps, health = health), GENERATED)
        assertEquals(2, summary.monitoringGapCount)
        assertEquals(BASE_LIMITATIONS + listOf(
            "Monitoring was interrupted 2 time(s); activity during those intervals is unknown.",
            "USAGE reported 2 interruption(s).",
            "USB reported 1 interruption(s).",
            "FILE_SCAN reported 1 interruption(s)."), summary.limitations)
    }

    @Test fun permissionLimitationsUseThePinnedInitialSnapshotAndLowercaseStatuses() = runBlocking<Unit> {
        val input = inputs()
        val initial = snapshot().copy(results = listOf(
            CapabilityResult(CapabilityId.SAF_FOLDER_ACCESS, CapabilityStatus.LIMITED, BASE, B),
            CapabilityResult(CapabilityId.USAGE_ACCESS, CapabilityStatus.DENIED, BASE),
            CapabilityResult(CapabilityId.SAF_FOLDER_ACCESS, CapabilityStatus.DENIED, BASE, A),
            CapabilityResult(CapabilityId.BACKGROUND_EXECUTION, CapabilityStatus.DENIED, BASE)))
        val later = snapshot().copy(id = "later", capturedAtEpochMillis = BASE + 1L)
        val summary = ReportSummaryBuilder.build(input.copy(permissionSnapshots = listOf(later, initial)), GENERATED)
        assertEquals(BASE_LIMITATIONS + listOf("Usage Access was not granted at session start.",
            "Access to A was denied at session start.",
            "Access to B was limited at session start."), summary.limitations)
    }

    @Test fun absentOrMissingSnapshotAndDeviceHaveExplicitLimitations() = runBlocking<Unit> {
        val input = inputs()
        for (snapshotId in listOf(null, "missing")) {
            val summary = ReportSummaryBuilder.build(input.copy(
                session = input.session.copy(initialPermissionSnapshotId = snapshotId), device = null), GENERATED)
            assertEquals(BASE_LIMITATIONS + listOf("No initial permission snapshot was recorded.",
                "No device observation was recorded."), summary.limitations)
        }
    }

    @Test fun evidenceCountsIncludeAllSourceClassificationsAndExcludePeriodicFindings() = runBlocking<Unit> {
        val input = inputs()
        val summary = ReportSummaryBuilder.build(input.copy(
            usbObservations = input.usbObservations + Fixtures.usbObservations().last(),
            findings = input.findings + listOf(finding("unavailable", "final", FileChangeType.UNAVAILABLE),
                finding("old-unavailable", "periodic", FileChangeType.UNAVAILABLE)),
            gaps = listOf(Fixtures.monitoringGap()),
            health = listOf(health("interrupted", CollectorType.USAGE, MonitoringStatus.INTERRUPTED))), GENERATED)
        assertEquals(EvidenceClassification.entries.toSet(), summary.evidenceCounts.keys)
        assertEquals(mapOf(EvidenceClassification.OBSERVED to 2, EvidenceClassification.INFERRED to 1,
            EvidenceClassification.UNAVAILABLE to 2), summary.evidenceCounts)
        assertEquals(1, summary.fileChangeCount)
    }

    @Test fun emptySourceCollectionsProduceAZeroForEveryClassification() = runBlocking<Unit> {
        val summary = ReportSummaryBuilder.build(inputs().copy(appActivity = emptyList(),
            usbObservations = emptyList(), findings = emptyList()), GENERATED)
        assertEquals(EvidenceClassification.entries.associateWith { 0 }, summary.evidenceCounts)
        assertEquals(0, summary.fileChangeCount)
        assertEquals(0, summary.appActivityCount)
    }

    @Test fun identicalInputsAndGenerationTimeProduceEqualSummaries() = runBlocking<Unit> {
        val input = inputs()
        assertEquals(ReportSummaryBuilder.build(input, GENERATED), ReportSummaryBuilder.build(input, GENERATED))
    }

    @Test fun limitationWordingContainsNoneOfTheForbiddenClaims() = runBlocking<Unit> {
        val input = inputs()
        val baseline = scan("baseline", ScanType.BASELINE, completeTargets = setOf(A))
        val final = scan("final", ScanType.FINAL, completeTargets = setOf(A))
        val summary = ReportSummaryBuilder.build(input.copy(
            session = input.session.copy(partialBaselineAcceptedAtEpochMillis = BASE),
            finalScan = final, scans = listOf(baseline, final), device = null, permissionSnapshots = emptyList(),
            findings = listOf(finding("unavailable", "final", FileChangeType.UNAVAILABLE)),
            gaps = listOf(Fixtures.monitoringGap()),
            health = listOf(health("interrupted", CollectorType.USAGE, MonitoringStatus.INTERRUPTED))), GENERATED)
        for (limitation in summary.limitations) {
            for (forbidden in listOf("tamper", "transfer", "copied", "who did")) {
                assertFalse(limitation, limitation.contains(forbidden, ignoreCase = true))
            }
        }
    }

    @Test fun missingBaselineThrowsIllegalArgumentException() = runBlocking<Unit> {
        val input = inputs()
        assertThrows(IllegalArgumentException::class.java) {
            ReportSummaryBuilder.build(input.copy(scans = listOf(input.finalScan)), GENERATED)
        }
    }

    @Test fun restrictedAccessCoverageNamesTheUncoveredFinalTarget() = runBlocking<Unit> {
        val input = inputs()
        val final = input.finalScan.copy(targetOutcomes = input.finalScan.targetOutcomes.map {
            if (it.targetId == B) it.copy(accessCoverage = TargetAccessCoverage.PARTIAL) else it
        })
        val summary = ReportSummaryBuilder.build(input.copy(finalScan = final,
            scans = input.scans.filterNot { it.id == final.id } + final), GENERATED)
        assertEquals(ReportCoverage.PARTIAL, summary.coverage)
        assertTrue(summary.limitations.contains("Final scan did not fully cover: B."))
    }

    private fun inputs(): ReportInputs {
        val initial = snapshot()
        val device = Fixtures.deviceObservation()
        val configuration = MonitoringConfiguration(Fixtures.watchedApps, TARGETS, null, false)
        val session = Fixtures.session(SessionStatus.AWAITING_FINAL_SCAN).copy(
            configuration = configuration, baselineScanId = "baseline",
            initialPermissionSnapshotId = initial.id, deviceObservationId = device.id)
        val baseline = scan("baseline", ScanType.BASELINE)
        val final = scan("final", ScanType.FINAL)
        return ReportInputs(session, final, listOf(baseline, scan("periodic", ScanType.PERIODIC), final),
            device, listOf(initial), listOf(Fixtures.appEvent()), listOf(Fixtures.usbObservations().first()),
            listOf(finding("final-added", "final", FileChangeType.ADDED),
                finding("periodic-modified", "periodic", FileChangeType.MODIFIED)), emptyList(), emptyList())
    }

    private fun snapshot() = PermissionSnapshot("initial", SID, BASE,
        listOf(CapabilityResult(CapabilityId.USAGE_ACCESS, CapabilityStatus.GRANTED, BASE)) +
            TARGETS.map { CapabilityResult(CapabilityId.SAF_FOLDER_ACCESS, CapabilityStatus.GRANTED, BASE, it.id) })

    private fun scan(id: String, type: ScanType, completeTargets: Set<String> = setOf(A, B)): ScanRun {
        val outcomes = TARGETS.map {
            val status = if (it.id in completeTargets) TargetScanStatus.COMPLETE else TargetScanStatus.UNAVAILABLE
            TargetScanOutcome(it.id, status, 0, 0, if (status == TargetScanStatus.COMPLETE) null else "Unavailable")
        }
        return ScanRun(id, SID, type,
            if (completeTargets == setOf(A, B)) ScanStatus.COMPLETED else ScanStatus.PARTIAL,
            BASE, BASE + 1L, BASE + 2L, TARGETS.map { it.id }, outcomes, 0, 0,
            if (completeTargets == setOf(A, B)) null else "Incomplete scan")
    }

    private fun finding(id: String, comparison: String, type: FileChangeType) = FileChangeFinding(
        id, SID, type, "baseline", comparison,
        if (type == FileChangeType.MODIFIED) listOf("$id-before") else emptyList(),
        if (type == FileChangeType.UNAVAILABLE) emptyList() else listOf("$id-after"),
        if (type == FileChangeType.UNAVAILABLE) EvidenceClassification.UNAVAILABLE else EvidenceClassification.INFERRED,
        "Synthetic comparison limitation or difference.", BASE + 3L)

    private fun health(id: String, collector: CollectorType, status: MonitoringStatus) =
        Fixtures.monitoringHealth().copy(id = id, collector = collector, status = status)

    companion object {
        private const val SID = Fixtures.SESSION_ID
        private const val BASE = Fixtures.REFERENCE_TIME
        private const val GENERATED = BASE + 100L
        private const val A = "target-a"
        private const val B = "target-b"
        private val TARGETS = listOf(
            ScanTarget(A, ScanTargetType.SAF_FOLDER, "A", "content://test/tree/a"),
            ScanTarget(B, ScanTargetType.SAF_FOLDER, "B", "content://test/tree/b"))
        private val BASE_LIMITATIONS = listOf(
            "App activity comes from Android UsageStats events; it shows which apps were in the foreground, not what happened inside them.",
            "File changes are inferred from differences between scans; they do not show who acted or when.")
        private const val ACCEPTANCE_LIMITATION =
            "The owner accepted an incomplete baseline; files added or changed in uncovered targets cannot be identified, and removals are not assessed while coverage is partial."
    }
}
