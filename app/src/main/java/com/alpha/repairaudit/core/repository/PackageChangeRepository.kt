package com.alpha.repairaudit.core.repository

import com.alpha.repairaudit.core.model.*
import kotlinx.coroutines.flow.Flow

fun interface PackageInventorySource {
    suspend fun capture(): PackageInventory
    suspend fun find(packageName: String): InstalledPackage? = capture().packages.firstOrNull { it.packageName == packageName }
}
interface PackageChangeRepository {
    suspend fun events(sessionId: String): List<PackageChangeEvent>
    fun observeEvents(sessionId: String): Flow<List<PackageChangeEvent>>
    suspend fun snapshot(sessionId: String, phase: PackageSnapshotPhase): PackageInventorySnapshot?
    suspend fun saveSnapshot(snapshot: PackageInventorySnapshot)
    suspend fun saveEvent(event: PackageChangeEvent)
}
