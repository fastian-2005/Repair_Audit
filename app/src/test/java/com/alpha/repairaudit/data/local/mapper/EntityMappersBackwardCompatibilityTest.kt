package com.alpha.repairaudit.data.local.mapper

import android.content.Context
import androidx.room.Room
import com.alpha.repairaudit.core.model.MonitoringConfiguration
import com.alpha.repairaudit.core.model.RepairSession
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.core.model.ScanType
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.core.model.TargetAccessCoverage
import com.alpha.repairaudit.core.model.TargetScanOutcome
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.core.model.FileScanResult
import com.alpha.repairaudit.data.local.AppDatabase
import com.alpha.repairaudit.data.local.entity.FileScanItemEntity
import com.alpha.repairaudit.data.local.entity.ScanRunEntity
import com.alpha.repairaudit.data.local.repository.RoomFileInventoryRepository
import com.alpha.repairaudit.data.local.repository.RoomSessionRepository
import com.alpha.repairaudit.data.local.repository.RoomReportDataProvider
import com.alpha.repairaudit.reporting.AuditReportAssembler
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class EntityMappersBackwardCompatibilityTest {
    @Test
    fun oldFileItemPayload_withoutLocationFields_deserializesWithNulls() {
        val oldPayload = """
            {"id":"old-item","scan":"old-scan","session":"old-session","target":"target-images",
            "name":"old.jpg","uri":"content://media/external/images/media/1","mime":"image/jpeg",
            "size":100,"created":null,"modified":1700000000000,"hash":"${"a".repeat(64)}",
            "hashStatus":"SUCCESS","access":"READABLE","scanned":1700000100000,
            "mode":"FULL_REPAIR_SESSION","belongs":true,"classification":"OBSERVED",
            "details":null,"providerId":"1"}
        """.trimIndent()

        val entity = FileScanItemEntity(
            id = "old-item",
            scanRunId = "old-scan",
            sessionId = "old-session",
            targetId = "target-images",
            documentUri = "content://media/external/images/media/1",
            displayName = "old.jpg",
            sha256 = "a".repeat(64),
            hashStatus = "SUCCESS",
            accessStatus = "READABLE",
            scannedAt = 1_700_000_100_000L,
            payload = oldPayload
        )

        val decoded = with(EntityMappers) { entity.toModel() }
        assertNull(decoded.relativePath)
        assertNull(decoded.location)
        assertEquals("1", decoded.providerItemId)
    }

    @Test
    fun oldScanRunPayload_withoutAccessCoverage_deserializesSafelyWithoutUpgradingIncompleteRecords() {
        val legacyPartialPayload = """
            {
              "id":"scan-legacy-partial",
              "session":"sess-1",
              "type":"BASELINE",
              "status":"PARTIAL",
              "requested":1000,
              "started":1100,
              "ended":2000,
              "targets":["saf-1","target-images","target-video"],
              "outcomes":[
                {"target":"saf-1","status":"COMPLETE","enumerated":3,"hashed":3,"details":null},
                {"target":"target-images","status":"PARTIAL","enumerated":2,"hashed":2,"details":"Truncated"},
                {"target":"target-video","status":"UNAVAILABLE","enumerated":0,"hashed":0,"details":"Permission denied"}
              ],
              "items":5,
              "hashedCount":5,
              "details":"One target partial, one unavailable"
            }
        """.trimIndent()

        val legacyEntity = ScanRunEntity(
            id = "scan-legacy-partial",
            sessionId = "sess-1",
            type = "BASELINE",
            status = "PARTIAL",
            requestedAt = 1000L,
            startedAt = 1100L,
            endedAt = 2000L,
            itemCount = 5,
            hashedCount = 5,
            payload = legacyPartialPayload
        )

        val decoded = with(EntityMappers) { legacyEntity.toModel(setOf("saf-1")) }
        assertFalse(decoded.isCompleteSelectedScope)
        assertEquals(TargetAccessCoverage.COMPLETE, decoded.targetOutcomes[0].accessCoverage)
        assertEquals(TargetAccessCoverage.UNKNOWN, decoded.targetOutcomes[1].accessCoverage)
        assertEquals(TargetAccessCoverage.UNKNOWN, decoded.targetOutcomes[2].accessCoverage)
    }

    @Test
    fun oldScanRunPayload_withExplicitNullOrUnknownAccessCoverage_handlesGracefully() {
        val payload = """
            {
              "id":"scan-null-cov",
              "session":"sess-1",
              "type":"BASELINE",
              "status":"PARTIAL",
              "requested":1000,
              "started":1100,
              "ended":2000,
              "targets":["t1","t2","t3"],
              "outcomes":[
                {"target":"t1","status":"COMPLETE","enumerated":1,"hashed":1,"details":null,"accessCoverage":null},
                {"target":"t2","status":"FAILED","enumerated":0,"hashed":0,"details":"Query failed","accessCoverage":null},
                {"target":"t3","status":"COMPLETE","enumerated":1,"hashed":1,"details":null,"accessCoverage":"FUTURE_UNKNOWN"}
              ],
              "items":2,
              "hashedCount":2,
              "details":"Legacy mixed nulls"
            }
        """.trimIndent()

        val decoded = with(EntityMappers) {
            ScanRunEntity("scan-null-cov", "sess-1", "BASELINE", "PARTIAL", 1000L, 1100L, 2000L, 2, 2, payload).toModel()
        }
        assertFalse(decoded.isCompleteSelectedScope)
        assertEquals(TargetAccessCoverage.UNKNOWN, decoded.targetOutcomes[0].accessCoverage)
        assertEquals(TargetAccessCoverage.UNKNOWN, decoded.targetOutcomes[1].accessCoverage)
        assertEquals(TargetAccessCoverage.UNKNOWN, decoded.targetOutcomes[2].accessCoverage)
    }

    @Test
    fun newScanRun_withCompleteCoverage_roundTripsAndIsCompleteSelectedScope() {
        val run = ScanRun(
            id = "scan-complete",
            sessionId = "sess-1",
            type = ScanType.BASELINE,
            status = ScanStatus.COMPLETED,
            requestedAtEpochMillis = 1000L,
            startedAtEpochMillis = 1100L,
            endedAtEpochMillis = 2000L,
            targetIds = listOf("target-images"),
            targetOutcomes = listOf(
                TargetScanOutcome(
                    targetId = "target-images",
                    status = TargetScanStatus.COMPLETE,
                    enumeratedCount = 2,
                    hashedCount = 2,
                    details = null,
                    accessCoverage = TargetAccessCoverage.COMPLETE
                )
            ),
            itemCount = 2,
            hashedCount = 2
        )

        val decoded = with(EntityMappers) { run.toEntity().toModel() }
        assertEquals(run, decoded)
        assertTrue(decoded.isCompleteSelectedScope)
        assertEquals(TargetAccessCoverage.COMPLETE, decoded.targetOutcomes.single().accessCoverage)
    }

    @Test
    fun newScanRun_withPartialCoverageOnCompletedEnumeration_isNotCompleteSelectedScope() {
        val run = ScanRun(
            id = "scan-partial-cov",
            sessionId = "sess-1",
            type = ScanType.BASELINE,
            status = ScanStatus.COMPLETED,
            requestedAtEpochMillis = 1000L,
            startedAtEpochMillis = 1100L,
            endedAtEpochMillis = 2000L,
            targetIds = listOf("target-images"),
            targetOutcomes = listOf(
                TargetScanOutcome(
                    targetId = "target-images",
                    status = TargetScanStatus.COMPLETE,
                    enumeratedCount = 2,
                    hashedCount = 2,
                    details = null,
                    accessCoverage = TargetAccessCoverage.PARTIAL
                )
            ),
            itemCount = 2,
            hashedCount = 2
        )

        val decoded = with(EntityMappers) { run.toEntity().toModel() }
        assertEquals(run, decoded)
        assertFalse(decoded.isCompleteSelectedScope)
        assertEquals(TargetAccessCoverage.PARTIAL, decoded.targetOutcomes.single().accessCoverage)
    }

    @Test
    fun roomPersistenceLayer_roundTripsCoverageAndPreservesHistoricalIncompleteRecords() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val sessionRepo = RoomSessionRepository(db)
            val inventoryRepo = RoomFileInventoryRepository(db)
            val target = ScanTarget("target-images", ScanTargetType.MEDIASTORE_IMAGES, "Images")
            val session = RepairSession(
                id = "sess-room",
                status = SessionStatus.PREPARING,
                createdAtEpochMillis = 1_000L,
                startedAtEpochMillis = null,
                endedAtEpochMillis = null,
                configuration = MonitoringConfiguration(emptyList(), listOf(target), null, false)
            )
            sessionRepo.createSession(session)

            val partialCovRun = ScanRun(
                id = "run-partial-cov",
                sessionId = session.id,
                type = ScanType.BASELINE,
                status = ScanStatus.COMPLETED,
                requestedAtEpochMillis = 1_100L,
                startedAtEpochMillis = 1_200L,
                endedAtEpochMillis = 1_500L,
                targetIds = listOf(target.id),
                targetOutcomes = listOf(
                    TargetScanOutcome(
                        targetId = target.id,
                        status = TargetScanStatus.COMPLETE,
                        enumeratedCount = 0,
                        hashedCount = 0,
                        accessCoverage = TargetAccessCoverage.PARTIAL
                    )
                ),
                itemCount = 0,
                hashedCount = 0
            )
            inventoryRepo.saveScanResult(FileScanResult(partialCovRun, emptyList()))
            val loadedPartial = inventoryRepo.getScanRun(partialCovRun.id)!!
            assertEquals(partialCovRun, loadedPartial)
            assertFalse(loadedPartial.isCompleteSelectedScope)
            assertEquals(TargetAccessCoverage.PARTIAL, loadedPartial.targetOutcomes.single().accessCoverage)

            val completeCovRun = ScanRun(
                id = "run-complete-cov",
                sessionId = session.id,
                type = ScanType.PERIODIC,
                status = ScanStatus.COMPLETED,
                requestedAtEpochMillis = 2_000L,
                startedAtEpochMillis = 2_100L,
                endedAtEpochMillis = 2_500L,
                targetIds = listOf(target.id),
                targetOutcomes = listOf(
                    TargetScanOutcome(
                        targetId = target.id,
                        status = TargetScanStatus.COMPLETE,
                        enumeratedCount = 0,
                        hashedCount = 0,
                        accessCoverage = TargetAccessCoverage.COMPLETE
                    )
                ),
                itemCount = 0,
                hashedCount = 0
            )
            inventoryRepo.saveScanResult(FileScanResult(completeCovRun, emptyList()))
            val loadedComplete = inventoryRepo.getScanRun(completeCovRun.id)!!
            assertEquals(completeCovRun, loadedComplete)
            assertTrue(loadedComplete.isCompleteSelectedScope)

            // Insert a historical record without accessCoverage directly through DAO
            val legacyRunPayload = """
                {
                  "id":"run-legacy-incomplete",
                  "session":"sess-room",
                  "type":"FINAL",
                  "status":"CANCELLED",
                  "requested":3000,
                  "started":3100,
                  "ended":3200,
                  "targets":["target-images"],
                  "outcomes":[
                    {"target":"target-images","status":"UNAVAILABLE","enumerated":0,"hashed":0,"details":"Cancelled"}
                  ],
                  "items":0,
                  "hashedCount":0,
                  "details":"Cancelled by owner"
                }
            """.trimIndent()
            db.scanRuns().insert(
                ScanRunEntity(
                    id = "run-legacy-incomplete",
                    sessionId = session.id,
                    type = "FINAL",
                    status = "CANCELLED",
                    requestedAt = 3000L,
                    startedAt = 3100L,
                    endedAt = 3200L,
                    itemCount = 0,
                    hashedCount = 0,
                    payload = legacyRunPayload
                )
            )
            val loadedLegacy = inventoryRepo.getScanRun("run-legacy-incomplete")!!
            assertFalse(loadedLegacy.isCompleteSelectedScope)
            assertEquals(TargetAccessCoverage.UNKNOWN, loadedLegacy.targetOutcomes.single().accessCoverage)

            val ambiguousLegacyPayload = """
                {
                  "id":"run-legacy-media-complete","session":"sess-room","type":"BASELINE",
                  "status":"COMPLETED","requested":4000,"started":4100,"ended":4200,
                  "targets":["target-images"],
                  "outcomes":[{"target":"target-images","status":"COMPLETE","enumerated":0,"hashed":0,"details":null}],
                  "items":0,"hashedCount":0,"details":null
                }
            """.trimIndent()
            db.scanRuns().insert(
                ScanRunEntity("run-legacy-media-complete", session.id, "BASELINE", "COMPLETED",
                    4000L, 4100L, 4200L, 0, 0, ambiguousLegacyPayload)
            )
            val loadedLegacyMedia = inventoryRepo.getScanRun("run-legacy-media-complete")!!
            assertEquals(TargetAccessCoverage.UNKNOWN, loadedLegacyMedia.targetOutcomes.single().accessCoverage)
            assertFalse(loadedLegacyMedia.isCompleteSelectedScope)
            val legacyReportData = RoomReportDataProvider(db).getReportData(session.id)!!
            val legacyReport = AuditReportAssembler(clock = { 4_300L }).assemble(legacyReportData)
            assertEquals(com.alpha.repairaudit.core.model.ReportCoverage.PARTIAL, legacyReport.overview.fileScopeCoverage)
            assertTrue(legacyReport.monitoringCoverage.scans
                .flatMap { it.targetOutcomes }
                .any { it.accessCoverage == TargetAccessCoverage.UNKNOWN })

            val failedSession = session.copy(
                status = SessionStatus.FAILED,
                endedAtEpochMillis = 4_500L,
                failureReason = "Room compatibility test complete"
            )
            assertTrue(sessionRepo.updateSession(session.id, SessionStatus.PREPARING, failedSession))
            val safTarget = ScanTarget(
                "legacy-saf", ScanTargetType.SAF_FOLDER, "Documents",
                "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
            )
            val safSession = RepairSession(
                "sess-room-saf", SessionStatus.PREPARING, 5_000L, null, null,
                MonitoringConfiguration(emptyList(), listOf(safTarget), null, false)
            )
            sessionRepo.createSession(safSession)
            val legacySafPayload = """
                {
                  "id":"run-legacy-saf-complete","session":"sess-room-saf","type":"BASELINE",
                  "status":"COMPLETED","requested":6000,"started":6100,"ended":6200,
                  "targets":["legacy-saf"],
                  "outcomes":[{"target":"legacy-saf","status":"COMPLETE","enumerated":0,"hashed":0,"details":null}],
                  "items":0,"hashedCount":0,"details":null
                }
            """.trimIndent()
            db.scanRuns().insert(
                ScanRunEntity("run-legacy-saf-complete", safSession.id, "BASELINE", "COMPLETED",
                    6000L, 6100L, 6200L, 0, 0, legacySafPayload)
            )
            val loadedLegacySaf = inventoryRepo.getScanRun("run-legacy-saf-complete")!!
            assertEquals(TargetAccessCoverage.COMPLETE, loadedLegacySaf.targetOutcomes.single().accessCoverage)
            assertTrue(loadedLegacySaf.isCompleteSelectedScope)
            assertTrue(
                sessionRepo.updateSession(
                    safSession.id,
                    SessionStatus.PREPARING,
                    safSession.copy(
                        status = SessionStatus.READY,
                        startedAtEpochMillis = 6_100L,
                        baselineScanId = "run-legacy-saf-complete"
                    )
                )
            )
        } finally {
            db.close()
        }
    }
}
