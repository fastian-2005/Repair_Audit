package com.alpha.repairaudit.fixtures

import com.alpha.repairaudit.core.model.*
import java.security.MessageDigest

/** Deterministic test/development fixtures. These values are synthetic, not collected evidence. */
object RepairAuditFixtures {
    const val REFERENCE_TIME = 1_735_689_600_000L // 2025-01-01T00:00:00Z
    const val SESSION_ID = "session-demo-001"
    const val TARGET_ID = "target-documents"
    const val TARGET_URI = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"

    fun seconds(value: Long) = value * 1_000L
    fun minutes(value: Long) = seconds(value * 60L)
    fun hours(value: Long) = minutes(value * 60L)
    fun days(value: Long) = hours(value * 24L)
    fun atOffsetMillis(offset: Long) = REFERENCE_TIME + offset
    fun stableId(prefix: String, value: String) = "$prefix-${sha256(value).take(16)}"
    fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    val emptyFileSha256: String get() = sha256("")
    fun originalHash(name: String) = sha256("original:$name")
    fun modifiedHash(name: String) = sha256("modified:$name")

    val watchedApps = listOf(
        WatchedApp("com.android.settings", "Settings"),
        WatchedApp("com.google.android.apps.photos", "Photos"),
        WatchedApp("com.android.documentsui", "Files")
    )
    val targets = listOf(ScanTarget(TARGET_ID, ScanTargetType.SAF_FOLDER, "Documents", TARGET_URI))
    val mediaStoreTargets = listOf(
        ScanTarget("target-images", ScanTargetType.MEDIASTORE_IMAGES, "Images"),
        ScanTarget("target-video", ScanTargetType.MEDIASTORE_VIDEO, "Videos"),
        ScanTarget("target-audio", ScanTargetType.MEDIASTORE_AUDIO, "Audio"),
        ScanTarget("target-files", ScanTargetType.MEDIASTORE_FILES, "Media files")
    )

    fun configuration(
        apps: List<WatchedApp> = watchedApps,
        scanTargets: List<ScanTarget> = targets,
        standby: Boolean = false
    ) = MonitoringConfiguration(apps, scanTargets, 60L, standby)

    fun session(status: SessionStatus = SessionStatus.ACTIVE, id: String = SESSION_ID): RepairSession {
        val created = atOffsetMillis(-days(1))
        val start = atOffsetMillis(-hours(2))
        val baseline = "scan-baseline-$id"
        val final = "scan-final-$id"
        val finalRequested = atOffsetMillis(-minutes(5))
        return when (status) {
            SessionStatus.PREPARING -> RepairSession(id, status, created, null, null, configuration())
            SessionStatus.INTERRUPTED -> RepairSession(id, status, created, start, null,
                configuration(), baselineScanId = null)
            SessionStatus.READY -> RepairSession(id, status, created, start, null,
                configuration(), baselineScanId = baseline)
            SessionStatus.ACTIVE -> RepairSession(id, status, created, start, null,
                configuration(), baselineScanId = baseline)
            SessionStatus.AWAITING_FINAL_SCAN -> RepairSession(id, status, created, start, null,
                configuration(), baselineScanId = baseline, finalScanRequestedAtEpochMillis = finalRequested)
            SessionStatus.COMPLETED -> RepairSession(id, status, created, start,
                atOffsetMillis(-minutes(1)), configuration(), baselineScanId = baseline,
                finalScanId = final, reportId = "report-$id", finalScanRequestedAtEpochMillis = finalRequested)
            SessionStatus.FAILED -> RepairSession(id, status, created, start,
                atOffsetMillis(-minutes(1)), configuration(), failureReason = "Synthetic failure")
        }
    }

    fun appEvent(
        id: String = "app-event-001",
        mode: OperatingMode = OperatingMode.FULL_REPAIR_SESSION,
        sessionId: String? = SESSION_ID,
        eventAt: Long = atOffsetMillis(-minutes(35)),
        packageName: String = "com.google.android.apps.photos"
    ) = AppActivityEvent(id, packageName, "Photos", AppActivityType.FOREGROUND, 1,
        eventAt, eventAt + seconds(2), operatingMode = mode, sessionId = sessionId,
        belongsToRepairSession = mode == OperatingMode.FULL_REPAIR_SESSION)

