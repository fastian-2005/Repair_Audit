package com.alpha.repairaudit.data.local.dao

import androidx.room.*
import com.alpha.repairaudit.data.local.entity.*
import kotlinx.coroutines.flow.Flow

@Dao interface SessionDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(row: SessionEntity)
    @Query("SELECT * FROM sessions WHERE id=:id") suspend fun get(id: String): SessionEntity?
    @Query("SELECT * FROM sessions WHERE id=:id") fun observe(id: String): Flow<SessionEntity?>
    @Query("SELECT * FROM sessions ORDER BY createdAt DESC") fun observeAll(): Flow<List<SessionEntity>>
    @Query("SELECT * FROM sessions WHERE status NOT IN ('COMPLETED','FAILED') ORDER BY createdAt DESC LIMIT 1") suspend fun current(): SessionEntity?
    @Query("SELECT * FROM sessions WHERE status NOT IN ('COMPLETED','FAILED') ORDER BY createdAt DESC LIMIT 1") fun observeCurrent(): Flow<SessionEntity?>
    @Query("SELECT COUNT(*) FROM sessions WHERE status NOT IN ('COMPLETED','FAILED')") suspend fun countNonTerminal(): Int
    @Query("UPDATE sessions SET status=:status, startedAt=:startedAt, endedAt=:endedAt, baselineScanId=:baselineScanId, finalScanId=:finalScanId, reportId=:reportId, failureReason=:failureReason, finalScanRequestedAt=:finalScanRequestedAt, deviceObservationId=:deviceObservationId, initialPermissionSnapshotId=:permissionSnapshotId, partialBaselineAcceptedAt=:partialBaselineAcceptedAt WHERE id=:id AND status=:expected")
    suspend fun compareAndSet(id: String, expected: String, status: String, startedAt: Long?, endedAt: Long?, baselineScanId: String?, finalScanId: String?, reportId: String?, failureReason: String?, finalScanRequestedAt: Long?, deviceObservationId: String?, permissionSnapshotId: String?, partialBaselineAcceptedAt: Long?): Int
    @Query("UPDATE sessions SET deviceObservationId=:observationId WHERE id=:sessionId") suspend fun setDeviceObservation(sessionId: String, observationId: String): Int
    @Query("UPDATE sessions SET initialPermissionSnapshotId=:snapshotId WHERE id=:sessionId") suspend fun setInitialPermissionSnapshot(sessionId: String, snapshotId: String): Int
}

@Dao interface SessionConfigDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertApps(rows: List<SessionWatchedAppEntity>)
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertTargets(rows: List<SessionScanTargetEntity>)
    @Query("SELECT * FROM session_watched_apps WHERE sessionId=:id ORDER BY packageName") suspend fun apps(id: String): List<SessionWatchedAppEntity>
    @Query("SELECT * FROM session_scan_targets WHERE sessionId=:id ORDER BY targetId") suspend fun targets(id: String): List<SessionScanTargetEntity>
}

