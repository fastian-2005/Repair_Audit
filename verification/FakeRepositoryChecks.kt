import com.alpha.repaireaudit.core.model.*
import com.alpha.repaireaudit.core.repository.MonitoringController
import com.alpha.repaireaudit.core.analysis.FileComparisonEngine
import com.alpha.repaireaudit.di.FakeDependencyGraph
import com.alpha.repaireaudit.di.DebugRepositorySelector
import com.alpha.repaireaudit.di.RepositoryDependencies
import com.alpha.repaireaudit.fake.*
import com.alpha.repaireaudit.fixtures.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first

private fun expectFailure(block: () -> Unit) {
    var failed = false
    try { block() } catch (_: IllegalArgumentException) { failed = true }
    check(failed) { "Expected an IllegalArgumentException" }
}

private fun completeBaselineFor(session: RepairSession): ScanRun {
    val requestedAt = session.createdAtEpochMillis
    val outcomes = session.configuration.scanTargets.map { target ->
        TargetScanOutcome(target.id, TargetScanStatus.COMPLETE, 0, 0)
    }
    return ScanRun(requireNotNull(session.baselineScanId), session.id, ScanType.BASELINE,
        ScanStatus.COMPLETED, requestedAt, requestedAt, requestedAt + 1,
        session.configuration.scanTargets.map { it.id }, outcomes, 0, 0)
}

private fun recoveryController(
    store: FakeStore,
    now: () -> Long
): Pair<FakeMonitoringController, Triple<FakeSessionRepository, FakeOperatingModeRepository, FakeEvidenceRepository>> {
    val sessions = FakeSessionRepository(store)
    val modes = FakeOperatingModeRepository(store)
    val inventory = FakeFileInventoryRepository(store)
    val evidence = FakeEvidenceRepository(store)
    val scanner = FakeFileScanExecutor(inventory, now)
    val controller = FakeMonitoringController(store, modes, sessions, inventory, scanner,
        FakeCapabilityChecker(now), evidence, now)
    return controller to Triple(sessions, modes, evidence)
}

private suspend fun provisionActiveSession(
    sessions: FakeSessionRepository,
    inventory: FakeFileInventoryRepository,
    id: String = RepairAuditFixtures.SESSION_ID
): RepairSession {
    val preparing = RepairAuditFixtures.session(SessionStatus.PREPARING, id)
    sessions.createSession(preparing)
    val startedAt = RepairAuditFixtures.REFERENCE_TIME - RepairAuditFixtures.hours(2)
    val baselineId = "baseline-$id"
    val targetId = preparing.configuration.scanTargets.single().id
    val baseline = ScanRun(baselineId, id, ScanType.BASELINE, ScanStatus.COMPLETED,
        startedAt, startedAt, startedAt + 1, listOf(targetId),
        listOf(TargetScanOutcome(targetId, TargetScanStatus.COMPLETE, 0, 0)), 0, 0)
    inventory.saveScanResult(FileScanResult(baseline, emptyList()))
    val ready = preparing.copy(status = SessionStatus.READY, startedAtEpochMillis = startedAt, baselineScanId = baselineId)
    check(sessions.updateSession(id, SessionStatus.PREPARING, ready))
    val active = ready.copy(status = SessionStatus.ACTIVE)
    check(sessions.updateSession(id, SessionStatus.READY, active))
    return active
}

