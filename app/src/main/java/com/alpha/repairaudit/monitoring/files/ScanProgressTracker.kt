package com.alpha.repairaudit.monitoring.files

import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.ReportCoverage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * Execution phase of a baseline or inventory file scan (B6.7).
 */
enum class ScanProgressPhase {
    IDLE,
    ENUMERATING,
    HASHING,
    COMPLETED,
    PARTIAL,
    FAILED,
    CANCELLED
}

/**
 * Individual target-level or file-level error captured during scanning (B6.7).
 */
data class ScanProgressError(
    val targetId: String,
    val targetName: String,
    val itemName: String? = null,
    val documentUri: String? = null,
    val hashStatus: FileHashStatus? = null,
    val accessStatus: FileAccessStatus? = null,
    val message: String
)

/**
 * Live progress snapshot emitted by [LocalFileScanExecutor] and observed by [BaselineScanProgressViewModel] (B6.7).
 */
data class BaselineScanProgress(
    val sessionId: String,
    val scanRunId: String,
    val phase: ScanProgressPhase,
    val currentTargetName: String? = null,
    val completedTargets: Int = 0,
    val totalTargets: Int = 0,
    val discoveredFilesCount: Int = 0,
    val scannedFilesCount: Int = 0,
    val hashedFilesCount: Int = 0,
    val failedFilesCount: Int = 0,
    val currentFileName: String? = null,
    val errors: List<ScanProgressError> = emptyList(),
    val reportCoverage: ReportCoverage = ReportCoverage.COMPLETE_SELECTED_SCOPE,
    val updatedAtEpochMillis: Long = 0L
) {
    val hashingProgressFraction: Float
        get() = when {
            discoveredFilesCount > 0 ->
                (scannedFilesCount.toFloat() / discoveredFilesCount.toFloat()).coerceIn(0f, 1f)
            totalTargets > 0 ->
                (completedTargets.toFloat() / totalTargets.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }

    val hasPartialFailures: Boolean
        get() = phase == ScanProgressPhase.PARTIAL ||
            reportCoverage == ReportCoverage.PARTIAL ||
            failedFilesCount > 0 ||
            errors.isNotEmpty()
}

/**
 * Process-scoped progress bus connecting [LocalFileScanExecutor] to the Scan Progress UI (B6.7)
 * without introducing any separate database or persistence layer.
 */
class ScanProgressTracker {

    private val _progressBySession = MutableStateFlow<Map<String, BaselineScanProgress>>(emptyMap())
    val progressBySession: StateFlow<Map<String, BaselineScanProgress>> = _progressBySession.asStateFlow()

    fun observeProgress(sessionId: String): Flow<BaselineScanProgress?> =
        _progressBySession.map { it[sessionId] }

    fun getProgress(sessionId: String): BaselineScanProgress? =
        _progressBySession.value[sessionId]

    fun publish(progress: BaselineScanProgress) {
        _progressBySession.update { current ->
            current + (progress.sessionId to progress)
        }
    }

    fun update(sessionId: String, transform: (BaselineScanProgress?) -> BaselineScanProgress) {
        _progressBySession.update { current ->
            val next = transform(current[sessionId])
            current + (sessionId to next)
        }
    }

    fun clear(sessionId: String) {
        _progressBySession.update { current ->
            current - sessionId
        }
    }
}
