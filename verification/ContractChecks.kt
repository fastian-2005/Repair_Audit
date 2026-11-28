import com.alpha.repaireaudit.core.model.*

fun main() {
    var checks = 0
    fun checkCase(name: String, block: () -> Unit) {
        block()
        checks++
        println("PASS: $name")
    }
    fun rejected(block: () -> Unit) {
        check(runCatching(block).exceptionOrNull() is IllegalArgumentException)
    }

    val standbyEvent = AppActivityEvent(
        id = "event-standby", packageName = "com.example.gallery", appLabelSnapshot = "Gallery",
        eventType = AppActivityType.FOREGROUND, platformEventType = 1,
        eventAtEpochMillis = 100, collectedAtEpochMillis = 120,
        operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY,
        sessionId = null, belongsToRepairSession = false
    )
    checkCase("Standby event accepted without session") { check(!standbyEvent.belongsToRepairSession) }
    checkCase("Standby event rejects session ID") {
        rejected { standbyEvent.copy(sessionId = "session-1") }
    }
    checkCase("Full event requires session ID") {
        rejected { standbyEvent.copy(operatingMode = OperatingMode.FULL_REPAIR_SESSION, belongsToRepairSession = true) }
    }
    checkCase("Full event accepts correct membership") {
        check(standbyEvent.copy(operatingMode = OperatingMode.FULL_REPAIR_SESSION,
            sessionId = "session-1", belongsToRepairSession = true).sessionId == "session-1")
    }
    checkCase("Inactive mode cannot create persisted event") {
        rejected { standbyEvent.copy(operatingMode = OperatingMode.INACTIVE) }
    }

    val goodHash = "a".repeat(64)
    val badHashItem = FileScanItem(
        id = "item-1", scanRunId = "scan-1", sessionId = "session-1", targetId = "target-1",
        displayName = "photo.jpg", documentUri = "content://provider/photo", mimeType = "image/jpeg",
        sizeBytes = 10, createdAtEpochMillis = null, modifiedAtEpochMillis = 90,
        sha256 = goodHash, hashStatus = FileHashStatus.SUCCESS, accessStatus = FileAccessStatus.READABLE,
        scannedAtEpochMillis = 150, classification = EvidenceClassification.OBSERVED
    )
    checkCase("Lowercase SHA-256 accepted") { check(Sha256Hex.isValid(badHashItem.sha256!!)) }
    checkCase("Uppercase/non-hex/short SHA-256 rejected") {
        rejected { badHashItem.copy(sha256 = "A".repeat(64)) }
        rejected { badHashItem.copy(sha256 = "z".repeat(64)) }
        rejected { badHashItem.copy(sha256 = "1234") }
    }
    checkCase("Hash failure cannot retain a digest") {
        rejected { badHashItem.copy(hashStatus = FileHashStatus.READ_ERROR) }
    }
    checkCase("Standby file inventory is rejected") {
        rejected { badHashItem.copy(operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY, belongsToRepairSession = false) }
    }

    val targetCompleteDespiteHashFailure = TargetScanOutcome(
        targetId = "target-1", status = TargetScanStatus.COMPLETE,
        enumeratedCount = 1, hashedCount = 0
    )
    val unreadableItem = badHashItem.copy(
        sha256 = null, hashStatus = FileHashStatus.PERMISSION_DENIED,
        accessStatus = FileAccessStatus.PERMISSION_DENIED,
        classification = EvidenceClassification.UNAVAILABLE
    )
    val completeRunWithHashFailure = ScanRun(
        id = "scan-1", sessionId = "session-1", type = ScanType.BASELINE,
        status = ScanStatus.COMPLETED, requestedAtEpochMillis = 100,
        startedAtEpochMillis = 110, endedAtEpochMillis = 160,
        targetIds = listOf("target-1"), targetOutcomes = listOf(targetCompleteDespiteHashFailure),
        itemCount = 1, hashedCount = 0
    )
    checkCase("Full enumeration remains COMPLETE despite an individual hash failure") {
        check(completeRunWithHashFailure.isCompleteSelectedScope)
        check(FileScanResult(completeRunWithHashFailure, listOf(unreadableItem)).items.size == 1)
    }
    checkCase("Partial scan requires explicit outcome for every target") {
        rejected {
            ScanRun("scan-partial", "session-1", ScanType.FINAL, ScanStatus.PARTIAL,
                100, 110, 160, listOf("target-1", "target-2"),
                listOf(TargetScanOutcome("target-1", TargetScanStatus.COMPLETE, 0, 0)),
                0, 0, "Target 2 did not complete")
        }
    }
    checkCase("PARTIAL outcome is explicit and accepted") {
        val partial = ScanRun("scan-partial", "session-1", ScanType.FINAL, ScanStatus.PARTIAL,
            100, 110, 160, listOf("target-1", "target-2"),
            listOf(
                TargetScanOutcome("target-1", TargetScanStatus.COMPLETE, 0, 0),
                TargetScanOutcome("target-2", TargetScanStatus.UNAVAILABLE, 0, 0, "Provider unavailable")
            ), 0, 0, "At least one target was unavailable")
        check(!partial.isCompleteSelectedScope)
    }
    checkCase("Scan counts cannot contradict target outcomes") {
        rejected {
            completeRunWithHashFailure.copy(itemCount = 2)
        }
    }

    checkCase("File-change difference is inferred, not observed action attribution") {
        val finding = FileChangeFinding("change-1", "session-1", FileChangeType.ADDED,
            "baseline", "final", emptyList(), listOf("item-1"), EvidenceClassification.INFERRED,
            "Item exists in final selected-scope inventory", 200)
        check(finding.classification == EvidenceClassification.INFERRED)
        rejected { finding.copy(classification = EvidenceClassification.OBSERVED) }
    }
    checkCase("Unavailable file findings use UNAVAILABLE classification") {
        val unavailable = FileChangeFinding("change-2", "session-1", FileChangeType.UNAVAILABLE,
            "baseline", "final", emptyList(), emptyList(), EvidenceClassification.UNAVAILABLE,
            "Comparison could not be completed", 200)
        check(unavailable.type == FileChangeType.UNAVAILABLE)
    }

    fun gap(knowledge: GapIntervalKnowledge, start: Long?, end: Long?): MonitoringGap = MonitoringGap(
        id = "gap-${knowledge.name}", operatingMode = OperatingMode.FULL_REPAIR_SESSION,
        sessionId = "session-1", collector = CollectorType.USAGE,
        startedAtEpochMillis = start, endedAtEpochMillis = end, detectedAtEpochMillis = 300,
        reason = GapReason.REBOOT_DETECTED, source = EvidenceSource.MONITORING_SCHEDULER,
        recoveryState = GapRecoveryState.PENDING, intervalKnowledge = knowledge
    )
    checkCase("Exact gap interval requires and accepts both bounds") {
        check(gap(GapIntervalKnowledge.EXACT, 100, 200).intervalKnowledge == GapIntervalKnowledge.EXACT)
        rejected { gap(GapIntervalKnowledge.EXACT, 100, null) }
    }
    checkCase("Estimated gap interval is represented separately") {
        check(gap(GapIntervalKnowledge.ESTIMATED, 100, 200).intervalKnowledge == GapIntervalKnowledge.ESTIMATED)
    }
    checkCase("Open/unknown-end gap is represented") {
        check(gap(GapIntervalKnowledge.OPEN_OR_END_UNKNOWN, 100, null).endedAtEpochMillis == null)
    }
    checkCase("Unknown gap interval carries no invented bounds") {
        check(gap(GapIntervalKnowledge.UNKNOWN, null, null).startedAtEpochMillis == null)
        rejected { gap(GapIntervalKnowledge.UNKNOWN, 100, null) }
    }

    val usb = UsbConnectionObservation(
        id = "usb-1", sessionId = null, operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY,
        belongsToRepairSession = false, connectionState = UsbConnectionState.CONNECTION_SIGNAL,
        usbPowerPresent = true, configured = null, mtpEnabled = null, ptpEnabled = null,
        modeSource = UsbModeSource.PUBLIC_SIGNAL, source = EvidenceSource.USB_STATE_BROADCAST,
        eventAtEpochMillis = 350, collectedAtEpochMillis = 360,
        connectionCapability = CapabilityStatus.GRANTED, modeCapability = CapabilityStatus.UNAVAILABLE,
        classification = EvidenceClassification.OBSERVED
    )
    checkCase("Ordinary USB signal is accepted without host identity") { check(usb.connectionState == UsbConnectionState.CONNECTION_SIGNAL) }
    checkCase("Public USB signal cannot claim experimental MTP mode") {
        rejected { usb.copy(mtpEnabled = true) }
    }
    checkCase("Unavailable USB observation contains no state flags") {
        val unavailable = usb.copy(connectionState = UsbConnectionState.UNKNOWN, usbPowerPresent = null,
            modeSource = UsbModeSource.UNAVAILABLE, classification = EvidenceClassification.UNAVAILABLE)
        check(unavailable.mtpEnabled == null)
    }

    checkCase("Evidence record links to a correctly typed source record") {
        val evidence = EvidenceRecord("e-1", "session-1", 100, 120,
            EvidenceSource.USAGE_STATS_EVENTS, EvidenceType.APP_ACTIVITY,
            OperatingMode.FULL_REPAIR_SESSION, true, EvidenceClassification.OBSERVED,
            RecordReference(SourceRecordType.APP_ACTIVITY, "event-1"))
        check(evidence.sourceReference.id == "event-1")
    }
    checkCase("Evidence record rejects mismatched source reference type") {
        rejected {
            EvidenceRecord("e-2", "session-1", 100, 120,
                EvidenceSource.USAGE_STATS_EVENTS, EvidenceType.APP_ACTIVITY,
                OperatingMode.FULL_REPAIR_SESSION, true, EvidenceClassification.OBSERVED,
                RecordReference(SourceRecordType.FILE_ITEM, "item-1"))
        }
    }
    checkCase("Standby scope and session scope are distinct query types") {
        check((RecordScope.Standby as RecordScope) != (RecordScope.Session("session-1") as RecordScope))
        rejected { RecordScope.Session(" ") }
    }
    checkCase("Standby retention equals exactly three days") {
        check(RetentionPolicy.STANDBY_RETENTION_MILLIS == 259_200_000L)
        check(RetentionPolicy.standbyCutoffMillis(300_000_000L) == 40_800_000L)
    }
    checkCase("Completed session requires baseline, final scan and report references") {
        rejected {
            RepairSession("session-x", SessionStatus.COMPLETED, 10, 20, 30,
                MonitoringConfiguration(emptyList(), listOf(ScanTarget("t", ScanTargetType.SAF_FOLDER, "Docs", "content://tree")), null, false),
                baselineScanId = "base", finalScanRequestedAtEpochMillis = 25)
        }
    }
    checkCase("Completed session accepts complete lifecycle references") {
        val session = RepairSession("session-y", SessionStatus.COMPLETED, 10, 20, 30,
            MonitoringConfiguration(emptyList(), listOf(ScanTarget("t", ScanTargetType.SAF_FOLDER, "Docs", "content://tree")), null, false),
            baselineScanId = "base", finalScanId = "final", reportId = "report", finalScanRequestedAtEpochMillis = 25)
        check(session.status == SessionStatus.COMPLETED)
    }
    checkCase("Standby preference is not duplicated inside operating mode state") {
        val state = OperatingModeState(OperatingMode.LIGHTWEIGHT_STANDBY, null, 400)
        check(state.mode == OperatingMode.LIGHTWEIGHT_STANDBY)
    }

    println("$checks validation checks passed")
}
