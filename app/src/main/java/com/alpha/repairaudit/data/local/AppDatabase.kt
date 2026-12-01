package com.alpha.repairaudit.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.alpha.repairaudit.data.local.dao.*
import com.alpha.repairaudit.data.local.entity.*

@Database(
    entities = [
        SessionEntity::class, SessionWatchedAppEntity::class, SessionScanTargetEntity::class,
        DeviceObservationEntity::class, PermissionSnapshotEntity::class, CapabilityResultEntity::class,
        WatchedAppEntity::class, SelectedScanTargetEntity::class, AppActivityEventEntity::class,
        MonitoringHealthEntity::class, MonitoringGapEntity::class, UsbObservationEntity::class,
        EvidenceRecordEntity::class, EvidenceReferenceEntity::class, EvidenceChainEntity::class,
        SignedHeadEntity::class, BaselineReceiptEntity::class, ScanRunEntity::class,
        ScanRunTargetEntity::class, FileScanItemEntity::class, FileChangeFindingEntity::class,
        FileChangeFindingItemEntity::class, ReportSummaryEntity::class, ReportExportEntity::class,
        CollectorCheckpointEntity::class, StandbyRunEntity::class,
        PackageChangeEventEntity::class, PackageInventorySnapshotEntity::class
    ],
    version = 2,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun packages(): PackageDao
    abstract fun sessions(): SessionDao
    abstract fun sessionConfig(): SessionConfigDao
    abstract fun devices(): DeviceObservationDao
    abstract fun permissions(): PermissionSnapshotDao
    abstract fun capabilityResults(): CapabilityResultDao
    abstract fun watchedApps(): WatchedAppDao
    abstract fun selectedScanTargets(): SelectedScanTargetDao
    abstract fun appActivity(): AppActivityDao
    abstract fun monitoringHealth(): MonitoringHealthDao
    abstract fun monitoringGaps(): MonitoringGapDao
    abstract fun usbObservations(): UsbObservationDao
    abstract fun evidence(): EvidenceDao
    abstract fun evidenceReferences(): EvidenceReferenceDao
    abstract fun integrityChain(): IntegrityChainDao
    abstract fun scanRuns(): ScanRunDao
    abstract fun scanRunTargets(): ScanRunTargetDao
    abstract fun fileItems(): FileScanItemDao
    abstract fun findings(): FileChangeFindingDao
    abstract fun findingItems(): FileChangeFindingItemDao
    abstract fun reportSummaries(): ReportSummaryDao
    abstract fun reportExports(): ReportExportDao
    abstract fun collectorCheckpoints(): CollectorCheckpointDao
    abstract fun standbyRuns(): StandbyRunDao
}