@Dao interface DeviceObservationDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(row: DeviceObservationEntity)
    @Query("SELECT * FROM device_observations WHERE id=:id") suspend fun get(id: String): DeviceObservationEntity?
}
@Dao interface PermissionSnapshotDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(row: PermissionSnapshotEntity)
    @Query("SELECT * FROM permission_snapshots WHERE id=:id") suspend fun get(id: String): PermissionSnapshotEntity?
    @Query("SELECT * FROM permission_snapshots WHERE sessionId=:sessionId ORDER BY capturedAt") suspend fun bySession(sessionId: String): List<PermissionSnapshotEntity>
    @Query("SELECT * FROM permission_snapshots WHERE sessionId IS NULL AND capturedAt < :cutoff") suspend fun expiredUnscoped(cutoff: Long): List<PermissionSnapshotEntity>
    @Query("DELETE FROM permission_snapshots WHERE id IN (:ids)") suspend fun deleteIds(ids: List<String>): Int
}
@Dao interface CapabilityResultDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertAll(rows: List<CapabilityResultEntity>)
}
@Dao interface WatchedAppDao {
    @Query("SELECT * FROM watched_apps ORDER BY packageName") suspend fun getAll(): List<WatchedAppEntity>
    @Query("SELECT * FROM watched_apps ORDER BY packageName") fun observeAll(): Flow<List<WatchedAppEntity>>
    @Query("DELETE FROM watched_apps") suspend fun clear()
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertAll(rows: List<WatchedAppEntity>)
}
@Dao interface SelectedScanTargetDao {
    @Query("SELECT * FROM selected_scan_targets ORDER BY id") suspend fun getAll(): List<SelectedScanTargetEntity>
    @Query("SELECT * FROM selected_scan_targets ORDER BY id") fun observeAll(): Flow<List<SelectedScanTargetEntity>>
    @Query("DELETE FROM selected_scan_targets") suspend fun clear()
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertAll(rows: List<SelectedScanTargetEntity>)
}
@Dao interface AppActivityDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(row: AppActivityEventEntity)
    @Query("SELECT * FROM app_activity_events WHERE id=:id") suspend fun get(id: String): AppActivityEventEntity?
    @Query("SELECT * FROM app_activity_events WHERE mode=:mode AND sessionId IS NULL AND (:from IS NULL OR eventAt >= :from) AND (:to IS NULL OR eventAt < :to) ORDER BY eventAt") suspend fun standby(mode: String, from: Long?, to: Long?): List<AppActivityEventEntity>
    @Query("SELECT * FROM app_activity_events WHERE mode=:mode AND sessionId=:sessionId AND (:from IS NULL OR eventAt >= :from) AND (:to IS NULL OR eventAt < :to) ORDER BY eventAt") suspend fun session(mode: String, sessionId: String, from: Long?, to: Long?): List<AppActivityEventEntity>
    @Query("SELECT * FROM app_activity_events WHERE mode=:mode AND sessionId IS NULL AND (:from IS NULL OR eventAt >= :from) AND (:to IS NULL OR eventAt < :to) ORDER BY eventAt") fun observeStandby(mode: String, from: Long?, to: Long?): Flow<List<AppActivityEventEntity>>
    @Query("SELECT * FROM app_activity_events WHERE mode=:mode AND sessionId=:sessionId AND (:from IS NULL OR eventAt >= :from) AND (:to IS NULL OR eventAt < :to) ORDER BY eventAt") fun observeSession(mode: String, sessionId: String, from: Long?, to: Long?): Flow<List<AppActivityEventEntity>>
    @Query("SELECT * FROM app_activity_events WHERE mode='LIGHTWEIGHT_STANDBY' AND sessionId IS NULL AND eventAt < :cutoff") suspend fun expiredStandby(cutoff: Long): List<AppActivityEventEntity>
    @Query("DELETE FROM app_activity_events WHERE id IN (:ids)") suspend fun deleteIds(ids: List<String>): Int
}
@Dao interface MonitoringHealthDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(row: MonitoringHealthEntity)
    @Query("SELECT * FROM monitoring_health WHERE id=:id") suspend fun get(id: String): MonitoringHealthEntity?
    @Query("SELECT * FROM monitoring_health WHERE mode=:mode AND sessionId IS NULL ORDER BY checkedAt") suspend fun standby(mode: String): List<MonitoringHealthEntity>
    @Query("SELECT * FROM monitoring_health WHERE mode=:mode AND sessionId=:sessionId ORDER BY checkedAt") suspend fun session(mode: String, sessionId: String): List<MonitoringHealthEntity>
    @Query("SELECT * FROM monitoring_health WHERE mode=:mode AND sessionId IS NULL ORDER BY checkedAt") fun observeStandby(mode: String): Flow<List<MonitoringHealthEntity>>
    @Query("SELECT * FROM monitoring_health WHERE mode=:mode AND sessionId=:sessionId ORDER BY checkedAt") fun observeSession(mode: String, sessionId: String): Flow<List<MonitoringHealthEntity>>
    @Query("SELECT * FROM monitoring_health WHERE mode='LIGHTWEIGHT_STANDBY' AND sessionId IS NULL AND checkedAt < :cutoff") suspend fun expired(cutoff: Long): List<MonitoringHealthEntity>
    @Query("DELETE FROM monitoring_health WHERE id IN (:ids)") suspend fun deleteIds(ids: List<String>): Int
}
@Dao interface MonitoringGapDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(row: MonitoringGapEntity)
    @Query("SELECT * FROM monitoring_gaps WHERE id=:id") suspend fun get(id: String): MonitoringGapEntity?
    @Query("SELECT * FROM monitoring_gaps WHERE mode=:mode AND sessionId IS NULL ORDER BY detectedAt") suspend fun standby(mode: String): List<MonitoringGapEntity>
    @Query("SELECT * FROM monitoring_gaps WHERE mode=:mode AND sessionId=:sessionId ORDER BY detectedAt") suspend fun session(mode: String, sessionId: String): List<MonitoringGapEntity>
    @Query("SELECT * FROM monitoring_gaps WHERE mode=:mode AND sessionId IS NULL ORDER BY detectedAt") fun observeStandby(mode: String): Flow<List<MonitoringGapEntity>>
    @Query("SELECT * FROM monitoring_gaps WHERE mode=:mode AND sessionId=:sessionId ORDER BY detectedAt") fun observeSession(mode: String, sessionId: String): Flow<List<MonitoringGapEntity>>
    @Query("SELECT * FROM monitoring_gaps WHERE mode='LIGHTWEIGHT_STANDBY' AND sessionId IS NULL AND detectedAt < :cutoff") suspend fun expired(cutoff: Long): List<MonitoringGapEntity>
    @Query("DELETE FROM monitoring_gaps WHERE id IN (:ids)") suspend fun deleteIds(ids: List<String>): Int
}
@Dao interface UsbObservationDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(row: UsbObservationEntity)
    @Query("SELECT * FROM usb_observations WHERE id=:id") suspend fun get(id: String): UsbObservationEntity?
    @Query("SELECT * FROM usb_observations WHERE mode=:mode AND sessionId IS NULL AND (:from IS NULL OR COALESCE(eventAt,collectedAt) >= :from) AND (:to IS NULL OR COALESCE(eventAt,collectedAt) < :to) ORDER BY COALESCE(eventAt,collectedAt)") suspend fun standby(mode: String, from: Long?, to: Long?): List<UsbObservationEntity>
    @Query("SELECT * FROM usb_observations WHERE mode=:mode AND sessionId=:sessionId AND (:from IS NULL OR COALESCE(eventAt,collectedAt) >= :from) AND (:to IS NULL OR COALESCE(eventAt,collectedAt) < :to) ORDER BY COALESCE(eventAt,collectedAt)") suspend fun session(mode: String, sessionId: String, from: Long?, to: Long?): List<UsbObservationEntity>
    @Query("SELECT * FROM usb_observations WHERE mode=:mode AND sessionId IS NULL AND (:from IS NULL OR COALESCE(eventAt,collectedAt) >= :from) AND (:to IS NULL OR COALESCE(eventAt,collectedAt) < :to) ORDER BY COALESCE(eventAt,collectedAt)") fun observeStandby(mode: String, from: Long?, to: Long?): Flow<List<UsbObservationEntity>>
    @Query("SELECT * FROM usb_observations WHERE mode=:mode AND sessionId=:sessionId AND (:from IS NULL OR COALESCE(eventAt,collectedAt) >= :from) AND (:to IS NULL OR COALESCE(eventAt,collectedAt) < :to) ORDER BY COALESCE(eventAt,collectedAt)") fun observeSession(mode: String, sessionId: String, from: Long?, to: Long?): Flow<List<UsbObservationEntity>>
    @Query("SELECT * FROM usb_observations WHERE mode='LIGHTWEIGHT_STANDBY' AND sessionId IS NULL AND COALESCE(eventAt,collectedAt) < :cutoff") suspend fun expired(cutoff: Long): List<UsbObservationEntity>
    @Query("DELETE FROM usb_observations WHERE id IN (:ids)") suspend fun deleteIds(ids: List<String>): Int
}
@Dao interface EvidenceDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(row: EvidenceRecordEntity)
    @Query("SELECT * FROM evidence_records WHERE id=:id") suspend fun get(id: String): EvidenceRecordEntity?
    @Query("SELECT * FROM evidence_records WHERE mode=:mode AND sessionId IS NULL AND (:from IS NULL OR COALESCE(eventAt,collectedAt) >= :from) AND (:to IS NULL OR COALESCE(eventAt,collectedAt) < :to) ORDER BY COALESCE(eventAt,collectedAt)") suspend fun standby(mode: String, from: Long?, to: Long?): List<EvidenceRecordEntity>
    @Query("SELECT * FROM evidence_records WHERE mode=:mode AND sessionId=:sessionId AND (:from IS NULL OR COALESCE(eventAt,collectedAt) >= :from) AND (:to IS NULL OR COALESCE(eventAt,collectedAt) < :to) ORDER BY COALESCE(eventAt,collectedAt)") suspend fun session(mode: String, sessionId: String, from: Long?, to: Long?): List<EvidenceRecordEntity>
    @Query("SELECT * FROM evidence_records WHERE mode=:mode AND sessionId IS NULL ORDER BY collectedAt") fun observeStandby(mode: String): Flow<List<EvidenceRecordEntity>>
    @Query("SELECT * FROM evidence_records WHERE mode=:mode AND sessionId=:sessionId ORDER BY collectedAt") fun observeSession(mode: String, sessionId: String): Flow<List<EvidenceRecordEntity>>
    @Query("SELECT * FROM evidence_records WHERE mode='LIGHTWEIGHT_STANDBY' AND sessionId IS NULL AND COALESCE(eventAt,collectedAt) < :cutoff") suspend fun expired(cutoff: Long): List<EvidenceRecordEntity>
    @Query("SELECT * FROM evidence_records WHERE sourceType=:type AND sourceId=:id") suspend fun referencing(type: String, id: String): List<EvidenceRecordEntity>
    @Query("DELETE FROM evidence_records WHERE id IN (:ids)") suspend fun deleteIds(ids: List<String>): Int
}
@Dao interface EvidenceReferenceDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertAll(rows: List<EvidenceReferenceEntity>)
    @Query("SELECT * FROM evidence_references WHERE evidenceId=:id") suspend fun forEvidence(id: String): List<EvidenceReferenceEntity>
    @Query("SELECT evidenceId FROM evidence_references WHERE referenceType=:type AND referenceId=:id") suspend fun evidenceByReference(type: String, id: String): List<String>
    @Query("DELETE FROM evidence_references WHERE evidenceId IN (:ids)") suspend fun deleteForEvidence(ids: List<String>): Int
}
@Dao interface IntegrityChainDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertAll(rows: List<EvidenceChainEntity>)
    @Query("SELECT * FROM evidence_chain WHERE sessionId=:sessionId ORDER BY sequence")
    suspend fun bySession(sessionId: String): List<EvidenceChainEntity>
    @Query("SELECT * FROM evidence_chain WHERE sessionId=:sessionId ORDER BY sequence DESC LIMIT 1")
    suspend fun head(sessionId: String): EvidenceChainEntity?
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertSignedHead(row: SignedHeadEntity)
    @Query("SELECT * FROM signed_heads WHERE sessionId=:sessionId")
    suspend fun signedHead(sessionId: String): SignedHeadEntity?
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertBaselineReceipt(row: BaselineReceiptEntity)
    @Query("SELECT * FROM baseline_receipts WHERE sessionId=:sessionId")
    suspend fun baselineReceipt(sessionId: String): BaselineReceiptEntity?
}
@Dao interface ScanRunDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(row: ScanRunEntity)
    @Update suspend fun update(row: ScanRunEntity)
    @Query("SELECT * FROM scan_runs WHERE id=:id") suspend fun get(id: String): ScanRunEntity?
    @Query("SELECT * FROM scan_runs WHERE id=:id") fun observe(id: String): Flow<ScanRunEntity?>
    @Query("SELECT * FROM scan_runs WHERE sessionId=:sessionId AND type='BASELINE' ORDER BY requestedAt DESC LIMIT 1") suspend fun baseline(sessionId: String): ScanRunEntity?
    @Query("SELECT * FROM scan_runs WHERE sessionId=:sessionId ORDER BY requestedAt") suspend fun bySession(sessionId: String): List<ScanRunEntity>
    @Query("SELECT * FROM scan_runs WHERE sessionId=:sessionId ORDER BY requestedAt") fun observeBySession(sessionId: String): Flow<List<ScanRunEntity>>
}
@Dao interface ScanRunTargetDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertAll(rows: List<ScanRunTargetEntity>)
    @Query("SELECT * FROM scan_run_targets WHERE scanRunId=:id ORDER BY targetId") suspend fun byRun(id: String): List<ScanRunTargetEntity>
}
@Dao interface FileScanItemDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertAll(rows: List<FileScanItemEntity>)
    @Query("SELECT * FROM file_scan_items WHERE id=:id") suspend fun get(id: String): FileScanItemEntity?
    @Query("SELECT * FROM file_scan_items WHERE scanRunId=:id ORDER BY id") suspend fun byRun(id: String): List<FileScanItemEntity>
    @Query("SELECT * FROM file_scan_items WHERE sessionId=:id ORDER BY scannedAt,id") suspend fun bySession(id: String): List<FileScanItemEntity>
    @Query("SELECT * FROM file_scan_items WHERE scanRunId=:scanId AND (:afterId IS NULL OR id > :afterId) ORDER BY id LIMIT :limit") suspend fun pageByRun(scanId: String, afterId: String?, limit: Int): List<FileScanItemEntity>
    @Query("SELECT id FROM file_scan_items WHERE scanRunId=:scanId AND id IN (:ids)") suspend fun matchingIdsForRun(scanId: String, ids: List<String>): List<String>
    @Query("SELECT * FROM file_scan_items WHERE sessionId=:sessionId AND (:afterId IS NULL OR id > :afterId) ORDER BY id LIMIT :limit") suspend fun pageBySession(sessionId: String, afterId: String?, limit: Int): List<FileScanItemEntity>
}
@Dao interface FileChangeFindingDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(row: FileChangeFindingEntity)
    @Query("SELECT * FROM file_change_findings WHERE sessionId=:sessionId ORDER BY comparedAt") suspend fun bySession(sessionId: String): List<FileChangeFindingEntity>
    @Query("SELECT * FROM file_change_findings WHERE sessionId=:sessionId ORDER BY comparedAt") fun observeBySession(sessionId: String): Flow<List<FileChangeFindingEntity>>
    @Query("SELECT * FROM file_change_findings WHERE id=:id") suspend fun get(id: String): FileChangeFindingEntity?
}
@Dao interface FileChangeFindingItemDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertAll(rows: List<FileChangeFindingItemEntity>)
}
@Dao interface ReportSummaryDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(row: ReportSummaryEntity)
    @Query("SELECT * FROM report_summaries WHERE sessionId=:sessionId") suspend fun bySession(sessionId: String): ReportSummaryEntity?
    @Query("SELECT * FROM report_summaries WHERE sessionId=:sessionId") fun observeBySession(sessionId: String): Flow<ReportSummaryEntity?>
    @Query("SELECT * FROM report_summaries WHERE id=:id") suspend fun get(id: String): ReportSummaryEntity?
}
@Dao interface ReportExportDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(row: ReportExportEntity)
    @Query("SELECT * FROM report_exports WHERE sessionId=:sessionId ORDER BY exportedAt") suspend fun bySession(sessionId: String): List<ReportExportEntity>
}

