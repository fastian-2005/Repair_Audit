package com.alpha.repairaudit.core.analysis

import com.alpha.repairaudit.core.model.*

data class EvidenceJournalInputs(
    val session: RepairSession,
    val appActivity: List<AppActivityEvent>,
    val usbObservations: List<UsbConnectionObservation>,
    val findings: List<FileChangeFinding>,
    val gaps: List<MonitoringGap>,
    val health: List<MonitoringHealth>,
    val scans: List<ScanRun>,
    val permissionSnapshots: List<PermissionSnapshot>,
    val device: DeviceObservation?
)

object EvidenceJournalBuilder {
    fun build(inputs: EvidenceJournalInputs): List<EvidenceRecord> {
        val session = inputs.session
        val sessionId = session.id
        val records = buildList {
            inputs.appActivity.filter { it.sessionId == sessionId }.forEach { event ->
                add(record(sessionId, "app", event.id, event.eventAtEpochMillis, event.collectedAtEpochMillis,
                    event.source, EvidenceType.APP_ACTIVITY, EvidenceClassification.OBSERVED,
                    SourceRecordType.APP_ACTIVITY, event.id,
                    details = mapOf("packageName" to event.packageName, "eventType" to event.eventType.name)))
            }
            inputs.usbObservations.filter { it.sessionId == sessionId }.forEach { observation ->
                add(record(sessionId, "usb", observation.id, observation.eventAtEpochMillis, observation.collectedAtEpochMillis,
                    observation.source, EvidenceType.USB_CONNECTION, observation.classification,
                    SourceRecordType.USB_OBSERVATION, observation.id,
                    details = mapOf("state" to observation.connectionState.name, "modeSource" to observation.modeSource.name)))
            }
            inputs.findings.filter { it.sessionId == sessionId }.forEach { finding ->
                add(record(sessionId, "finding", finding.id, finding.changeAtEpochMillis, finding.comparedAtEpochMillis,
                    EvidenceSource.FILE_COMPARISON, EvidenceType.FILE_CHANGE, finding.classification,
                    SourceRecordType.FILE_CHANGE, finding.id,
                    supportingReferences = listOf(
                        RecordReference(SourceRecordType.SCAN_RUN, finding.baselineScanId),
                        RecordReference(SourceRecordType.SCAN_RUN, finding.comparisonScanId)),
                    details = mapOf("findingType" to finding.type.name, "comparisonScanId" to finding.comparisonScanId)))
            }
            inputs.scans.filter { it.sessionId == sessionId && it.status in TERMINAL_SCAN_STATUSES }
                .filter { it.endedAtEpochMillis != null }.forEach { scan ->
                    val endedAt = requireNotNull(scan.endedAtEpochMillis)
                    val classification = if (scan.status in setOf(ScanStatus.COMPLETED, ScanStatus.PARTIAL))
                        EvidenceClassification.OBSERVED else EvidenceClassification.UNAVAILABLE
                    val incompleteTargets = scan.targetIds.filter { targetId ->
                        scan.targetOutcomes.none { it.targetId == targetId && it.status == TargetScanStatus.COMPLETE }
                    }.joinToString(",")
                    add(record(sessionId, "scan", scan.id, endedAt, endedAt,
                        EvidenceSource.FILE_SCANNER, EvidenceType.FILE_SCAN, classification,
                        SourceRecordType.SCAN_RUN, scan.id,
                        details = mapOf("scanType" to scan.type.name, "scanStatus" to scan.status.name,
                            "incompleteTargetIds" to incompleteTargets)))
                }
            inputs.gaps.filter { it.sessionId == sessionId }.forEach { gap ->
                add(record(sessionId, "gap", gap.id, gap.startedAtEpochMillis, gap.detectedAtEpochMillis,
                    gap.source, EvidenceType.MONITORING_GAP, EvidenceClassification.UNAVAILABLE,
                    SourceRecordType.MONITORING_GAP, gap.id,
                    details = mapOf("reason" to gap.reason.name, "intervalKnowledge" to gap.intervalKnowledge.name,
                        "recoveryState" to gap.recoveryState.name)))
            }
            inputs.health.filter { it.sessionId == sessionId }.forEach { health ->
                add(record(sessionId, "health", health.id, health.checkedAtEpochMillis, health.checkedAtEpochMillis,
                    EvidenceSource.MONITORING_SCHEDULER, EvidenceType.MONITORING_HEALTH,
                    EvidenceClassification.OBSERVED, SourceRecordType.MONITORING_HEALTH, health.id,
                    details = mapOf("collector" to health.collector.name, "status" to health.status.name)))
            }
            session.initialPermissionSnapshotId?.let { snapshotId ->
                inputs.permissionSnapshots.firstOrNull { it.id == snapshotId && it.sessionId == sessionId }?.let { snapshot ->
                    add(record(sessionId, "permission", snapshot.id, snapshot.capturedAtEpochMillis, snapshot.capturedAtEpochMillis,
                        EvidenceSource.CAPABILITY_CHECK, EvidenceType.CAPABILITY, EvidenceClassification.OBSERVED,
                        SourceRecordType.PERMISSION_SNAPSHOT, snapshot.id))
                }
            }
            inputs.device?.takeIf { it.sessionId == sessionId }?.let { device ->
                add(record(sessionId, "device", device.id, device.observedAtEpochMillis, device.observedAtEpochMillis,
                    EvidenceSource.DEVICE_INFO, EvidenceType.DEVICE_OBSERVATION, EvidenceClassification.OBSERVED,
                    SourceRecordType.DEVICE_OBSERVATION, device.id))
            }
            lifecycle(session, "SESSION_CREATED", session.createdAtEpochMillis)?.let(::add)
            lifecycle(session, "SESSION_STARTED", session.startedAtEpochMillis)?.let(::add)
            lifecycle(session, "PARTIAL_BASELINE_ACCEPTED", session.partialBaselineAcceptedAtEpochMillis)?.let(::add)
            lifecycle(session, "FINAL_SCAN_REQUESTED", session.finalScanRequestedAtEpochMillis)?.let(::add)
            if (session.status == SessionStatus.COMPLETED)
                lifecycle(session, "SESSION_COMPLETED", session.endedAtEpochMillis)?.let(::add)
        }
        return records.sortedWith(compareBy<EvidenceRecord> { it.eventAtEpochMillis ?: it.collectedAtEpochMillis }
            .thenBy { it.collectedAtEpochMillis }.thenBy { it.id })
    }

