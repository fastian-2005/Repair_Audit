package com.alpha.repairaudit.fake

import com.alpha.repairaudit.core.repository.*
import com.alpha.repairaudit.monitoring.background.IntegrityService
import com.alpha.repairaudit.monitoring.background.RepairSessionFlowService
import com.alpha.repairaudit.security.integrity.ChainVerifier

class FakeRepairSessionFlow(
    controller: FakeMonitoringController,
    sessionCompletion: FakeSessionCompletion,
    integrity: IntegrityService,
    chainVerifier: ChainVerifier,
    sessions: FakeSessionRepository
) : RepairSessionFlow by RepairSessionFlowService(
    controller, sessionCompletion, integrity, chainVerifier, sessions
)
