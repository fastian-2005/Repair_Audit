package com.alpha.repairaudit.monitoring.background

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.*
import com.alpha.repairaudit.security.integrity.ChainVerifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

class RepairSessionFlowService(
    private val controller: MonitoringController,
    private val sessionCompletion: SessionCompletion,
    private val integrity: IntegrityService,
    private val chainVerifier: ChainVerifier,
    private val sessions: SessionRepository
) : RepairSessionFlow {
    override suspend fun start(request: StartRepairSessionRequest): FlowResult =
        withReceipt(controller.startFullRepairSession(request))

    override suspend fun acceptPartialBaseline(sessionId: String, ownerConfirmed: Boolean): FlowResult =
        withReceipt(controller.acceptPartialBaselineAfterOwnerConfirmation(sessionId, ownerConfirmed))

    override suspend fun continuePartialBaseline(sessionId: String, ownerConfirmed: Boolean): FlowResult =
        withReceipt(controller.continuePartialBaselineAfterOwnerConfirmation(sessionId, ownerConfirmed))

    override suspend fun resume(sessionId: String, ownerConfirmed: Boolean): FlowResult =
        FlowResult(controller.resumeInterruptedSession(sessionId, ownerConfirmed), null, null)

    override suspend fun end(sessionId: String): FlowResult =
        FlowResult(controller.endFullRepairSession(sessionId), null, null)

    override suspend fun complete(sessionId: String): CompleteFlowResult {
        val command = try {
            sessionCompletion.completeSessionWithReport(sessionId)
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            val session = sessions.getSession(sessionId)
            if (session?.status != SessionStatus.COMPLETED) throw failure
            if (controller.observeModeState().first().mode == OperatingMode.FULL_REPAIR_SESSION) {
                controller.recover(RecoveryTrigger.MANUAL)
            }
            if (controller.observeModeState().first().mode == OperatingMode.FULL_REPAIR_SESSION) {
                return CompleteFlowResult.NeedsRecovery(
                    "Session completion committed, but operating mode recovery did not restore the session mode.")
            }
            val recoveredSession = sessions.getSession(sessionId)
                ?: return CompleteFlowResult.NeedsRecovery("Completed session disappeared during recovery.")
            val completed = MonitoringCommandResult.Success(
                controller.observeModeState().first(), recoveredSession)
            return CompleteFlowResult.Completed(completed, integrity.sealSession(sessionId))
        }
        return when (command) {
            is MonitoringCommandResult.Rejected -> CompleteFlowResult.Rejected(command)
            is MonitoringCommandResult.Success ->
                CompleteFlowResult.Completed(command, integrity.sealSession(sessionId))
        }
    }

    override suspend fun verify(sessionId: String): ChainVerification = chainVerifier.verify(sessionId)

    private suspend fun withReceipt(command: MonitoringCommandResult): FlowResult {
        if (command !is MonitoringCommandResult.Success ||
            command.session?.status != SessionStatus.ACTIVE) return FlowResult(command, null, null)
        return try {
            when (val receipt = integrity.issueBaselineReceipt(command.session.id)) {
                is BaselineReceiptResult.Issued -> FlowResult(command, true, null)
                is BaselineReceiptResult.Rejected -> FlowResult(command, false, receipt.message ?: receipt.reason.name)
            }
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            FlowResult(command, false, failure.message ?: "Baseline receipt could not be issued.")
        }
    }
}
