package com.alpha.repairaudit.data.local.entity

import androidx.room.*

/** Room rows keep searchable ownership/time columns outside the compact JSON model payload. */
@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey val id: String, val status: String, val createdAt: Long, val startedAt: Long?, val endedAt: Long?,
    val configurationJson: String, val deviceObservationId: String?, val initialPermissionSnapshotId: String?,
    val baselineScanId: String?, val finalScanId: String?, val reportId: String?, val failureReason: String?,
    val finalScanRequestedAt: Long?, val partialBaselineAcceptedAt: Long? = null
)

@Entity(tableName = "session_watched_apps", primaryKeys = ["sessionId", "packageName"],
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")])
data class SessionWatchedAppEntity(val sessionId: String, val packageName: String, val label: String?)

@Entity(tableName = "session_scan_targets", primaryKeys = ["sessionId", "targetId"],
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")])
data class SessionScanTargetEntity(val sessionId: String, val targetId: String, val type: String, val displayName: String, val uri: String?)

@Entity(tableName = "device_observations",
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("sessionId"), Index(value = ["sessionId", "observedAt"])])
data class DeviceObservationEntity(@PrimaryKey val id: String, val sessionId: String, val observedAt: Long, val payload: String)

@Entity(tableName = "permission_snapshots",
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("sessionId"), Index("capturedAt")])
data class PermissionSnapshotEntity(@PrimaryKey val id: String, val sessionId: String?, val capturedAt: Long, val payload: String)

@Entity(tableName = "capability_results", primaryKeys = ["snapshotId", "capability", "targetKey"],
    foreignKeys = [ForeignKey(entity = PermissionSnapshotEntity::class, parentColumns = ["id"], childColumns = ["snapshotId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("snapshotId")])
data class CapabilityResultEntity(val snapshotId: String, val capability: String, val targetKey: String, val targetId: String?, val status: String, val checkedAt: Long, val details: String?)

@Entity(tableName = "watched_apps")
data class WatchedAppEntity(@PrimaryKey val packageName: String, val appLabelSnapshot: String?)

@Entity(tableName = "selected_scan_targets")
data class SelectedScanTargetEntity(@PrimaryKey val id: String, val type: String, val displayName: String, val uri: String?)

@Entity(tableName = "app_activity_events",
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("sessionId"), Index(value = ["mode", "eventAt"]), Index(value = ["sessionId", "eventAt"]), Index("packageName")])
data class AppActivityEventEntity(@PrimaryKey val id: String, val packageName: String, val mode: String, val sessionId: String?, val eventAt: Long, val collectedAt: Long, val payload: String)

@Entity(tableName = "monitoring_health",
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("sessionId"), Index(value = ["mode", "checkedAt"]), Index(value = ["sessionId", "checkedAt"])])
data class MonitoringHealthEntity(@PrimaryKey val id: String, val mode: String, val sessionId: String?, val checkedAt: Long, val payload: String)

@Entity(tableName = "monitoring_gaps",
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("sessionId"), Index(value = ["mode", "detectedAt"]), Index(value = ["sessionId", "detectedAt"])])
data class MonitoringGapEntity(@PrimaryKey val id: String, val mode: String, val sessionId: String?, val detectedAt: Long, val payload: String)

@Entity(tableName = "usb_observations",
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("sessionId"), Index(value = ["mode", "eventAt"]), Index(value = ["sessionId", "eventAt"])])
data class UsbObservationEntity(@PrimaryKey val id: String, val mode: String, val sessionId: String?, val eventAt: Long?, val collectedAt: Long, val payload: String)

@Entity(tableName = "evidence_records",
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("sessionId"), Index(value = ["mode", "collectedAt"]), Index(value = ["sessionId", "eventAt"]), Index(value = ["sourceType", "sourceId"])])
data class EvidenceRecordEntity(@PrimaryKey val id: String, val sessionId: String?, val mode: String, val eventAt: Long?, val collectedAt: Long, val sourceType: String, val sourceId: String, val payload: String)

@Entity(tableName = "evidence_references", primaryKeys = ["evidenceId", "role", "referenceType", "referenceId"],
    foreignKeys = [ForeignKey(entity = EvidenceRecordEntity::class, parentColumns = ["id"], childColumns = ["evidenceId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("evidenceId"), Index(value = ["referenceType", "referenceId"])])
data class EvidenceReferenceEntity(val evidenceId: String, val role: String, val referenceType: String, val referenceId: String)

@Entity(tableName = "evidence_chain",
    primaryKeys = ["sessionId", "sequence"],
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index(value = ["sessionId", "evidenceId"], unique = true)])
data class EvidenceChainEntity(
    val sessionId: String,
    val sequence: Int,
    val evidenceId: String,
    val previousHash: String?,
    val recordHash: String,
    val serializationVersion: Int
)

@Entity(tableName = "signed_heads",
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.RESTRICT)])
data class SignedHeadEntity(
    @PrimaryKey val sessionId: String,
    val headSequence: Int,
    val headHash: String,
    val entryCount: Int,
    val signatureBase64: String,
    val keyAlias: String,
    val algorithm: String,
    val signedAtEpochMillis: Long
)

@Entity(tableName = "baseline_receipts",
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.RESTRICT)])
data class BaselineReceiptEntity(
    @PrimaryKey val sessionId: String,
    val baselineScanId: String,
    val inventoryDigest: String,
    val receiptHash: String,
    val signatureBase64: String?,
    val keyAlias: String?,
    val issuedAtEpochMillis: Long
)