fun main() = runBlocking {
    // Determinism and helper invariants.
    check(RepairAuditFixtures.sha256("abc") == RepairAuditFixtures.sha256("abc"))
    check(RepairAuditFixtures.emptyFileSha256 == "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855")
    check(Scenarios.sessionLifecycle().keys == SessionStatus.values().toSet())
    val cleanScenario = Scenarios.cleanSession()
    check(cleanScenario.session?.baselineScanId == cleanScenario.baseline?.run?.id)
    check(cleanScenario.session?.finalScanId == cleanScenario.comparison?.run?.id)
    check(cleanScenario.report?.baselineScanId == cleanScenario.baseline?.run?.id)
    check(cleanScenario.report?.finalScanId == cleanScenario.comparison?.run?.id)
    val changesScenario = Scenarios.fileChangesSession()
    check(changesScenario.session?.baselineScanId == changesScenario.baseline?.run?.id)
    check(changesScenario.findings.map { it.type }.toSet() == FileChangeType.values().toSet())
    val partialScenario = Scenarios.partialScanSession()
    check(partialScenario.session?.baselineScanId == partialScenario.baseline?.run?.id)
    check(partialScenario.comparison?.run?.status == ScanStatus.PARTIAL)
    check(partialScenario.baseline?.run?.targetIds?.toSet() == partialScenario.comparison?.run?.targetIds?.toSet())
    val interruptedScenario = Scenarios.interruptedSession()
    check(interruptedScenario.session?.status == SessionStatus.INTERRUPTED && !interruptedScenario.session.baselineScanId.isNullOrBlank())
    check(Scenarios.standbyHistory().appActivity.size == 6)
    check(Scenarios.usbObservations().usb.size == 4)
    check(Scenarios.capabilities().capabilities.map { it.status }.toSet() == CapabilityStatus.values().toSet())
    check(RepairAuditFixtures.fileChangesScenario().findings.map { it.type }.toSet() == FileChangeType.values().toSet())
    val large5k = Scenarios.largeInventory5k()
    check(large5k.items.size == 5_000 && large5k.run.status == ScanStatus.COMPLETED)
    check(large5k.run.hashedCount == large5k.items.count { it.hashStatus == FileHashStatus.SUCCESS })
    val large50k = Scenarios.largeInventory50k()
    check(large50k.items.size == 50_000 && large50k.items.any { it.hashStatus == FileHashStatus.CLOUD_ITEM_OFFLINE })

    val store = FakeStore()
    val sessions = FakeSessionRepository(store)
    val events = FakeAppActivityRepository(store)
    val inventory = FakeFileInventoryRepository(store)
    val evidence = FakeEvidenceRepository(store)
    val usb = FakeUsbObservationRepository(store)
    val session = provisionActiveSession(sessions, inventory)

    // 100 enumerated with 2 hash failures remains a COMPLETED scan and preserves every item.
    val scanId = "scan-100-98"
    val items = (0 until 100).map { index ->
        if (index < 98) RepairAuditFixtures.fileItem("file-$index", scanId, name = "f-$index.txt")
        else RepairAuditFixtures.fileItem("file-$index", scanId, name = "f-$index.txt", hash = null,
            hashStatus = FileHashStatus.READ_ERROR, access = FileAccessStatus.READ_ERROR)
    }
    val run = ScanRun(scanId, session.id, ScanType.FINAL, ScanStatus.COMPLETED, 10L, 11L, 12L,
        listOf(RepairAuditFixtures.TARGET_ID),
        listOf(TargetScanOutcome(RepairAuditFixtures.TARGET_ID, TargetScanStatus.COMPLETE, 100, 98)), 100, 98)
    val result = FileScanResult(run, items)
    inventory.saveScanResult(result)
    check(inventory.getScanResult(scanId)?.items?.size == 100)
    check(inventory.getScanRun(scanId)?.status == ScanStatus.COMPLETED)
    expectFailure {
        runBlocking {
            val wrongTarget = "not-in-frozen-session-config"
            val wrongRun = ScanRun("wrong-target-scan", session.id, ScanType.PERIODIC,
                ScanStatus.COMPLETED, 20L, 21L, 22L, listOf(wrongTarget),
                listOf(TargetScanOutcome(wrongTarget, TargetScanStatus.COMPLETE, 0, 0)), 0, 0)
            inventory.saveScanResult(FileScanResult(wrongRun, emptyList()))
        }
    }

    // Retention deletes only strictly older standby events. Exact-cutoff and all full-session data remain.
    val now = RepairAuditFixtures.REFERENCE_TIME
    val standby = RepairAuditFixtures.standbyHistory(now)
    events.saveEvents(standby + RepairAuditFixtures.appEvent("full-event"))
    evidence.saveEvidence(listOf(EvidenceRecord("standby-event-evidence", null, standby.first().eventAtEpochMillis,
        now, EvidenceSource.USAGE_STATS_EVENTS, EvidenceType.APP_ACTIVITY, OperatingMode.LIGHTWEIGHT_STANDBY,
        false, EvidenceClassification.OBSERVED, RecordReference(SourceRecordType.APP_ACTIVITY, standby.first().id))))
    val removed = events.deleteExpiredStandbyEvents(now)
    check(removed == 2) { "Expected only 5-day and 4-day standby records removed; got $removed" }
    val remainingStandby = events.getEvents(RecordScope.Standby)
    check(remainingStandby.size == 4)
    check(remainingStandby.any { it.eventAtEpochMillis == RetentionPolicy.standbyCutoffMillis(now) })
    check(events.getEvent("full-event") != null)
    check(evidence.getEvidenceById("standby-event-evidence") == null) { "Evidence linked to an expired standby event must be cleaned" }

    // A partial comparison cannot produce a REMOVED conclusion. Its session owns all three targets.
    val partialSessionId = "partial-three-target-session"
    val targetIds = listOf("target-complete", "target-partial", "target-unavailable")
    val threeTargets = targetIds.map { id -> ScanTarget(id, ScanTargetType.MEDIASTORE_FILES, id) }
    val partialStore = FakeStore()
    val partialSessions = FakeSessionRepository(partialStore)
    val partialInventory = FakeFileInventoryRepository(partialStore)
    val partialCreatedAt = RepairAuditFixtures.REFERENCE_TIME - RepairAuditFixtures.days(1)
    val partialStartedAt = RepairAuditFixtures.REFERENCE_TIME - RepairAuditFixtures.hours(2)
    val partialPreparing = RepairSession(partialSessionId, SessionStatus.PREPARING, partialCreatedAt,
        null, null, MonitoringConfiguration(RepairAuditFixtures.watchedApps, threeTargets, 60L, false))
    partialSessions.createSession(partialPreparing)
    val baseId = "base-complete-3-targets"
    val baseItem = RepairAuditFixtures.fileItem("base-unavailable-target", baseId, targetIds[2], "could-be-gone.txt")
        .copy(sessionId = partialSessionId)
    val baseRun = ScanRun(baseId, partialSessionId, ScanType.BASELINE, ScanStatus.COMPLETED, partialCreatedAt,
        partialStartedAt, partialStartedAt + 1, targetIds,
        targetIds.map { TargetScanOutcome(it, TargetScanStatus.COMPLETE, if (it == targetIds[2]) 1 else 0,
            if (it == targetIds[2]) 1 else 0) }, 1, 1)
    partialInventory.saveScanResult(FileScanResult(baseRun, listOf(baseItem)))
    val partialReady = partialPreparing.copy(status = SessionStatus.READY, startedAtEpochMillis = partialStartedAt,
        baselineScanId = baseId)
    check(partialSessions.updateSession(partialSessionId, SessionStatus.PREPARING, partialReady))
    check(partialSessions.updateSession(partialSessionId, SessionStatus.READY,
        partialReady.copy(status = SessionStatus.ACTIVE)))
    val partialSource = RepairAuditFixtures.partialScanScenario()
    val partialRun = partialSource.run.copy(sessionId = partialSessionId)
    val partialItems = partialSource.items.map { it.copy(sessionId = partialSessionId) }
    val partial = FileScanResult(partialRun, partialItems)
    partialInventory.saveScanResult(partial)
    expectFailure {
        runBlocking {
            partialInventory.saveFindings(listOf(FileChangeFinding("unsafe-remove", partialSessionId,
                FileChangeType.REMOVED, baseId, partial.run.id, listOf(baseItem.id), emptyList(),
                EvidenceClassification.INFERRED, "This removal is unsupported because one target was not fully enumerated.", now)))
        }
    }

    // Flow state and frozen session configuration.
    events.replaceWatchedApps(RepairAuditFixtures.watchedApps)
    check(events.observeWatchedApps().kotlinxFirst().map { it.packageName }.toSet() == RepairAuditFixtures.watchedApps.map { it.packageName }.toSet())
    val device = RepairAuditFixtures.deviceObservation(session.id)
    sessions.saveDeviceObservation(device)
    check(sessions.getSession(session.id)?.deviceObservationId == device.id)
    check(sessions.getDeviceObservation(device.id) == device)
    val permissionSnapshot = RepairAuditFixtures.permissionSnapshot(session.id)
    sessions.savePermissionSnapshot(permissionSnapshot)
    check(sessions.getSession(session.id)?.initialPermissionSnapshotId == permissionSnapshot.id)
    check(sessions.getPermissionSnapshots(session.id) == listOf(permissionSnapshot))

    val changedConfig = session.copy(configuration = session.configuration.copy(standbyEnabledBeforeSession = true))
    expectFailure { runBlocking { sessions.updateSession(session.id, SessionStatus.ACTIVE, changedConfig) } }

    // Source evidence must exist and have the same scope.
    val validEvidence = EvidenceRecord("evidence-app", session.id, now, now, EvidenceSource.USAGE_STATS_EVENTS,
        EvidenceType.APP_ACTIVITY, OperatingMode.FULL_REPAIR_SESSION, true, EvidenceClassification.OBSERVED,
        RecordReference(SourceRecordType.APP_ACTIVITY, "full-event"))
    evidence.saveEvidence(listOf(validEvidence))
    check(evidence.getEvidenceById("evidence-app") == validEvidence)
    expectFailure {
        runBlocking {
            evidence.saveEvidence(listOf(validEvidence.copy(id = "evidence-missing",
                sourceReference = RecordReference(SourceRecordType.APP_ACTIVITY, "does-not-exist"))))
        }
    }

    // Conservative comparison: content changes need successful hashes; incomplete enumeration blocks removals.
    fun completeResult(id: String, type: ScanType, rows: List<FileScanItem>): FileScanResult {
        val success = rows.count { it.hashStatus == FileHashStatus.SUCCESS }
        val comparisonRun = ScanRun(id, session.id, type, ScanStatus.COMPLETED, 20, 21, 22,
            listOf(RepairAuditFixtures.TARGET_ID),
            listOf(TargetScanOutcome(RepairAuditFixtures.TARGET_ID, TargetScanStatus.COMPLETE, rows.size, success)),
            rows.size, success)
        return FileScanResult(comparisonRun, rows)
    }
    val comparer = FileComparisonEngine()
    val oldFile = RepairAuditFixtures.fileItem("cmp-old", "cmp-base", name = "same.txt").copy(documentUri = "content://same")
    val newModified = RepairAuditFixtures.fileItem("cmp-new", "cmp-final", name = "same.txt",
        hash = RepairAuditFixtures.modifiedHash("same.txt")).copy(documentUri = "content://same")
    val modifications = comparer.compare(completeResult("cmp-base", ScanType.BASELINE, listOf(oldFile)),
        completeResult("cmp-final", ScanType.FINAL, listOf(newModified)), 30)
    check(modifications.any { it.type == FileChangeType.MODIFIED })
    val hashFailure = newModified.copy(id = "cmp-failed", scanRunId = "cmp-failed-final", sha256 = null,
        hashStatus = FileHashStatus.READ_ERROR, accessStatus = FileAccessStatus.READ_ERROR,
        classification = EvidenceClassification.UNAVAILABLE)
    val failedCompare = comparer.compare(completeResult("cmp-base", ScanType.BASELINE, listOf(oldFile)),
        completeResult("cmp-failed-final", ScanType.FINAL, listOf(hashFailure)), 31)
    check(failedCompare.none { it.type == FileChangeType.MODIFIED })
    check(failedCompare.any { it.type == FileChangeType.UNAVAILABLE })
    val gone = comparer.compare(completeResult("cmp-base", ScanType.BASELINE, listOf(oldFile)),
        completeResult("cmp-gone", ScanType.FINAL, emptyList()), 32)
    check(gone.single().type == FileChangeType.REMOVED)
    val movedFile = RepairAuditFixtures.fileItem("cmp-moved", "cmp-move-final", name = "renamed.txt",
        hash = oldFile.sha256).copy(documentUri = "content://renamed")
    val moved = comparer.compare(completeResult("cmp-base", ScanType.BASELINE, listOf(oldFile)),
        completeResult("cmp-move-final", ScanType.FINAL, listOf(movedFile)), 33)
    check(moved.any { it.type == FileChangeType.LIKELY_MOVED_OR_RENAMED })

    // Fake monitoring lifecycle: shared fakes preserve Full mode while standby preference is disabled.
    var tick = RepairAuditFixtures.REFERENCE_TIME + 10_000
    val graph = FakeDependencyGraph.create { tick++ }
    graph.capabilities.setStatus(CapabilityId.USAGE_ACCESS, CapabilityStatus.GRANTED)
    graph.capabilities.setStatus(CapabilityId.SAF_FOLDER_ACCESS, CapabilityStatus.GRANTED, RepairAuditFixtures.TARGET_ID)
    check(graph.monitoring.startLightweightStandby() is MonitoringCommandResult.Success)
    val started = graph.monitoring.startFullRepairSession(StartRepairSessionRequest(
        RepairAuditFixtures.watchedApps, RepairAuditFixtures.targets)) as MonitoringCommandResult.Success
    check(started.session?.status == SessionStatus.ACTIVE)
    check(graph.operatingMode.getModeState().mode == OperatingMode.FULL_REPAIR_SESSION)
    graph.monitoring.stopLightweightStandby()
    check(graph.operatingMode.getModeState().mode == OperatingMode.FULL_REPAIR_SESSION)
    check(!graph.operatingMode.isStandbyEnabled())
    val activeSessionId = requireNotNull(started.session).id
    val ended = graph.monitoring.endFullRepairSession(activeSessionId) as MonitoringCommandResult.Success
    check(ended.session?.status == SessionStatus.AWAITING_FINAL_SCAN)
    check(graph.inventory.getScanRun("final-$activeSessionId")?.status == ScanStatus.COMPLETED)
    val productionDependencies = RepositoryDependencies(graph.sessions, graph.appActivity, graph.inventory,
        graph.evidence, graph.usb, graph.operatingMode, graph.capabilities, graph.scanExecutor,
        graph.reports, graph.monitoring)
    val fakeSelection = DebugRepositorySelector.select(true, productionDependencies) { tick++ }
    check(fakeSelection.fakeStore != null && fakeSelection.repositories.sessions !== productionDependencies.sessions)
    val productionSelection = DebugRepositorySelector.select(false, productionDependencies) { tick++ }
    check(productionSelection.fakeStore == null && productionSelection.repositories === productionDependencies)

    // Partial-baseline continuation is owner-confirmed, retries under the frozen target list,
    // and only promotes the session after a complete enumeration is persisted.
    val preparingSessionId = "partial-baseline-owner-check"
    val preparingSession = RepairSession(preparingSessionId, SessionStatus.PREPARING,
        RepairAuditFixtures.REFERENCE_TIME - 1, RepairAuditFixtures.REFERENCE_TIME, null,
        RepairAuditFixtures.configuration())
    var continuationTick = RepairAuditFixtures.REFERENCE_TIME + 10
    val continuationStore = FakeStore(FakeState(
        sessions = mapOf(preparingSessionId to preparingSession),
        modeState = OperatingModeState(OperatingMode.FULL_REPAIR_SESSION, preparingSessionId, continuationTick)
    ))
    val continuationSessions = FakeSessionRepository(continuationStore)
    val continuationInventory = FakeFileInventoryRepository(continuationStore)
    val continuationModes = FakeOperatingModeRepository(continuationStore)
    val continuationEvidence = FakeEvidenceRepository(continuationStore)
    val continuationScanner = FakeFileScanExecutor(continuationInventory) { continuationTick++ }
    val continuationController: MonitoringController = FakeMonitoringController(continuationStore, continuationModes,
        continuationSessions, continuationInventory, continuationScanner,
        FakeCapabilityChecker(now = { continuationTick++ }), continuationEvidence) { continuationTick++ }
    val partialBaseline = ScanRun("partial-baseline-first-attempt", preparingSessionId,
        ScanType.BASELINE, ScanStatus.PARTIAL, continuationTick, continuationTick,
        continuationTick + 1, listOf(RepairAuditFixtures.TARGET_ID),
        listOf(TargetScanOutcome(RepairAuditFixtures.TARGET_ID, TargetScanStatus.PARTIAL,
            0, 0, "Enumeration was incomplete")), 0, 0, "Initial baseline enumeration was incomplete")
    continuationInventory.saveScanResult(FileScanResult(partialBaseline, emptyList()))
    val notConfirmed = continuationController.continuePartialBaselineAfterOwnerConfirmation(preparingSessionId, false)
    check(notConfirmed is MonitoringCommandResult.Rejected)
    check(continuationSessions.getSession(preparingSessionId)?.status == SessionStatus.PREPARING)
    val confirmed = continuationController.continuePartialBaselineAfterOwnerConfirmation(preparingSessionId, true)
    check(confirmed is MonitoringCommandResult.Success)
    check(continuationSessions.getSession(preparingSessionId)?.status == SessionStatus.ACTIVE)
    check(continuationInventory.getScanRun(partialBaseline.id)?.status == ScanStatus.PARTIAL)
    check(continuationModes.getModeState().mode == OperatingMode.FULL_REPAIR_SESSION)

    // Recovery reconciles the Room/DataStore crash window and never reconstructs missing activity.
    val recoveryPreparingId = "recovery-preparing-session"
    val recoveryAt = RepairAuditFixtures.REFERENCE_TIME + 40_000
    val recoveryPreparing = RepairAuditFixtures.session(SessionStatus.PREPARING, recoveryPreparingId)
    val preparingRecoveryStore = FakeStore(FakeState(
        sessions = mapOf(recoveryPreparingId to recoveryPreparing),
        modeState = OperatingModeState(OperatingMode.INACTIVE, null, recoveryAt),
        standbyEnabled = true
    ))
    val (preparingRecoveryController, preparingRepos) = recoveryController(preparingRecoveryStore) { recoveryAt + 1 }
    val preparingRecovery = preparingRecoveryController.recover(RecoveryTrigger.PROCESS_RESTART)
    check(preparingRecovery.modeState == OperatingModeState(OperatingMode.FULL_REPAIR_SESSION,
        recoveryPreparingId, recoveryAt + 1))
    check(preparingRepos.first.getSession(recoveryPreparingId)?.status == SessionStatus.PREPARING)
    check(preparingRecovery.status == MonitoringStatus.MANUAL_RESUME_REQUIRED && preparingRecovery.gapIds.size == 1)
    val preparingGap = preparingRepos.third.observeMonitoringGaps(RecordScope.Session(recoveryPreparingId)).first().single()
    check(preparingGap.reason == GapReason.PROCESS_RESTART && preparingGap.intervalKnowledge == GapIntervalKnowledge.UNKNOWN)

    val recoveryActiveId = "recovery-active-session"
    val recoveryActive = RepairAuditFixtures.session(SessionStatus.ACTIVE, recoveryActiveId)
    val activeBaseline = completeBaselineFor(recoveryActive)
    val activeRecoveryStore = FakeStore(FakeState(
        sessions = mapOf(recoveryActiveId to recoveryActive),
        scans = mapOf(activeBaseline.id to activeBaseline),
        modeState = OperatingModeState(OperatingMode.FULL_REPAIR_SESSION, recoveryActiveId, recoveryAt)
    ))
    val (activeRecoveryController, activeRepos) = recoveryController(activeRecoveryStore) { recoveryAt + 2 }
    val activeRecovery = activeRecoveryController.recover(RecoveryTrigger.BOOT)
    check(activeRepos.first.getSession(recoveryActiveId)?.status == SessionStatus.INTERRUPTED)
    check(activeRecovery.gapIds.size == 1)
    check(activeRepos.third.observeMonitoringGaps(RecordScope.Session(recoveryActiveId)).first().single().reason == GapReason.REBOOT_DETECTED)

    val awaitingId = "recovery-awaiting-final"
    val awaitingSession = RepairAuditFixtures.session(SessionStatus.AWAITING_FINAL_SCAN, awaitingId)
    val awaitingBaseline = completeBaselineFor(awaitingSession)
    val awaitingStore = FakeStore(FakeState(
        sessions = mapOf(awaitingId to awaitingSession),
        scans = mapOf(awaitingBaseline.id to awaitingBaseline),
        modeState = OperatingModeState(OperatingMode.FULL_REPAIR_SESSION, awaitingId, recoveryAt)
    ))
    val (awaitingController, awaitingRepos) = recoveryController(awaitingStore) { recoveryAt + 3 }
    val awaitingRecovery = awaitingController.recover(RecoveryTrigger.PROCESS_RESTART)
    check(awaitingRepos.first.getSession(awaitingId)?.status == SessionStatus.AWAITING_FINAL_SCAN)
    check(awaitingRecovery.modeState.mode == OperatingMode.FULL_REPAIR_SESSION && awaitingRecovery.gapIds.isEmpty())

    // USB observations remain observations; no model has a transfer-claim field.
    usb.saveObservations(RepairAuditFixtures.usbObservations())
    check(usb.getObservations(RecordScope.Session(session.id)).size == 4)

    println("PASS: deterministic fixture helpers and empty-file SHA-256")
    println("PASS: session lifecycle fixtures and all six file finding types")
    println("PASS: 5,000 and 50,000 item fixture generation")
    println("PASS: 100 enumerated / 98 hashed remains COMPLETED with all 100 items")
    println("PASS: standby retention strict cutoff; Full-session event survives")
    println("PASS: partial target enumeration cannot produce REMOVED")
    println("PASS: watchlist Flow, session config, device and initial permission references are consistent")
    println("PASS: evidence source existence and session scope are enforced")
    println("PASS: conservative comparison distinguishes modification, unavailable, removal and likely move")
    println("PASS: fake monitoring lifecycle keeps Full mode independent of standby preference")
    println("PASS: owner-confirmed partial-baseline continuation is callable through MonitoringController")
    println("PASS: debug selector switches fake/production dependency bundles")
    println("PASS: process recovery reconciles mode/session crash windows and preserves unknown gaps")
    println("PASS: USB observations persist without transfer attribution")
    println("14 fake/fixture verification groups passed")
}

private suspend fun <T> kotlinx.coroutines.flow.Flow<T>.kotlinxFirst(): T = first()
