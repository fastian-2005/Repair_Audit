package com.alpha.repairaudit.monitoring.background

import com.alpha.repairaudit.core.model.FileScanRequest
import com.alpha.repairaudit.core.model.FileScanResult
import com.alpha.repairaudit.core.repository.FileScanExecutor

class UnavailableFileScanExecutor : FileScanExecutor {
    override suspend fun execute(request: FileScanRequest): FileScanResult =
        throw IllegalStateException("No file scanner has been installed")
}
