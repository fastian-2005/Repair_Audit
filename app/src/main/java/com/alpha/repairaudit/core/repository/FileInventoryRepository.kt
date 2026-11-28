package com.alpha.repairaudit.core.repository

import com.alpha.repairaudit.core.model.*
import kotlinx.coroutines.flow.Flow

interface FileInventoryRepository {
    fun observeScanTargets(): Flow<List<ScanTarget>>
    suspend fun getScanTargets(): List<ScanTarget>
    suspend fun replaceScanTargets(targets: List<ScanTarget>)

    /** Persists PENDING/RUNNING metadata. Terminal metadata is written through saveScanResult. */
    suspend fun saveScanRun(run: ScanRun)

    /** Atomically upserts a terminal run and its inventory, including partial results. */
    suspend fun saveScanResult(result: FileScanResult)
    suspend fun getScanRun(scanRunId: String): ScanRun?
    suspend fun getScanResult(scanRunId: String): FileScanResult?
    suspend fun getBaselineScan(sessionId: String): ScanRun?
    suspend fun getScans(sessionId: String): List<ScanRun>
    fun observeScans(sessionId: String): Flow<List<ScanRun>>
    suspend fun getFileItems(scanRunId: String): List<FileScanItem>
    suspend fun getSessionFileItems(sessionId: String): List<FileScanItem>
    suspend fun getFileItem(id: String): FileScanItem?

    /**
     * Findings compare the same selected targets. Missing/inaccessible coverage is UNAVAILABLE,
     * not REMOVED. A removal needs complete comparable enumeration and reliable identity.
     */
    suspend fun saveFindings(findings: List<FileChangeFinding>)
    fun observeFindings(sessionId: String): Flow<List<FileChangeFinding>>
    suspend fun getFindings(sessionId: String): List<FileChangeFinding>
    suspend fun getFinding(id: String): FileChangeFinding?
}
