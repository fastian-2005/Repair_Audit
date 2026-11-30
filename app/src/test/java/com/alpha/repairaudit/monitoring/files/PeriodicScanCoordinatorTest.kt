package com.alpha.repairaudit.monitoring.files

import android.Manifest
import android.net.TestUri
import android.os.Build
import com.alpha.repairaudit.core.model.EvidenceType
import com.alpha.repairaudit.core.model.FileChangeType
import com.alpha.repairaudit.core.model.FileScanRequest
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.fake.FakeEvidenceRepository
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeOperatingModeRepository
import com.alpha.repairaudit.fake.FakeSessionRepository
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.fixtures.RepairAuditFixtures
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreQueryResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream

class PeriodicScanCoordinatorTest {

    private var now = RepairAuditFixtures.REFERENCE_TIME
    private lateinit var store: FakeStore
    private lateinit var modes: FakeOperatingModeRepository
    private lateinit var sessions: FakeSessionRepository
    private lateinit var inventory: FakeFileInventoryRepository
    private lateinit var evidence: FakeEvidenceRepository

    private val safTree = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
    private val safTarget = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Documents", safTree)

    @Before
    fun setUp() {
        store = FakeStore()
        modes = FakeOperatingModeRepository(store)
        sessions = FakeSessionRepository(store)
        inventory = FakeFileInventoryRepository(store)
        evidence = FakeEvidenceRepository(store)
    }

