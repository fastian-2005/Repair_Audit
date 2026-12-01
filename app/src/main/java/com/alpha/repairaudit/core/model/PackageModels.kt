package com.alpha.repairaudit.core.model

enum class PackageChangeType { APP_INSTALLED, APP_UNINSTALLED, APP_UPDATED, APP_COMPONENTS_CHANGED }
enum class PackageVisibility { BROAD_CURRENT_PROFILE, LIMITED, UNAVAILABLE }
enum class PackageMetadataStatus { AVAILABLE, PARTIAL, UNAVAILABLE }
enum class PackageSnapshotPhase { BASELINE, FINAL }
data class InstalledPackage(
    val packageName: String,
    val appLabel: String?,
    val versionName: String?,
    val versionCode: Long?,
    val firstInstallAtEpochMillis: Long?,
    val lastUpdateAtEpochMillis: Long?,
    val enabledState: Int?,
    val componentStates: Map<String, Int>?,
    val metadataStatus: PackageMetadataStatus
)
data class PackageInventory(
    val visibility: PackageVisibility,
    val packages: List<InstalledPackage>
)
data class PackageInventorySnapshot(
    val id: String,
    val sessionId: String,
    val phase: PackageSnapshotPhase,
    val capturedAtEpochMillis: Long,
    val inventory: PackageInventory
)
data class PackageChangeEvent(
    val id: String,
    val sessionId: String,
    val type: PackageChangeType,
    val before: InstalledPackage?,
    val after: InstalledPackage?,
    val eventAtEpochMillis: Long?,
    val collectedAtEpochMillis: Long,
    val classification: EvidenceClassification
) {
    val packageName: String get() = requireNotNull(after ?: before).packageName
    init {
        require(id.isNotBlank() && sessionId.isNotBlank())
        require(before != null || after != null)
        require(before == null || after == null || before.packageName == after.packageName)
        require(eventAtEpochMillis == null || eventAtEpochMillis >= 0)
        require(collectedAtEpochMillis >= 0)
    }
}