    fun fileItem(
        id: String,
        scanId: String,
        targetId: String = TARGET_ID,
        name: String = "$id.txt",
        hash: String? = originalHash(name),
        hashStatus: FileHashStatus = FileHashStatus.SUCCESS,
        access: FileAccessStatus = if (hashStatus == FileHashStatus.SUCCESS) FileAccessStatus.READABLE else FileAccessStatus.READ_ERROR,
        scannedAt: Long = REFERENCE_TIME
    ) = FileScanItem(
        id = id, scanRunId = scanId, sessionId = SESSION_ID, targetId = targetId,
        displayName = name, documentUri = "content://fixture/$id", mimeType = "text/plain",
        sizeBytes = 128L, createdAtEpochMillis = atOffsetMillis(-days(30)),
        modifiedAtEpochMillis = atOffsetMillis(-days(2)), sha256 = if (hashStatus == FileHashStatus.SUCCESS) hash else null,
        hashStatus = hashStatus, accessStatus = access, scannedAtEpochMillis = scannedAt,
        classification = if (hashStatus == FileHashStatus.SUCCESS) EvidenceClassification.OBSERVED else EvidenceClassification.UNAVAILABLE,
        details = if (hashStatus == FileHashStatus.SUCCESS) null else "Synthetic access/hash limitation",
        providerItemId = id, relativePath = name
    )