    private fun buildExecutor(
        safFilesProvider: () -> List<EnumeratedFile>,
        bytesMap: MutableMap<String, ByteArray>
    ): LocalFileScanExecutor {
        val hasher = FileAccessAndHasher(
            openInputStream = { uri -> bytesMap[uri.toString()]?.let { ByteArrayInputStream(it) } },
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )
        val enumerator = DefaultSafFolderEnumerator(
            queryChildren = { _, parentDocId ->
                val list = safFilesProvider()
                if (list.any { it.documentId == parentDocId }) emptyList() else list
            },
            ioDispatcher = Dispatchers.Unconfined
        )
        val safManager = SafFolderManager(
            repository = inventory,
            takePersistablePermission = {},
            checkFolderAccess = { FolderAccessStatus.Accessible },
            resolveDisplayName = { "Documents" },
            enumerator = enumerator,
            fileHasher = hasher,
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )
        val mediaManager = MediaStoreAccessManager(
            checkPermission = { it == Manifest.permission.READ_MEDIA_IMAGES },
            queryCategory = { _, _ -> MediaStoreQueryResult(emptyList()) },
            fileHasher = hasher,
            parseUri = { TestUri(it) },
            sdkVersionProvider = { Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            ioDispatcher = Dispatchers.Unconfined
        )
        return LocalFileScanExecutor(
            safFolderManager = safManager,
            mediaStoreAccessManager = mediaManager,
            inventoryRepository = inventory,
            clock = { now++ }
        )
    }

    private suspend fun createPreparingSession(
        sessionId: String = "s-periodic-1"
    ): com.alpha.repairaudit.core.model.RepairSession {
        val preparing = RepairAuditFixtures.session(SessionStatus.PREPARING, sessionId).let {
            it.copy(configuration = it.configuration.copy(scanTargets = listOf(safTarget)))
        }
        sessions.createSession(preparing)
        modes.updateOperatingMode(
            expectedMode = OperatingMode.INACTIVE,
            expectedSessionId = null,
            newMode = OperatingMode.FULL_REPAIR_SESSION,
            newSessionId = sessionId,
            updatedAtEpochMillis = now
        )
        return preparing
    }

    private suspend fun promoteToActiveSession(
        preparing: com.alpha.repairaudit.core.model.RepairSession,
        baselineScanId: String
    ) {
        val ready = preparing.copy(
            status = SessionStatus.READY,
            startedAtEpochMillis = now,
            baselineScanId = baselineScanId
        )
        sessions.updateSession(preparing.id, SessionStatus.PREPARING, ready)
        sessions.updateSession(preparing.id, SessionStatus.READY, ready.copy(status = SessionStatus.ACTIVE))
    }

    @Test
    fun runPeriodicScan_skipsWhenNotInFullRepairSessionMode() = runBlocking {
        val coordinator = PeriodicScanCoordinator(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            inventoryRepository = inventory,
            scanExecutor = buildExecutor({ emptyList() }, mutableMapOf()),
            evidenceRepository = evidence,
            clock = { now++ }
        )

        val outcome = coordinator.runPeriodicScan("s-missing")
        assertTrue(outcome is PeriodicScanOutcome.Skipped)
    }

    @Test
    fun runPeriodicScan_skipsWhenSessionStillPreparing() = runBlocking {
        createPreparingSession(sessionId = "s-prep")

        val coordinator = PeriodicScanCoordinator(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            inventoryRepository = inventory,
            scanExecutor = buildExecutor({ emptyList() }, mutableMapOf()),
            evidenceRepository = evidence,
            clock = { now++ }
        )

        val outcome = coordinator.runPeriodicScan("s-prep")
        assertTrue(outcome is PeriodicScanOutcome.Skipped)
    }

    @Test
    fun runPeriodicScan_runsIncrementalScanSavesFindingsAndPersistsEvidence() = runBlocking {
        val sessionId = "s-active"
        val baselineId = "baseline-$sessionId"
        val preparing = createPreparingSession(sessionId = sessionId)

        val doc1Uri = "$safTree/document/doc1"
        val doc2Uri = "$safTree/document/doc2"
        val bytesMap = mutableMapOf(
            doc1Uri to "same-content".toByteArray(),
            doc2Uri to "new-file-content".toByteArray()
        )
        var currentFiles = listOf(
            EnumeratedFile(doc1Uri, "doc1", "doc1.txt", "text/plain", 12L, 1_000L, false, "doc1.txt")
        )
        val executor = buildExecutor({ currentFiles }, bytesMap)

        // Run baseline first, then promote session PREPARING -> READY -> ACTIVE
        val baselineResult = executor.execute(
            FileScanRequest(
                scanRunId = baselineId,
                sessionId = sessionId,
                type = ScanType.BASELINE,
                targets = listOf(safTarget),
                requestedAtEpochMillis = now++
            )
        )
        assertEquals(ScanStatus.COMPLETED, baselineResult.run.status)
        promoteToActiveSession(preparing, baselineId)

        // Add doc2 before periodic scan
        currentFiles = listOf(
            EnumeratedFile(doc1Uri, "doc1", "doc1.txt", "text/plain", 12L, 1_000L, false, "doc1.txt"),
            EnumeratedFile(doc2Uri, "doc2", "doc2.txt", "text/plain", 16L, 2_000L, false, "doc2.txt")
        )

        val coordinator = PeriodicScanCoordinator(
            operatingModeRepository = modes,
            sessionRepository = sessions,
            inventoryRepository = inventory,
            scanExecutor = executor,
            evidenceRepository = evidence,
            clock = { now++ },
            idGenerator = { "1" }
        )

        val outcome = coordinator.runPeriodicScan(sessionId)
        assertTrue(outcome is PeriodicScanOutcome.Executed)
        val executed = outcome as PeriodicScanOutcome.Executed

        assertEquals(ScanType.PERIODIC, executed.scanResult.run.type)
        assertEquals(ScanStatus.COMPLETED, executed.scanResult.run.status)
        val stats = requireNotNull(executed.incrementalStats)
        assertEquals(1, stats.reusedHashCount)
        assertEquals(1, stats.rehashedNewFileCount)

        val analysis = requireNotNull(executed.analysis)
        assertEquals(1, analysis.additions.size)
        assertEquals("doc2.txt", analysis.additions.single().item.displayName)

        // Findings saved in repository
        val savedFindings = inventory.getFindings(sessionId)
        assertTrue(savedFindings.any { it.type == FileChangeType.ADDED })

        // Evidence persisted
        assertNotNull(executed.evidenceRecordId)
        val ev = evidence.getEvidenceById(executed.evidenceRecordId!!)
        assertNotNull(ev)
        assertEquals(EvidenceType.FILE_SCAN, ev!!.type)
        assertEquals("1", ev.details["reusedHashCount"])
        assertEquals("1", ev.details["addedCount"])
    }
}
