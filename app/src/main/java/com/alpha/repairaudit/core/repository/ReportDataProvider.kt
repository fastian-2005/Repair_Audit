package com.alpha.repairaudit.core.repository

import com.alpha.repairaudit.core.model.*
import kotlinx.coroutines.flow.Flow

/** Supplies a consistent, session-scoped snapshot. Export rendering/signing is outside this contract. */
interface ReportDataProvider {
    suspend fun getReportData(sessionId: String): ReportData?
    fun observeReportData(sessionId: String): Flow<ReportData?>
    suspend fun getReportSummary(sessionId: String): ReportSummary?
    suspend fun saveReportSummary(summary: ReportSummary)
    suspend fun saveExportMetadata(metadata: ReportExportMetadata)
    suspend fun getExportMetadata(sessionId: String): List<ReportExportMetadata>
}