    private fun record(
        sessionId: String,
        kind: String,
        sourceId: String,
        eventAt: Long?,
        collectedAt: Long,
        source: EvidenceSource,
        type: EvidenceType,
        classification: EvidenceClassification,
        referenceType: SourceRecordType,
        referenceId: String,
        supportingReferences: List<RecordReference> = emptyList(),
        details: Map<String, String> = emptyMap()
    ) = EvidenceRecord(
        id = "ev-$kind-$sourceId",
        sessionId = sessionId,
        eventAtEpochMillis = eventAt,
        collectedAtEpochMillis = collectedAt,
        source = source,
        type = type,
        operatingMode = OperatingMode.FULL_REPAIR_SESSION,
        belongsToRepairSession = true,
        classification = classification,
        sourceReference = RecordReference(referenceType, referenceId),
        supportingReferences = supportingReferences,
        details = details
    )

    private fun lifecycle(session: RepairSession, event: String, at: Long?): EvidenceRecord? {
        if (at == null) return null
        return EvidenceRecord(
            id = "ev-session-${session.id}-$event",
            sessionId = session.id,
            eventAtEpochMillis = at,
            collectedAtEpochMillis = at,
            source = EvidenceSource.SESSION_CONTROLLER,
            type = EvidenceType.SESSION_EVENT,
            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
            belongsToRepairSession = true,
            classification = EvidenceClassification.OBSERVED,
            sourceReference = RecordReference(SourceRecordType.SESSION, session.id),
            details = mapOf("event" to event)
        )
    }

    private val TERMINAL_SCAN_STATUSES = setOf(
        ScanStatus.COMPLETED, ScanStatus.PARTIAL, ScanStatus.FAILED, ScanStatus.CANCELLED)
}
