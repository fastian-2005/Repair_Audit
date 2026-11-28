package com.alpha.repairaudit.monitoring.files.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.repairaudit.monitoring.files.edgecase.EdgeCaseReport
import com.alpha.repairaudit.monitoring.files.edgecase.EdgeCaseTestRunner
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategoryAccess
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreScanResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * UI State for the MediaStore Access and Edge Case Testing screen.
 */
data class MediaStoreUiState(
    val categoryAccessMap: Map<MediaCategory, MediaCategoryAccess> = emptyMap(),
    val selectedCategory: MediaCategory = MediaCategory.IMAGES,
    val scanResult: MediaStoreScanResult? = null,
    val edgeCaseReport: EdgeCaseReport? = null,
    val isScanning: Boolean = false,
    val isRunningEdgeCases: Boolean = false,
    val message: String? = null,
    val isError: Boolean = false
)

/**
 * ViewModel managing MediaStore category access checks, category item scanning with streaming SHA-256,
 * and storage edge-case diagnostic testing in accordance with Subtasks B1.7 and B1.8.
 */
class MediaStorePickerViewModel(
    private val mediaStoreManager: MediaStoreAccessManager,
    private val edgeCaseRunner: EdgeCaseTestRunner = EdgeCaseTestRunner(),
    coroutineScope: CoroutineScope? = null
) : ViewModel() {

    private val scope: CoroutineScope = coroutineScope ?: viewModelScope

    private val _uiState = MutableStateFlow(MediaStoreUiState())
    val uiState: StateFlow<MediaStoreUiState> = _uiState.asStateFlow()

    init {
        refreshCategoryAccess()
    }

    /**
     * Inspects runtime permissions across all MediaStore categories.
     */
    fun refreshCategoryAccess() {
        scope.launch {
            val accessMap = mediaStoreManager.checkAllCategoriesAccess()
            _uiState.value = _uiState.value.copy(categoryAccessMap = accessMap)
        }
    }

    /**
     * Selects a MediaStore category and scans its items with streaming SHA-256 hashing.
     */
    fun scanCategory(category: MediaCategory) {
        scope.launch {
            _uiState.value = _uiState.value.copy(
                isScanning = true,
                selectedCategory = category,
                message = "Scanning MediaStore ${category.name} collection..."
            )

            val scanRes = mediaStoreManager.scanCategoryWithHashes(category = category, limit = 100)

            val statusMsg = "Scanned ${category.name}: ${scanRes.totalItemsCount} items (${scanRes.hashedItemsCount} hashed, ${scanRes.failedItemsCount} failed/offline)."
            _uiState.value = _uiState.value.copy(
                isScanning = false,
                scanResult = scanRes,
                message = statusMsg,
                isError = !scanRes.isComplete
            )
            refreshCategoryAccess()
        }
    }

    /**
     * Runs the storage edge-case diagnostic suite verifying resilience across all 7 edge cases.
     */
    fun runEdgeCaseDiagnostics() {
        scope.launch {
            _uiState.value = _uiState.value.copy(
                isRunningEdgeCases = true,
                message = "Running storage edge case audit suite (7 scenarios)..."
            )

            val report = edgeCaseRunner.runDiagnosticSuite()

            val msg = if (report.isResilientNoCrashes) {
                "Edge Case Audit Passed! 7/7 storage failure scenarios handled safely without crashes."
            } else {
                "Edge Case Audit Completed: ${report.passedCount}/${report.totalCases} passed."
            }

            _uiState.value = _uiState.value.copy(
                isRunningEdgeCases = false,
                edgeCaseReport = report,
                message = msg,
                isError = !report.isResilientNoCrashes
            )
        }
    }

    /**
     * Clears current status notification message.
     */
    fun clearMessage() {
        _uiState.value = _uiState.value.copy(message = null, isError = false)
    }

    class Factory(
        private val context: Context
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(MediaStorePickerViewModel::class.java)) {
                val manager = MediaStoreAccessManager.create(context.applicationContext)
                return MediaStorePickerViewModel(manager) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
