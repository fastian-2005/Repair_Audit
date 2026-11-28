package com.alpha.repairaudit.data.local.repository

import com.alpha.repairaudit.data.local.dao.AppActivityDao
import com.alpha.repairaudit.data.local.dao.EvidenceDao
import com.alpha.repairaudit.data.local.dao.EvidenceReferenceDao
import com.alpha.repairaudit.data.local.dao.FileScanItemDao
import com.alpha.repairaudit.data.local.dao.MonitoringGapDao
import com.alpha.repairaudit.data.local.dao.MonitoringHealthDao
import com.alpha.repairaudit.data.local.dao.PermissionSnapshotDao
import com.alpha.repairaudit.data.local.dao.UsbObservationDao

/** Batch wrappers keep repository call sites from accidentally passing unbounded lists to Room. */
internal suspend fun PermissionSnapshotDao.deleteIdsBatched(ids: List<String>): Int =
    ids.deleteInSqliteBatches { batch -> deleteIds(batch) }

internal suspend fun AppActivityDao.deleteIdsBatched(ids: List<String>): Int =
    ids.deleteInSqliteBatches { batch -> deleteIds(batch) }

internal suspend fun MonitoringHealthDao.deleteIdsBatched(ids: List<String>): Int =
    ids.deleteInSqliteBatches { batch -> deleteIds(batch) }

internal suspend fun MonitoringGapDao.deleteIdsBatched(ids: List<String>): Int =
    ids.deleteInSqliteBatches { batch -> deleteIds(batch) }

internal suspend fun UsbObservationDao.deleteIdsBatched(ids: List<String>): Int =
    ids.deleteInSqliteBatches { batch -> deleteIds(batch) }

internal suspend fun EvidenceDao.deleteIdsBatched(ids: List<String>): Int =
    ids.deleteInSqliteBatches { batch -> deleteIds(batch) }

internal suspend fun EvidenceReferenceDao.deleteForEvidenceBatched(ids: List<String>): Int =
    ids.deleteInSqliteBatches { batch -> deleteForEvidence(batch) }

/**
 * Return matched IDs once each, in first-seen input order. The shared helper performs SQL-IN
 * membership batching while keeping DAO-specific details confined to this Room adapter.
 */
internal suspend fun FileScanItemDao.matchingIdsForRunBatched(
    scanRunId: String,
    requestedIds: List<String>
): List<String> = requestedIds.matchingIdsInSqliteBatches { batch ->
    matchingIdsForRun(scanRunId, batch)
}