@Entity(tableName = "scan_runs",
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("sessionId"), Index(value = ["id", "sessionId"], unique = true), Index(value = ["sessionId", "type", "requestedAt"]), Index(value = ["sessionId", "status"])])
data class ScanRunEntity(@PrimaryKey val id: String, val sessionId: String, val type: String, val status: String, val requestedAt: Long, val startedAt: Long?, val endedAt: Long?, val itemCount: Int, val hashedCount: Int, val payload: String)

@Entity(tableName = "scan_run_targets", primaryKeys = ["scanRunId", "targetId"],
    foreignKeys = [
        ForeignKey(entity = ScanRunEntity::class, parentColumns = ["id", "sessionId"], childColumns = ["scanRunId", "sessionId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = SessionScanTargetEntity::class, parentColumns = ["sessionId", "targetId"], childColumns = ["sessionId", "targetId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [Index("scanRunId"), Index("targetId"), Index("sessionId"), Index(value = ["sessionId", "targetId"])])
data class ScanRunTargetEntity(val scanRunId: String, val targetId: String, val sessionId: String,
    val status: String, val enumeratedCount: Int, val hashedCount: Int, val details: String?)

@Entity(tableName = "file_scan_items",
    foreignKeys = [
        ForeignKey(entity = ScanRunEntity::class, parentColumns = ["id", "sessionId"], childColumns = ["scanRunId", "sessionId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = ScanRunTargetEntity::class, parentColumns = ["scanRunId", "targetId"], childColumns = ["scanRunId", "targetId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [Index("scanRunId"), Index("sessionId"), Index("targetId"), Index("sha256"), Index("documentUri"), Index(value = ["id", "scanRunId"], unique = true), Index(value = ["sessionId", "targetId", "documentUri"]), Index(value = ["scanRunId", "targetId", "relativePath"])])
data class FileScanItemEntity(@PrimaryKey val id: String, val scanRunId: String, val sessionId: String, val targetId: String, val documentUri: String?, val displayName: String?, val sha256: String?, val hashStatus: String, val accessStatus: String, val scannedAt: Long, val payload: String, val relativePath: String? = null)

@Entity(tableName = "file_change_findings",
    foreignKeys = [
        ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = ScanRunEntity::class, parentColumns = ["id", "sessionId"], childColumns = ["baselineScanId", "sessionId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = ScanRunEntity::class, parentColumns = ["id", "sessionId"], childColumns = ["comparisonScanId", "sessionId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [Index("sessionId"), Index("baselineScanId"), Index("comparisonScanId"), Index(value = ["sessionId", "comparedAt"])])
data class FileChangeFindingEntity(@PrimaryKey val id: String, val sessionId: String, val baselineScanId: String, val comparisonScanId: String, val type: String, val comparedAt: Long, val payload: String)

@Entity(tableName = "file_change_finding_items", primaryKeys = ["findingId", "side", "fileItemId"],
    foreignKeys = [
        ForeignKey(entity = FileChangeFindingEntity::class, parentColumns = ["id"], childColumns = ["findingId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = FileScanItemEntity::class, parentColumns = ["id"], childColumns = ["fileItemId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [Index("findingId"), Index("fileItemId")])
data class FileChangeFindingItemEntity(val findingId: String, val side: String, val fileItemId: String)

@Entity(tableName = "report_summaries",
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("sessionId"), Index(value = ["id", "sessionId"], unique = true), Index(value = ["sessionId", "generatedAt"])])
data class ReportSummaryEntity(@PrimaryKey val id: String, val sessionId: String, val generatedAt: Long, val coverage: String, val payload: String)

@Entity(tableName = "report_exports",
    foreignKeys = [ForeignKey(entity = ReportSummaryEntity::class, parentColumns = ["id", "sessionId"], childColumns = ["reportId", "sessionId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("reportId"), Index("sessionId"), Index(value = ["sessionId", "exportedAt"])])
data class ReportExportEntity(@PrimaryKey val id: String, val reportId: String, val sessionId: String, val exportedAt: Long, val payload: String)

@Entity(tableName = "collector_checkpoints", primaryKeys = ["collector", "scopeKey"],
    foreignKeys = [ForeignKey(entity = SessionEntity::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("sessionId")])
data class CollectorCheckpointEntity(
    val collector: String,
    val scopeKey: String,
    val sessionId: String?,
    val queriedUpTo: Long,
    val updatedAt: Long
)

@Entity(tableName = "standby_runs", indices = [Index("startedAt")])
data class StandbyRunEntity(
    @PrimaryKey val id: String,
    val scheduledAt: Long?,
    val startedAt: Long,
    val endedAt: Long,
    val outcome: String,
    val windowFrom: Long?,
    val windowTo: Long?,
    val eventsCollected: Int,
    val delayMillis: Long?,
    val peakMemoryBytes: Long?,
    val cpuTimeMillis: Long?,
    val details: String?
)
