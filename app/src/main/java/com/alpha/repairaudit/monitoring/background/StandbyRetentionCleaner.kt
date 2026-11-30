package com.alpha.repairaudit.monitoring.background

import com.alpha.repairaudit.core.repository.AppActivityRepository
import com.alpha.repairaudit.core.repository.EvidenceRepository
import com.alpha.repairaudit.core.repository.StandbyRunRepository
import com.alpha.repairaudit.core.repository.UsbObservationRepository

class StandbyRetentionCleaner(
    private val appActivity: AppActivityRepository,
    private val usb: UsbObservationRepository,
    private val evidence: EvidenceRepository,
    private val runs: StandbyRunRepository
) {
    suspend fun clean(nowEpochMillis: Long): Int {
        val events = appActivity.deleteExpiredStandbyEvents(nowEpochMillis)
        val observations = usb.deleteExpiredStandbyObservations(nowEpochMillis)
        val records = evidence.deleteExpiredStandbyEvidence(nowEpochMillis)
        val executions = runs.deleteExpiredRuns(nowEpochMillis)
        return events + observations + records + executions
    }
}