    fun scanRun(
        id: String,
        type: ScanType,
        status: ScanStatus,
        itemCount: Int,
        hashedCount: Int = itemCount,
        targetIds: List<String> = listOf(TARGET_ID),
        outcomes: List<TargetScanOutcome> = listOf(
            TargetScanOutcome(
                targetIds.first(),
                TargetScanStatus.COMPLETE,
                itemCount,
                hashedCount,
                accessCoverage = TargetAccessCoverage.COMPLETE
            )
        ),
        details: String? = null
    ) = ScanRun(id, SESSION_ID, type, status, atOffsetMillis(-hours(1)), atOffsetMillis(-hours(1)) + 1,
        if (status in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL, ScanStatus.FAILED, ScanStatus.CANCELLED)) REFERENCE_TIME else null,
        targetIds, outcomes, itemCount, hashedCount, details)

    data class FileChangesScenario(
        val session: RepairSession,
        val baseline: FileScanResult,
        val comparison: FileScanResult,
        val findings: List<FileChangeFinding>
    )

    fun fileChangesScenario(): FileChangesScenario {
        val baselineId = "scan-file-changes-base"
        val comparisonId = "scan-file-changes-final"
        val baseItems = listOf(
            fileItem("base-keep", baselineId, name = "keep.txt"),
            fileItem("base-remove", baselineId, name = "removed.txt"),
            fileItem("base-mod", baselineId, name = "modified.txt"),
            fileItem("base-move", baselineId, name = "old-name.txt")
        )
        val compareItems = listOf(
            fileItem("cmp-keep", comparisonId, name = "keep.txt"),
            fileItem("cmp-mod", comparisonId, name = "modified.txt", hash = modifiedHash("modified.txt")),
            fileItem("cmp-move", comparisonId, name = "new-name.txt"),
            fileItem("cmp-dup-1", comparisonId, name = "copy-a.txt", hash = originalHash("duplicate")),
            fileItem("cmp-dup-2", comparisonId, name = "copy-b.txt", hash = originalHash("duplicate")),
            fileItem("cmp-added", comparisonId, name = "added.txt"),
            fileItem("cmp-unavailable", comparisonId, name = "locked.txt", hash = null,
                hashStatus = FileHashStatus.PERMISSION_DENIED, access = FileAccessStatus.PERMISSION_DENIED)
        )
        val base = FileScanResult(scanRun(baselineId, ScanType.BASELINE, ScanStatus.COMPLETED, baseItems.size), baseItems)
        val comparison = FileScanResult(scanRun(comparisonId, ScanType.FINAL, ScanStatus.COMPLETED,
            compareItems.size, compareItems.count { it.hashStatus == FileHashStatus.SUCCESS }), compareItems)
        val findings = listOf(
            finding("finding-added", FileChangeType.ADDED, baselineId, comparisonId, emptyList(), listOf("cmp-added")),
            finding("finding-removed", FileChangeType.REMOVED, baselineId, comparisonId, listOf("base-remove"), emptyList()),
            finding("finding-modified", FileChangeType.MODIFIED, baselineId, comparisonId, listOf("base-mod"), listOf("cmp-mod")),
            finding("finding-move", FileChangeType.LIKELY_MOVED_OR_RENAMED, baselineId, comparisonId, listOf("base-move"), listOf("cmp-move")),
            finding("finding-duplicate", FileChangeType.DUPLICATE, baselineId, comparisonId, emptyList(), listOf("cmp-dup-1", "cmp-dup-2")),
            finding("finding-unavailable", FileChangeType.UNAVAILABLE, baselineId, comparisonId, emptyList(), listOf("cmp-unavailable"), EvidenceClassification.UNAVAILABLE)
        )
        return FileChangesScenario(session(SessionStatus.ACTIVE).copy(baselineScanId = baselineId), base, comparison, findings)
    }

    fun finding(id: String, type: FileChangeType, baseline: String, comparison: String,
                baselineItems: List<String>, comparisonItems: List<String>,
                classification: EvidenceClassification = EvidenceClassification.INFERRED) =
        FileChangeFinding(id, SESSION_ID, type, baseline, comparison, baselineItems, comparisonItems,
            classification, "Synthetic $type comparison result; does not identify an actor.", REFERENCE_TIME)

    fun partialScanScenario(): FileScanResult {
        val id = "scan-partial"
        val ids = listOf("target-complete", "target-partial", "target-unavailable")
        val targetsOutcomes = listOf(
            TargetScanOutcome(ids[0], TargetScanStatus.COMPLETE, 1, 1),
            TargetScanOutcome(ids[1], TargetScanStatus.PARTIAL, 1, 0, "Enumeration stopped after permission loss"),
            TargetScanOutcome(ids[2], TargetScanStatus.UNAVAILABLE, 0, 0, "Provider unavailable")
        )
        val items = listOf(
            fileItem("partial-readable", id, ids[0], "readable.txt"),
            fileItem("partial-denied", id, ids[1], "denied.txt", null,
                FileHashStatus.PERMISSION_DENIED, FileAccessStatus.PERMISSION_DENIED)
        )
        return FileScanResult(scanRun(id, ScanType.RECOVERY, ScanStatus.PARTIAL, items.size, 1,
            ids, targetsOutcomes, "At least one selected target was not completely enumerated."), items)
    }

    fun standbyHistory(nowEpochMillis: Long = REFERENCE_TIME): List<AppActivityEvent> {
        val cutoff = RetentionPolicy.standbyCutoffMillis(nowEpochMillis)
        return listOf(5L, 4L, 3L, 2L, 1L, 0L).mapIndexed { index, ageDays ->
            val at = nowEpochMillis - days(ageDays)
            check(ageDays != 3L || at == cutoff)
            appEvent("standby-${index + 1}", OperatingMode.LIGHTWEIGHT_STANDBY, null, at)
        }
    }

    fun usbObservations(): List<UsbConnectionObservation> = listOf(
        UsbConnectionObservation("usb-connect", SESSION_ID, OperatingMode.FULL_REPAIR_SESSION, true,
            UsbConnectionState.CONNECTION_SIGNAL, true, null, null, null, UsbModeSource.PUBLIC_SIGNAL,
            EvidenceSource.USB_STATE_BROADCAST, REFERENCE_TIME - minutes(15), REFERENCE_TIME - minutes(15),
            CapabilityStatus.GRANTED, CapabilityStatus.UNAVAILABLE, EvidenceClassification.OBSERVED,
            "Connection signal; connected host identity and file transfer are unknown."),
        UsbConnectionObservation("usb-mode", SESSION_ID, OperatingMode.FULL_REPAIR_SESSION, true,
            UsbConnectionState.UNKNOWN, null, true, true, false, UsbModeSource.EXPERIMENTAL_AOSP_USB_STATE,
            EvidenceSource.USB_STATE_BROADCAST, REFERENCE_TIME - minutes(10), REFERENCE_TIME - minutes(10),
            CapabilityStatus.UNAVAILABLE, CapabilityStatus.LIMITED, EvidenceClassification.OBSERVED,
            "Experimental mode flags; not evidence of file transfer."),
        UsbConnectionObservation("usb-disconnect", SESSION_ID, OperatingMode.FULL_REPAIR_SESSION, true,
            UsbConnectionState.DISCONNECTION_SIGNAL, false, null, null, null, UsbModeSource.PUBLIC_SIGNAL,
            EvidenceSource.USB_STATE_BROADCAST, REFERENCE_TIME - minutes(8), REFERENCE_TIME - minutes(8),
            CapabilityStatus.GRANTED, CapabilityStatus.UNAVAILABLE, EvidenceClassification.OBSERVED,
            "Disconnection signal observed; host identity and any prior transfer are unknown."),
        UsbConnectionObservation("usb-unavailable", SESSION_ID, OperatingMode.FULL_REPAIR_SESSION, true,
            UsbConnectionState.UNKNOWN, null, null, null, null, nullModeSource(), EvidenceSource.USB_STATE_BROADCAST,
            null, REFERENCE_TIME - minutes(2), CapabilityStatus.UNAVAILABLE, CapabilityStatus.UNAVAILABLE,
            EvidenceClassification.UNAVAILABLE, "USB observation unavailable on this device.")
    )

    private fun nullModeSource() = UsbModeSource.UNAVAILABLE

    fun deviceObservation(sessionId: String = SESSION_ID) = DeviceObservation(
        "device-$sessionId", sessionId, "Example Manufacturer", "Example Device", "Android 14", 34,
        "1.0.0-debug", REFERENCE_TIME)

    fun evidenceRecord(sourceEvent: AppActivityEvent = appEvent()) = EvidenceRecord(
        id = "evidence-${sourceEvent.id}", sessionId = sourceEvent.sessionId,
        eventAtEpochMillis = sourceEvent.eventAtEpochMillis,
        collectedAtEpochMillis = sourceEvent.collectedAtEpochMillis,
        source = sourceEvent.source, type = EvidenceType.APP_ACTIVITY,
        operatingMode = sourceEvent.operatingMode, belongsToRepairSession = sourceEvent.belongsToRepairSession,
        classification = EvidenceClassification.OBSERVED,
        sourceReference = RecordReference(SourceRecordType.APP_ACTIVITY, sourceEvent.id),
        details = mapOf("fixture" to "synthetic", "meaning" to "app activity observation"))

    fun reportSummary(sessionId: String = SESSION_ID, baselineId: String = "scan-baseline-$SESSION_ID",
                      finalId: String = "scan-final-$SESSION_ID",
                      coverage: ReportCoverage = ReportCoverage.COMPLETE_SELECTED_SCOPE) = ReportSummary(
        id = "report-$sessionId", sessionId = sessionId, generatedAtEpochMillis = REFERENCE_TIME,
        monitoredScope = configuration(), baselineScanId = if (coverage == ReportCoverage.COMPLETE_SELECTED_SCOPE) baselineId else null,
        finalScanId = if (coverage == ReportCoverage.COMPLETE_SELECTED_SCOPE) finalId else null,
        coverage = coverage, appActivityCount = 3, fileChangeCount = 0, monitoringGapCount = 0,
        evidenceCounts = EvidenceClassification.values().associateWith { 0 },
        limitations = if (coverage == ReportCoverage.COMPLETE_SELECTED_SCOPE) emptyList()
            else listOf("Synthetic fixture has incomplete selected-scope coverage."))

    fun reportExport(reportId: String = "report-$SESSION_ID", sessionId: String = SESSION_ID) = ReportExportMetadata(
        id = "export-$sessionId", reportId = reportId, sessionId = sessionId,
        exportedAtEpochMillis = REFERENCE_TIME, format = ReportExportFormat.JSON,
        destinationUri = "content://fixture/reports/$sessionId.json", sha256 = sha256("synthetic-report-$sessionId"),
        verificationStatus = VerificationStatus.NOT_PERFORMED)

    fun reportData(session: RepairSession = session()) : ReportData {
        val event = appEvent(sessionId = session.id)
        return ReportData(session, deviceObservation(session.id), listOf(permissionSnapshot(session.id)), listOf(event),
            emptyList(), emptyList(), emptyList(), listOf(monitoringHealth(session.id)), listOf(monitoringGap(session.id)),
            emptyList(), listOf(evidenceRecord(event)), null, emptyList())
    }

    fun capabilityResults(): List<CapabilityResult> = CapabilityId.values().mapIndexed { index, capability ->
        val status = when (index % 5) {
            0 -> CapabilityStatus.GRANTED
            1 -> CapabilityStatus.DENIED
            2 -> CapabilityStatus.LIMITED
            3 -> CapabilityStatus.UNSUPPORTED
            else -> CapabilityStatus.UNAVAILABLE
        }
        CapabilityResult(capability, status, REFERENCE_TIME, details = "Deterministic synthetic capability result")
    }

    fun permissionSnapshot(sessionId: String? = SESSION_ID) = PermissionSnapshot(
        "permissions-${sessionId ?: "standby"}", sessionId, REFERENCE_TIME, capabilityResults())

    fun monitoringHealth(sessionId: String? = SESSION_ID, mode: OperatingMode = OperatingMode.FULL_REPAIR_SESSION) =
        MonitoringHealth("health-${sessionId ?: "standby"}", mode, sessionId, CollectorType.USAGE,
            MonitoringStatus.RUNNING, REFERENCE_TIME, REFERENCE_TIME - minutes(1), "Synthetic health observation")

    fun monitoringGap(sessionId: String? = SESSION_ID, mode: OperatingMode = OperatingMode.FULL_REPAIR_SESSION) =
        MonitoringGap("gap-${sessionId ?: "standby"}", mode, sessionId, CollectorType.USAGE,
            null, null, REFERENCE_TIME, GapReason.PROCESS_RESTART, EvidenceSource.MONITORING_SCHEDULER,
            GapRecoveryState.PENDING, GapIntervalKnowledge.UNKNOWN, "Gap interval unknown; no missing activity inferred.")

    fun collectorCheckpoint(
        collector: CollectorType = CollectorType.USAGE,
        scope: RecordScope = RecordScope.Standby,
        queriedUpToEpochMillis: Long = REFERENCE_TIME,
        updatedAtEpochMillis: Long = REFERENCE_TIME
    ) = CollectorCheckpoint(collector, scope, queriedUpToEpochMillis, updatedAtEpochMillis)

    fun standbyRun(
        id: String = "standby-run-001",
        outcome: StandbyRunOutcome = StandbyRunOutcome.COMPLETED,
        startedAtEpochMillis: Long = REFERENCE_TIME,
        endedAtEpochMillis: Long = startedAtEpochMillis + seconds(1),
        scheduledAtEpochMillis: Long? = startedAtEpochMillis,
        windowFromEpochMillis: Long? = startedAtEpochMillis - minutes(StandbyDefaults.DEFAULT_INTERVAL_MINUTES),
        windowToEpochMillis: Long? = startedAtEpochMillis,
        eventsCollected: Int = 3,
        delayMillis: Long? = null,
        peakMemoryBytes: Long? = null,
        cpuTimeMillis: Long? = null,
        details: String? = if (outcome == StandbyRunOutcome.COMPLETED) null else "Synthetic $outcome standby run"
    ) = StandbyRun(id, scheduledAtEpochMillis, startedAtEpochMillis, endedAtEpochMillis,
        outcome, windowFromEpochMillis, windowToEpochMillis, eventsCollected, delayMillis,
        peakMemoryBytes, cpuTimeMillis, details)

    val failedStandbyRun = standbyRun(id = "standby-run-failed", outcome = StandbyRunOutcome.FAILED,
        windowFromEpochMillis = null, windowToEpochMillis = null, eventsCollected = 0,
        details = "Synthetic collection failure")
}
