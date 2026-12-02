package com.alpha.repairaudit.reporting

import com.alpha.repairaudit.core.model.AppActivityEvent
import com.alpha.repairaudit.core.model.AppActivityType
import com.alpha.repairaudit.core.model.CapabilityId
import com.alpha.repairaudit.core.model.CapabilityResult
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.CollectorType
import com.alpha.repairaudit.core.model.DeviceObservation
import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.EvidenceRecord
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.model.EvidenceType
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanItem
import com.alpha.repairaudit.core.model.FileScanResult
import com.alpha.repairaudit.core.model.GapIntervalKnowledge
import com.alpha.repairaudit.core.model.GapReason
import com.alpha.repairaudit.core.model.GapRecoveryState
import com.alpha.repairaudit.core.model.MonitoringConfiguration
import com.alpha.repairaudit.core.model.MonitoringGap
import com.alpha.repairaudit.core.model.MonitoringHealth
import com.alpha.repairaudit.core.model.MonitoringStatus
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.PermissionSnapshot
import com.alpha.repairaudit.core.model.RecordReference
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.ReportCoverage
import com.alpha.repairaudit.core.model.ReportExportFormat
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.SourceRecordType
import com.alpha.repairaudit.core.model.TargetScanOutcome
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.core.model.UsbConnectionObservation
import com.alpha.repairaudit.core.model.UsbConnectionState
import com.alpha.repairaudit.core.model.UsbModeSource
import com.alpha.repairaudit.core.model.VerificationStatus
import com.alpha.repairaudit.core.model.WatchedApp
import com.alpha.repairaudit.fake.FakeAppActivityRepository
import com.alpha.repairaudit.fake.FakeEvidenceRepository
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeReportDataProvider
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.fake.FakeUsbObservationRepository
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.ui.timeline.ActivityTimelineViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets

class AuditReportAssemblerAndExporterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private var now = RepairAuditFixtures.REFERENCE_TIME
    private lateinit var store: FakeStore
    private lateinit var sessions: FakeSessionRepository
    private lateinit var inventory: FakeFileInventoryRepository
    private lateinit var apps: FakeAppActivityRepository
    private lateinit var usb: FakeUsbObservationRepository
    private lateinit var evidence: FakeEvidenceRepository
    private lateinit var reportProvider: FakeReportDataProvider

    private val safTarget = ScanTarget("saf-docs", ScanTargetType.SAF_FOLDER, "Documents", "content://tree/docs")

    @Before
    fun setUp() {
        store = FakeStore()
        sessions = FakeSessionRepository(store)
        inventory = FakeFileInventoryRepository(store)
        apps = FakeAppActivityRepository(store)
        usb = FakeUsbObservationRepository(store)
        evidence = FakeEvidenceRepository(store)
        reportProvider = FakeReportDataProvider(
            store = store,
            appRepo = apps,
            inventoryRepo = inventory,
            evidenceRepo = evidence,
            usbRepo = usb,
            sessionRepo = sessions
        )
    }

    @Test
    fun generateAndExportJsonAndPdf_verifiesTimestampsIdsFindingsCoverageAndSha256() = runBlocking {
        val sessionId = "s-rep-full"
        val baselineId = "base-$sessionId"
        val finalId = "final-$sessionId"
        val reportId = "rep-$sessionId"
        val createdAt = now
        val startedAt = now + 10_000L
        val finalRequestedAt = now + 120_000L
        val endedAt = now + 130_000L

        val config = MonitoringConfiguration(
            watchedApps = listOf(WatchedApp("com.example.wallet", "Crypto Wallet")),
            scanTargets = listOf(safTarget),
            periodicScanIntervalMinutes = 15L,
            standbyEnabledBeforeSession = true
        )
        val prep = RepairSession(
            id = sessionId,
            status = SessionStatus.PREPARING,
            createdAtEpochMillis = createdAt,
            startedAtEpochMillis = null,
            endedAtEpochMillis = null,
            configuration = config
        )
        sessions.createSession(prep)

        val device = DeviceObservation(
            id = "dev-$sessionId",
            sessionId = sessionId,
            manufacturer = "Acme",
            model = "AuditPhone X",
            androidVersion = "14",
            apiLevel = 34,
            appVersion = "1.0.0",
            observedAtEpochMillis = startedAt
        )
        sessions.saveDeviceObservation(device)

        val snapshot = PermissionSnapshot(
            id = "perm-$sessionId",
            sessionId = sessionId,
            capturedAtEpochMillis = startedAt,
            results = listOf(
                CapabilityResult(CapabilityId.USAGE_ACCESS, CapabilityStatus.GRANTED, startedAt),
                CapabilityResult(CapabilityId.SAF_FOLDER_ACCESS, CapabilityStatus.GRANTED, startedAt, targetId = safTarget.id),
                CapabilityResult(CapabilityId.EXPERIMENTAL_USB_MODE, CapabilityStatus.UNAVAILABLE, startedAt)
            )
        )
        sessions.savePermissionSnapshot(snapshot)

        val baseKeep = FileScanItem(
            id = "b-keep",
            scanRunId = baselineId,
            sessionId = sessionId,
            targetId = safTarget.id,
            displayName = "unchanged.txt",
            documentUri = "content://docs/unchanged.txt",
            mimeType = "text/plain",
            sizeBytes = 100L,
            createdAtEpochMillis = null,
            modifiedAtEpochMillis = createdAt,
            sha256 = "1".repeat(64),
            hashStatus = FileHashStatus.SUCCESS,
            accessStatus = FileAccessStatus.READABLE,
            scannedAtEpochMillis = startedAt + 500L,
            classification = EvidenceClassification.OBSERVED
        )
        val baseRemoved = baseKeep.copy(
            id = "b-rem",
            displayName = "deleted_by_tech.pdf",
            documentUri = "content://docs/deleted_by_tech.pdf",
            sha256 = "2".repeat(64)
        )
        val baseMod = baseKeep.copy(
            id = "b-mod",
            displayName = "report.docx",
            documentUri = "content://docs/report.docx",
            sha256 = "3".repeat(64)
        )
        val baseRenamed = baseKeep.copy(
            id = "b-ren",
            displayName = "old_name.jpg",
            documentUri = "content://docs/old_name.jpg",
            providerItemId = "document-77",
            relativePath = "Pictures/Old/",
            location = "Pictures/Old/old_name.jpg",
            sha256 = "4".repeat(64)
        )
        val baseUnavail = baseKeep.copy(
            id = "b-unavail",
            displayName = "cloud_offline.zip",
            documentUri = "content://docs/cloud_offline.zip",
            sha256 = null,
            hashStatus = FileHashStatus.CLOUD_ITEM_OFFLINE,
            accessStatus = FileAccessStatus.CLOUD_ITEM_OFFLINE,
            classification = EvidenceClassification.UNAVAILABLE
        )
        inventory.saveScanResult(
            FileScanResult(
                run = ScanRun(
                    id = baselineId,
                    sessionId = sessionId,
                    type = ScanType.BASELINE,
                    status = ScanStatus.COMPLETED,
                    requestedAtEpochMillis = startedAt,
                    startedAtEpochMillis = startedAt + 100L,
                    endedAtEpochMillis = startedAt + 2_000L,
                    targetIds = listOf(safTarget.id),
                    targetOutcomes = listOf(TargetScanOutcome(safTarget.id, TargetScanStatus.COMPLETE, 5, 4)),
                    itemCount = 5,
                    hashedCount = 4
                ),
                items = listOf(baseKeep, baseRemoved, baseMod, baseRenamed, baseUnavail)
            )
        )

        val finalKeep = baseKeep.copy(id = "f-keep", scanRunId = finalId, scannedAtEpochMillis = endedAt - 1_000L)
        val finalMod = baseMod.copy(
            id = "f-mod",
            scanRunId = finalId,
            sha256 = "5".repeat(64),
            modifiedAtEpochMillis = startedAt + 40_000L,
            scannedAtEpochMillis = endedAt - 1_000L
        )
        val finalRenamed = baseRenamed.copy(
            id = "f-ren",
            scanRunId = finalId,
            displayName = "renamed_photo.jpg",
            documentUri = "content://docs/renamed_photo.jpg",
            relativePath = "Pictures/New/",
            location = "Pictures/New/renamed_photo.jpg",
            scannedAtEpochMillis = endedAt - 1_000L
        )
        val finalAdded = baseKeep.copy(
            id = "f-add",
            scanRunId = finalId,
            displayName = "résumé_فائل.apk",
            documentUri = "content://docs/résumé_فائل.apk",
            mimeType = "application/vnd.android.package-archive",
            sha256 = "6".repeat(64),
            modifiedAtEpochMillis = startedAt + 50_000L,
            scannedAtEpochMillis = endedAt - 1_000L
        )
        val finalUnavail = baseKeep.copy(
            id = "f-unavail",
            scanRunId = finalId,
            displayName = "cloud_offline.zip",
            documentUri = "content://docs/cloud_offline.zip",
            sha256 = null,
            hashStatus = FileHashStatus.CLOUD_ITEM_OFFLINE,
            accessStatus = FileAccessStatus.CLOUD_ITEM_OFFLINE,
            scannedAtEpochMillis = endedAt - 1_000L,
            classification = EvidenceClassification.UNAVAILABLE
        )
        inventory.saveScanResult(
            FileScanResult(
                run = ScanRun(
                    id = finalId,
                    sessionId = sessionId,
                    type = ScanType.FINAL,
                    status = ScanStatus.COMPLETED,
                    requestedAtEpochMillis = finalRequestedAt,
                    startedAtEpochMillis = finalRequestedAt + 200L,
                    endedAtEpochMillis = endedAt - 500L,
                    targetIds = listOf(safTarget.id),
                    targetOutcomes = listOf(TargetScanOutcome(safTarget.id, TargetScanStatus.COMPLETE, 5, 4)),
                    itemCount = 5,
                    hashedCount = 4
                ),
                items = listOf(finalKeep, finalMod, finalRenamed, finalAdded, finalUnavail)
            )
        )

        val ready = sessions.getSession(sessionId)!!.copy(
            status = SessionStatus.READY,
            startedAtEpochMillis = startedAt,
            baselineScanId = baselineId
        )
        assertTrue(sessions.updateSession(sessionId, SessionStatus.PREPARING, ready))
        val active = ready.copy(status = SessionStatus.ACTIVE)
        assertTrue(sessions.updateSession(sessionId, SessionStatus.READY, active))
        val awaiting = active.copy(
            status = SessionStatus.AWAITING_FINAL_SCAN,
            finalScanRequestedAtEpochMillis = finalRequestedAt
        )
        assertTrue(sessions.updateSession(sessionId, SessionStatus.ACTIVE, awaiting))

        // App activity inside session + a standby event that MUST NEVER appear in report
        val appEv1 = AppActivityEvent(
            id = "ev-wallet",
            packageName = "com.example.wallet",
            appLabelSnapshot = null,
            eventType = AppActivityType.FOREGROUND,
            platformEventType = ActivityTimelineViewModel.PLATFORM_EVENT_ACTIVITY_RESUMED,
            eventAtEpochMillis = startedAt + 20_000L,
            collectedAtEpochMillis = startedAt + 21_000L,
            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
            sessionId = sessionId,
            belongsToRepairSession = true,
            wasWatched = true
        )
        val appEvScreen = AppActivityEvent(
            id = "ev-screen",
            packageName = "android",
            appLabelSnapshot = null,
            eventType = AppActivityType.OTHER,
            platformEventType = ActivityTimelineViewModel.PLATFORM_EVENT_KEYGUARD_HIDDEN,
            eventAtEpochMillis = startedAt + 15_000L,
            collectedAtEpochMillis = startedAt + 16_000L,
            operatingMode = OperatingMode.FULL_REPAIR_SESSION,
            sessionId = sessionId,
            belongsToRepairSession = true,
            wasWatched = false
        )
        val standbyLeaker = AppActivityEvent(
            id = "ev-standby-leaker",
            packageName = "com.standby.only",
            appLabelSnapshot = "Standby App",
            eventType = AppActivityType.FOREGROUND,
            platformEventType = null,
            eventAtEpochMillis = startedAt - 5_000L,
            collectedAtEpochMillis = startedAt - 4_000L,
            operatingMode = OperatingMode.LIGHTWEIGHT_STANDBY,
            sessionId = null,
            belongsToRepairSession = false
        )
        apps.saveEvents(listOf(appEv1, appEvScreen, standbyLeaker))

        // Health & Gap
        evidence.saveMonitoringHealth(
            MonitoringHealth(
                id = "mh-usage",
                operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                sessionId = sessionId,
                collector = CollectorType.USAGE,
                status = MonitoringStatus.RUNNING,
                checkedAtEpochMillis = startedAt + 30_000L,
                lastSuccessfulCollectionAtEpochMillis = startedAt + 30_000L
            )
        )
        evidence.saveMonitoringHealth(
            MonitoringHealth(
                id = "mh-usb",
                operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                sessionId = sessionId,
                collector = CollectorType.USB,
                status = MonitoringStatus.INTERRUPTED,
                checkedAtEpochMillis = startedAt + 35_000L,
                lastSuccessfulCollectionAtEpochMillis = startedAt + 5_000L,
                details = "USB receiver briefly interrupted"
            )
        )
        evidence.saveMonitoringGap(
            MonitoringGap(
                id = "gap-usb-1",
                operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                sessionId = sessionId,
                collector = CollectorType.USB,
                startedAtEpochMillis = startedAt + 35_000L,
                endedAtEpochMillis = startedAt + 45_000L,
                detectedAtEpochMillis = startedAt + 45_000L,
                reason = GapReason.SYSTEM_RESTRICTION,
                source = EvidenceSource.MONITORING_SCHEDULER,
                recoveryState = GapRecoveryState.RECOVERED,
                intervalKnowledge = GapIntervalKnowledge.EXACT
            )
        )
        usb.saveObservations(
            listOf(
                UsbConnectionObservation(
                    id = "usb-obs-1",
                    sessionId = sessionId,
                    operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                    belongsToRepairSession = true,
                    connectionState = UsbConnectionState.CONNECTION_SIGNAL,
                    usbPowerPresent = true,
                    configured = null,
                    mtpEnabled = null,
                    ptpEnabled = null,
                    modeSource = UsbModeSource.PUBLIC_SIGNAL,
                    source = EvidenceSource.USB_STATE_BROADCAST,
                    eventAtEpochMillis = startedAt + 55_000L,
                    collectedAtEpochMillis = startedAt + 55_500L,
                    connectionCapability = CapabilityStatus.GRANTED,
                    modeCapability = CapabilityStatus.UNAVAILABLE,
                    classification = EvidenceClassification.OBSERVED
                )
            )
        )
        evidence.saveEvidence(
            listOf(
                EvidenceRecord(
                    id = "ev-rec-1",
                    sessionId = sessionId,
                    eventAtEpochMillis = appEv1.eventAtEpochMillis,
                    collectedAtEpochMillis = appEv1.collectedAtEpochMillis,
                    source = EvidenceSource.USAGE_STATS_EVENTS,
                    type = EvidenceType.APP_ACTIVITY,
                    operatingMode = OperatingMode.FULL_REPAIR_SESSION,
                    belongsToRepairSession = true,
                    classification = EvidenceClassification.OBSERVED,
                    sourceReference = RecordReference(SourceRecordType.APP_ACTIVITY, appEv1.id)
                )
            )
        )

        var tick = endedAt + 5_000L
        val assembler = AuditReportAssembler(
            fileInventoryRepository = inventory,
            clock = { tick },
            idGenerator = { reportId }
        )
        val preData = reportProvider.getReportData(sessionId)!!
        val preDoc = assembler.assemble(preData)
        val summary = assembler.buildSummaryForPersistence(preData, preDoc)
        reportProvider.saveReportSummary(summary)
        sessions.completeSession(sessionId, finalId, summary.id, endedAt)

        val exporter = LocalReportExporter(
            reportDataProvider = reportProvider,
            sessionRepository = sessions,
            fileInventoryRepository = inventory,
            assembler = assembler,
            ioDispatcher = Dispatchers.Unconfined,
            clock = { tick++ }
        )

        val doc = exporter.getReport(sessionId)
        assertNotNull(doc)
        doc!!

        // Verify Report Overview (B9.2)
        assertEquals(sessionId, doc.overview.sessionId)
        assertEquals(startedAt, doc.overview.startedAtEpochMillis)
        assertEquals(endedAt, doc.overview.endedAtEpochMillis)
        assertEquals(endedAt - startedAt, doc.overview.durationMillis)
        assertEquals("Acme", doc.overview.deviceManufacturer)
        assertEquals("AuditPhone X", doc.overview.deviceModel)
        assertEquals(ReportCoverage.COMPLETE_SELECTED_SCOPE, doc.overview.fileScopeCoverage)
        assertFalse(doc.overview.hasPartialBaselineWarning)

        // Verify App Activity (B9.3) excludes standby leaker and maps watched label + screen/keyguard
        assertEquals(2, doc.appActivity.totalEvents)
        assertFalse(doc.appActivity.events.any { it.id == "ev-standby-leaker" })
        assertTrue(doc.appActivity.events.any { it.appLabel == "Crypto Wallet" && it.eventAtEpochMillis == startedAt + 20_000L })
        assertEquals(1, doc.appActivity.screenKeyguardEventCount)

        // Verify File Integrity (B9.4)
        assertTrue(doc.fileIntegrity.isFinalComparison)
        assertEquals(listOf("résumé_فائل.apk"), doc.fileIntegrity.addedFiles.map { it.displayName })
        assertEquals(listOf("deleted_by_tech.pdf"), doc.fileIntegrity.removedFiles.map { it.displayName })
        assertEquals(listOf("report.docx"), doc.fileIntegrity.modifiedFiles.map { it.displayName })
        assertEquals(listOf("renamed_photo.jpg"), doc.fileIntegrity.likelyRenamedOrMovedFiles.map { it.displayName })
        assertEquals("Pictures/New/renamed_photo.jpg", doc.fileIntegrity.likelyRenamedOrMovedFiles.single().location)
        assertEquals("Pictures/Old/old_name.jpg", doc.fileIntegrity.likelyRenamedOrMovedFiles.single().secondaryLocation)
        assertEquals(listOf("cloud_offline.zip"), doc.fileIntegrity.unavailableFiles.map { it.displayName })
        assertTrue(doc.fileIntegrity.addedFiles.all { it.classification == EvidenceClassification.INFERRED })
        assertTrue(doc.fileIntegrity.unavailableFiles.all { it.classification == EvidenceClassification.UNAVAILABLE })

        // Verify Monitoring Coverage & Limitations (B9.5 & B9.6)
        assertEquals(1, doc.monitoringCoverage.gaps.size)
        assertEquals(3, doc.monitoringCoverage.permissions.size)
        assertTrue(doc.limitations.usbAndMtpLimitations.any { it.contains("USB/MTP", ignoreCase = true) })
        assertTrue(doc.limitations.monitoringGapNotes.any { it.contains("Phone paused checks") })

        // Export JSON locally (B9.7 & B9.8)
        val exportRoot = tempFolder.newFolder("local_exports")
        val jsonResult = exporter.exportToLocalAppStorage(sessionId, ReportExportFormat.JSON, exportRoot)
        assertTrue(jsonResult is LocalExportResult.Success)
        val jsonSuccess = jsonResult as LocalExportResult.Success
        val jsonFile = File(jsonSuccess.destinationDescription)
        assertTrue(jsonFile.exists())
        val jsonBytes = jsonFile.readBytes()
        assertEquals(LocalReportExporter.sha256Hex(jsonBytes), jsonSuccess.metadata.sha256)
        assertEquals(VerificationStatus.VERIFIED, jsonSuccess.metadata.verificationStatus)

        val parsedJson = parseJsonObject(String(jsonBytes, StandardCharsets.UTF_8))
        assertEquals(AuditReportSerializer.EXPORT_POLICY_LOCAL_ONLY, parsedJson["exportPolicy"] as String)
        val parsedOverview = parsedJson["overview"] as Map<*, *>
        assertEquals(sessionId, parsedOverview["sessionId"] as String)
        assertEquals(startedAt, (parsedOverview["startedAtEpochMillis"] as Number).toLong())
        assertEquals(endedAt, (parsedOverview["endedAtEpochMillis"] as Number).toLong())
        assertEquals(endedAt - startedAt, (parsedOverview["durationMillis"] as Number).toLong())
        val parsedClassifications = parsedJson["evidenceClassifications"] as Map<*, *>
        assertTrue((parsedClassifications["INFERRED"] as Number).toInt() >= 4)
        val parsedFileIntegrity = parsedJson["fileIntegrity"] as Map<*, *>
        assertEquals(1, (parsedFileIntegrity["addedFiles"] as List<*>).size)
        val parsedCoverage = parsedJson["monitoringCoverage"] as Map<*, *>
        assertEquals(1, (parsedCoverage["gaps"] as List<*>).size)

        // Export PDF locally (B9.7 & B9.8)
        val pdfResult = exporter.exportToLocalAppStorage(sessionId, ReportExportFormat.PDF, exportRoot)
        assertTrue(pdfResult is LocalExportResult.Success)
        val pdfSuccess = pdfResult as LocalExportResult.Success
        val pdfFile = File(pdfSuccess.destinationDescription)
        assertTrue(pdfFile.exists())
        val pdfBytes = pdfFile.readBytes()
        val pdfText = String(pdfBytes, StandardCharsets.US_ASCII)
        assertTrue(pdfText.startsWith("%PDF-1.4"))
        assertTrue(pdfText.contains("xref"))
        assertTrue(pdfText.contains("%%EOF"))
        assertFalse(pdfText.contains(sessionId))
        assertFalse(pdfText.contains("PDF UNICODE REPRESENTATION"))
        assertFalse(pdfText.contains("\\u00E9"))
        assertTrue(pdfText.contains("Open the report"))
        assertTrue(pdfText.contains("original names"))
        assertTrue(AuditReportSerializer.toPlainTextReport(doc, pdfSuccess.metadata.exportedAtEpochMillis).contains("résumé_فائل.apk"))
        assertFalse(pdfText.contains("INFERRED"))
        assertTrue(pdfText.contains("WHAT MAY BE MISSING"))
        assertEquals(LocalReportExporter.sha256Hex(pdfBytes), pdfSuccess.metadata.sha256)

        val storedExports = reportProvider.getExportMetadata(sessionId)
        assertEquals(2, storedExports.size)
        assertEquals(setOf(ReportExportFormat.JSON, ReportExportFormat.PDF), storedExports.map { it.format }.toSet())
    }

    @Test
    fun exports_verificationDistinguishesTruncatedAlteredUnreadableAndNotPerformed() = runBlocking {
        val sessionId = "s-export-verification"
        val prep = RepairAuditFixtures.session(SessionStatus.PREPARING, sessionId)
        sessions.createSession(prep)

        val exporter = LocalReportExporter(
            reportDataProvider = reportProvider,
            sessionRepository = sessions,
            fileInventoryRepository = inventory,
            assembler = AuditReportAssembler(fileInventoryRepository = inventory, clock = { now }),
            ioDispatcher = Dispatchers.Unconfined,
            clock = { now }
        )

        val destinationOutput = ByteArrayOutputStream()
        val alteredResult = exporter.exportToDestinationStream(
            sessionId = sessionId,
            format = ReportExportFormat.JSON,
            destinationUri = "content://export/altered.json",
            openOutputStream = { destinationOutput },
            openInputStream = {
                val bytes = destinationOutput.toByteArray()
                val altered = bytes.copyOf().apply {
                    if (isNotEmpty()) this[lastIndex] = 'X'.code.toByte()
                }
                ByteArrayInputStream(altered)
            }
        ) as LocalExportResult.Success
        assertEquals(VerificationStatus.FAILED, alteredResult.metadata.verificationStatus)
        assertEquals(null, alteredResult.metadata.verifiedAtEpochMillis)

        val truncatedOutput = ByteArrayOutputStream()
        val truncatedResult = exporter.exportToDestinationStream(
            sessionId = sessionId,
            format = ReportExportFormat.JSON,
            destinationUri = "content://export/truncated.json",
            openOutputStream = { truncatedOutput },
            openInputStream = {
                val bytes = truncatedOutput.toByteArray()
                ByteArrayInputStream(bytes.copyOf((bytes.size / 2).coerceAtLeast(0)))
            }
        ) as LocalExportResult.Success
        assertEquals(VerificationStatus.FAILED, truncatedResult.metadata.verificationStatus)

        val unreadableResult = exporter.exportToDestinationStream(
            sessionId = sessionId,
            format = ReportExportFormat.PDF,
            destinationUri = "content://export/unreadable.pdf",
            openOutputStream = { ByteArrayOutputStream() },
            openInputStream = { throw IOException("Destination cannot be reopened") }
        ) as LocalExportResult.Success
        assertEquals(VerificationStatus.UNAVAILABLE, unreadableResult.metadata.verificationStatus)

        val notPerformedResult = exporter.exportToDestinationStream(
            sessionId = sessionId,
            format = ReportExportFormat.JSON,
            destinationUri = "content://export/no-read.json",
            openOutputStream = { ByteArrayOutputStream() }
        ) as LocalExportResult.Success
        assertEquals(VerificationStatus.NOT_PERFORMED, notPerformedResult.metadata.verificationStatus)

        val alteredLocalExporter = LocalReportExporter(
            reportDataProvider = reportProvider,
            sessionRepository = sessions,
            fileInventoryRepository = inventory,
            assembler = AuditReportAssembler(fileInventoryRepository = inventory, clock = { now }),
            ioDispatcher = Dispatchers.Unconfined,
            clock = { now },
            fileBytesReader = { file -> file.readBytes().copyOf(file.length().toInt().coerceAtLeast(0)).also { bytes ->
                if (bytes.isNotEmpty()) bytes[bytes.lastIndex] = 'X'.code.toByte()
            } }
        )
        val alteredLocal = alteredLocalExporter.exportToLocalAppStorage(
            sessionId,
            ReportExportFormat.JSON,
            tempFolder.newFolder("altered-local")
        ) as LocalExportResult.Success
        assertEquals(VerificationStatus.FAILED, alteredLocal.metadata.verificationStatus)

        val unreadableLocalExporter = LocalReportExporter(
            reportDataProvider = reportProvider,
            sessionRepository = sessions,
            fileInventoryRepository = inventory,
            assembler = AuditReportAssembler(fileInventoryRepository = inventory, clock = { now }),
            ioDispatcher = Dispatchers.Unconfined,
            clock = { now },
            fileBytesReader = { throw IOException("Unreadable local destination") }
        )
        val unreadableLocal = unreadableLocalExporter.exportToLocalAppStorage(
            sessionId,
            ReportExportFormat.JSON,
            tempFolder.newFolder("unreadable-local")
        ) as LocalExportResult.Success
        assertEquals(VerificationStatus.UNAVAILABLE, unreadableLocal.metadata.verificationStatus)
    }

    @Test
    fun partialBaselineAndMissingFinalScan_producesPartialBaselineWarningInReportAndExports() = runBlocking {
        val sessionId = "s-partial-base"
        val baselineId = "base-$sessionId"
        val prep = RepairAuditFixtures.session(SessionStatus.PREPARING, sessionId).let {
            it.copy(configuration = it.configuration.copy(scanTargets = listOf(safTarget)))
        }
        sessions.createSession(prep)

        inventory.saveScanResult(
            FileScanResult(
                run = ScanRun(
                    id = baselineId,
                    sessionId = sessionId,
                    type = ScanType.BASELINE,
                    status = ScanStatus.PARTIAL,
                    requestedAtEpochMillis = now,
                    startedAtEpochMillis = now + 50,
                    endedAtEpochMillis = now + 500,
                    targetIds = listOf(safTarget.id),
                    targetOutcomes = listOf(
                        TargetScanOutcome(
                            targetId = safTarget.id,
                            status = TargetScanStatus.PARTIAL,
                            enumeratedCount = 1,
                            hashedCount = 0,
                            details = "1 item permission denied"
                        )
                    ),
                    itemCount = 1,
                    hashedCount = 0,
                    details = "Partial enumeration due to provider restriction"
                ),
                items = listOf(
                    FileScanItem(
                        id = "p-item-1",
                        scanRunId = baselineId,
                        sessionId = sessionId,
                        targetId = safTarget.id,
                        displayName = "locked.pdf",
                        documentUri = "content://docs/locked.pdf",
                        mimeType = "application/pdf",
                        sizeBytes = 512L,
                        createdAtEpochMillis = null,
                        modifiedAtEpochMillis = now,
                        sha256 = null,
                        hashStatus = FileHashStatus.PERMISSION_DENIED,
                        accessStatus = FileAccessStatus.PERMISSION_DENIED,
                        scannedAtEpochMillis = now + 200,
                        classification = EvidenceClassification.UNAVAILABLE
                    )
                )
            )
        )
        // Session remains in PREPARING because FakeSessionRepository forbids promoting a partial baseline.

        val exporter = LocalReportExporter(
            reportDataProvider = reportProvider,
            sessionRepository = sessions,
            fileInventoryRepository = inventory,
            assembler = AuditReportAssembler(fileInventoryRepository = inventory, clock = { now + 1_000L }),
            ioDispatcher = Dispatchers.Unconfined,
            clock = { now + 1_000L }
        )

        val doc = exporter.getReport(sessionId)!!
        assertEquals(ReportCoverage.PARTIAL, doc.overview.fileScopeCoverage)
        assertTrue(doc.overview.hasPartialBaselineWarning)
        assertTrue(doc.overview.partialBaselineWarning?.contains("Partial baseline", ignoreCase = true) == true)
        assertTrue(doc.limitations.inaccessibleFileScopes.any { it.contains("Partial baseline", ignoreCase = true) })
        assertEquals(1, doc.fileIntegrity.unavailableFiles.size)

        val jsonExport = exporter.exportToLocalAppStorage(
            sessionId = sessionId,
            format = ReportExportFormat.JSON,
            baseDirectory = tempFolder.newFolder("partial_exports")
        ) as LocalExportResult.Success

        val parsed = parseJsonObject(File(jsonExport.destinationDescription).readText())
        val ov = parsed["overview"] as Map<*, *>
        assertEquals(true, ov["hasPartialBaselineWarning"])
        assertEquals(ReportCoverage.PARTIAL.name, ov["fileScopeCoverage"] as String)
        assertTrue((ov["partialBaselineWarning"] as String).contains("Partial baseline", ignoreCase = true))
    }

    private fun parseJsonObject(json: String): Map<String, Any?> {
        var idx = 0
        fun skipWs() {
            while (idx < json.length && json[idx].isWhitespace()) idx++
        }
        fun parseString(): String {
            require(json[idx] == '"')
            idx++
            val sb = StringBuilder()
            while (idx < json.length) {
                val c = json[idx++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        val esc = json[idx++]
                        when (esc) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                sb.append(json.substring(idx, idx + 4).toInt(16).toChar())
                                idx += 4
                            }
                            else -> error("Bad escape: $esc")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            error("Unterminated string")
        }
        fun parseValue(): Any? {
            skipWs()
            return when (val c = json[idx]) {
                '{' -> {
                    idx++
                    val map = linkedMapOf<String, Any?>()
                    skipWs()
                    if (json[idx] == '}') {
                        idx++
                        return map
                    }
                    while (true) {
                        skipWs()
                        val key = parseString()
                        skipWs()
                        require(json[idx++] == ':')
                        map[key] = parseValue()
                        skipWs()
                        when (json[idx++]) {
                            ',' -> continue
                            '}' -> return map
                            else -> error("Expected , or }")
                        }
                    }
                }
                '[' -> {
                    idx++
                    val list = mutableListOf<Any?>()
                    skipWs()
                    if (json[idx] == ']') {
                        idx++
                        return list
                    }
                    while (true) {
                        list += parseValue()
                        skipWs()
                        when (json[idx++]) {
                            ',' -> continue
                            ']' -> return list
                            else -> error("Expected , or ]")
                        }
                    }
                }
                '"' -> parseString()
                't' -> {
                    require(json.startsWith("true", idx))
                    idx += 4
                    true
                }
                'f' -> {
                    require(json.startsWith("false", idx))
                    idx += 5
                    false
                }
                'n' -> {
                    require(json.startsWith("null", idx))
                    idx += 4
                    null
                }
                '-', in '0'..'9' -> {
                    val start = idx
                    while (idx < json.length && json[idx] in "-0123456789.eE+") idx++
                    val raw = json.substring(start, idx)
                    if ('.' in raw || 'e' in raw || 'E' in raw) raw.toDouble() else raw.toLong()
                }
                else -> error("Unexpected char '$c' at $idx")
            }
        }
        @Suppress("UNCHECKED_CAST")
        return parseValue() as Map<String, Any?>
    }
}
