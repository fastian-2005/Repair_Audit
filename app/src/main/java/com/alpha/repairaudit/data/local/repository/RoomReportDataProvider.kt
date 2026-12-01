package com.alpha.repairaudit.data.local.repository

import androidx.room.withTransaction
import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.ReportDataProvider
import com.alpha.repairaudit.data.local.AppDatabase
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toEntity
import com.alpha.repairaudit.data.local.mapper.EntityMappers.toModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapLatest

class RoomReportDataProvider(private val db: AppDatabase) : ReportDataProvider {
    override suspend fun getReportData(sessionId: String): ReportData? = db.withTransaction {
        val session = db.sessions().get(sessionId)?.toModel() ?: return@withTransaction null
        val legacySafTargetIds = db.sessionConfig().targets(sessionId)
            .filter { it.type == ScanTargetType.SAF_FOLDER.name }
            .mapTo(mutableSetOf()) { it.targetId }
        val scans = db.scanRuns().bySession(sessionId).map { it.toModel(legacySafTargetIds) }
        val scanIds = scans.map { it.id }.toSet()
        ReportData(session,
            session.deviceObservationId?.let { db.devices().get(it)?.toModel() },
            db.permissions().bySession(sessionId).map { it.toModel() },
            // Session queries are ordered by event timestamp; standby rows cannot enter this result.
            db.appActivity().session(OperatingMode.FULL_REPAIR_SESSION.name, sessionId, null, null).map { it.toModel() },
            scans, RoomFileInventoryRepository(db).getSessionFileItems(sessionId).filter { it.scanRunId in scanIds },
            db.findings().bySession(sessionId).map { it.toModel() },
            db.monitoringHealth().session(OperatingMode.FULL_REPAIR_SESSION.name, sessionId).map { it.toModel() },
            db.monitoringGaps().session(OperatingMode.FULL_REPAIR_SESSION.name, sessionId).map { it.toModel() },
            db.usbObservations().session(OperatingMode.FULL_REPAIR_SESSION.name, sessionId, null, null).map { it.toModel() },
            db.evidence().session(OperatingMode.FULL_REPAIR_SESSION.name, sessionId, null, null).map { it.toModel() },
            db.reportSummaries().bySession(sessionId)?.toModel(), db.reportExports().bySession(sessionId).map { it.toModel() },
            RoomPackageChangeRepository(db).events(sessionId),
            PackageSnapshotPhase.entries.mapNotNull { RoomPackageChangeRepository(db).snapshot(sessionId, it) })
    }
    /**
     * Observe every table that can contribute to getReportData(), including normalized child
     * rows written in the same transactions as their parent payloads. Observing only sessions
     * misses activity, inventory, findings, evidence and report-export changes.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun observeReportData(sessionId: String): Flow<ReportData?> =
        db.invalidationTracker.createFlow(*REPORT_DATA_TABLES).mapLatest {
            getReportData(sessionId)
        }

    private companion object {
        // Room invalidation tracking is table-scoped, not session-scoped; getReportData performs
        // the session filtering after invalidation. Child tables are included as well so writes
        // to normalized relationships also refresh the report snapshot.
        val REPORT_DATA_TABLES = arrayOf(
            "package_change_events",
            "package_inventory_snapshots",
            "sessions",
            "session_watched_apps",
            "session_scan_targets",
            "device_observations",
            "permission_snapshots",
            "capability_results",
            "app_activity_events",
            "scan_runs",
            "scan_run_targets",
            "file_scan_items",
            "file_change_findings",
            "file_change_finding_items",
            "monitoring_health",
            "monitoring_gaps",
            "usb_observations",
            "evidence_records",
            "evidence_references",
            "report_summaries",
            "report_exports"
        )
    }
    override suspend fun getReportSummary(sessionId: String) = db.reportSummaries().bySession(sessionId)?.toModel()
    override suspend fun saveReportSummary(summary: ReportSummary) = db.withTransaction {
        require(db.sessions().get(summary.sessionId) != null)
        summary.baselineScanId?.let { require(db.scanRuns().get(it)?.sessionId == summary.sessionId) }
        summary.finalScanId?.let { require(db.scanRuns().get(it)?.sessionId == summary.sessionId) }
        val existing = db.reportSummaries().bySession(summary.sessionId)
        if (existing != null) require(existing.toModel() == summary) { "Report summary is immutable once saved" }
        else db.reportSummaries().insert(summary.toEntity())
    }
    override suspend fun saveExportMetadata(metadata: ReportExportMetadata) = db.withTransaction {
        val report = requireNotNull(db.reportSummaries().get(metadata.reportId)) { "Report must exist before export metadata" }
        require(report.sessionId == metadata.sessionId)
        val existing = db.reportExports().bySession(metadata.sessionId).firstOrNull { it.id == metadata.id }
        if (existing != null) require(existing.toModel() == metadata) else db.reportExports().insert(metadata.toEntity())
    }
    override suspend fun getExportMetadata(sessionId: String) = db.reportExports().bySession(sessionId).map { it.toModel() }
}
