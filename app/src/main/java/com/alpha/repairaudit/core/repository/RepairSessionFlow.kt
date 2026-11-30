package com.alpha.repairaudit.core.repository

import com.alpha.repairaudit.core.model.*

interface RepairSessionFlow {
    suspend fun start(request: StartRepairSessionRequest): FlowResult
    suspend fun acceptPartialBaseline(sessionId: String, ownerConfirmed: Boolean): FlowResult
    suspend fun continuePartialBaseline(sessionId: String, ownerConfirmed: Boolean): FlowResult
    suspend fun resume(sessionId: String, ownerConfirmed: Boolean): FlowResult
    suspend fun end(sessionId: String): FlowResult
    suspend fun complete(sessionId: String): CompleteFlowResult
    suspend fun verify(sessionId: String): ChainVerification
}

data class FlowResult(
    val command: MonitoringCommandResult,
    val baselineReceiptIssued: Boolean?,
    val receiptMessage: String?
)

sealed interface CompleteFlowResult {
    data class Completed(
        val command: MonitoringCommandResult.Success,
        val seal: SealResult
    ) : CompleteFlowResult

    data class Rejected(val command: MonitoringCommandResult.Rejected) : CompleteFlowResult
    data class NeedsRecovery(val message: String) : CompleteFlowResult
}
