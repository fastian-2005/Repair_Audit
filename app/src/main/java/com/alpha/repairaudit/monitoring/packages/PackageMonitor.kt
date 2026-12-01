package com.alpha.repairaudit.monitoring.packages

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.core.repository.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import com.alpha.repairaudit.data.local.mapper.PackageMappers

/** Serializes inventory and broadcasts; persisted state also deduplicates across process restarts. */
class PackageMonitor(
    private val source: PackageInventorySource,
    private val repository: PackageChangeRepository,
    private val clock: () -> Long
) {
    private val mutex = Mutex()
    suspend fun capture(sessionId: String, phase: PackageSnapshotPhase) = mutex.withLock {
        if (repository.snapshot(sessionId, phase) != null) return@withLock
        val inventory = source.capture()
        val now = clock()
        val baseline = repository.snapshot(sessionId, PackageSnapshotPhase.BASELINE)
        if (phase == PackageSnapshotPhase.FINAL && baseline != null) {
            val expected = baseline.inventory.packages.associateBy { it.packageName }.toMutableMap()
            repository.events(sessionId).forEach { e -> if (e.after == null) expected.remove(e.packageName) else expected[e.packageName] = e.after }
            PackageChangeEngine.differences(PackageInventory(baseline.inventory.visibility, expected.values.toList()), inventory).forEach { (type, a, b) ->
                val id = "inventory:$sessionId:${type.name}:${(b ?: a)!!.packageName}"
                repository.saveEvent(PackageChangeEvent(id, sessionId, type, a, b, null, now, EvidenceClassification.INFERRED))
            }
        }
        repository.saveSnapshot(PackageInventorySnapshot("$sessionId:${phase.name}", sessionId, phase, now, inventory))
    }
    suspend fun broadcast(sessionId: String, action: String, replacing: Boolean, packageName: String, receivedAtEpochMillis: Long = clock()) = mutex.withLock {
        val type = PackageChangeEngine.broadcastType(action, replacing) ?: return@withLock
        // Final inventory closes the monitoring window.
        if (repository.snapshot(sessionId, PackageSnapshotPhase.FINAL) != null) return@withLock
        val previous = repository.events(sessionId).lastOrNull { it.packageName == packageName }
        val before = if (previous != null) previous.after else repository.snapshot(sessionId, PackageSnapshotPhase.BASELINE)
            ?.inventory?.packages?.firstOrNull { it.packageName == packageName }
        val after = if (type == PackageChangeType.APP_UNINSTALLED) null else source.find(packageName)
        if (type == PackageChangeType.APP_UNINSTALLED && previous?.type == type) return@withLock
        if (after != null && before == after) return@withLock
        if (after == null && previous?.type == type) return@withLock
        val metadata = InstalledPackage(packageName, null, null, null, null, null, null, null, PackageMetadataStatus.UNAVAILABLE)
        val now = clock()
        val stableInput = "$sessionId|$packageName|${previous?.id ?: "baseline"}|$type|${after?.let { PackageMappers.app(it).toString() }}"
        val stableId = UUID.nameUUIDFromBytes(stableInput.toByteArray(Charsets.UTF_8)).toString()
        repository.saveEvent(PackageChangeEvent(stableId, sessionId, type,
            before ?: if (type == PackageChangeType.APP_UNINSTALLED) metadata else null,
            after ?: if (type != PackageChangeType.APP_UNINSTALLED) metadata else null,
            receivedAtEpochMillis, now, EvidenceClassification.OBSERVED))
    }
}