@Dao interface CollectorCheckpointDao {
    @Query("SELECT * FROM collector_checkpoints WHERE collector=:collector AND scopeKey=:scopeKey")
    suspend fun get(collector: String, scopeKey: String): CollectorCheckpointEntity?
    @Query("SELECT * FROM collector_checkpoints WHERE collector=:collector AND scopeKey=:scopeKey")
    fun observe(collector: String, scopeKey: String): Flow<CollectorCheckpointEntity?>
    @Upsert suspend fun upsert(row: CollectorCheckpointEntity)
}

@Dao interface StandbyRunDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(row: StandbyRunEntity)
    @Query("SELECT * FROM standby_runs WHERE id=:id") suspend fun get(id: String): StandbyRunEntity?
    @Query("SELECT * FROM standby_runs ORDER BY startedAt DESC LIMIT :limit")
    suspend fun newest(limit: Int): List<StandbyRunEntity>
    @Query("SELECT * FROM standby_runs ORDER BY startedAt DESC LIMIT :limit")
    fun observeNewest(limit: Int): Flow<List<StandbyRunEntity>>
    @Query("SELECT * FROM standby_runs WHERE outcome='COMPLETED' ORDER BY startedAt DESC LIMIT 1")
    suspend fun latestCompleted(): StandbyRunEntity?
    @Query("SELECT * FROM standby_runs WHERE startedAt < :cutoff")
    suspend fun expired(cutoff: Long): List<StandbyRunEntity>
    @Query("DELETE FROM standby_runs WHERE id IN (:ids)") suspend fun deleteIds(ids: List<String>): Int
}
