package com.alpha.repairaudit.ui.permissions

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.NotificationManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.alpha.repairaudit.core.model.CapabilityId
import com.alpha.repairaudit.core.model.CapabilityRequest
import com.alpha.repairaudit.core.model.CapabilityResult
import com.alpha.repairaudit.core.model.CapabilityStatus
import com.alpha.repairaudit.core.model.EvidenceSource
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.data.local.repository.CapabilityProbe
import com.alpha.repairaudit.monitoring.files.FolderAccessStatus
import com.alpha.repairaudit.monitoring.files.SafFolderManager
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import com.alpha.repairaudit.monitoring.files.mediastore.MediaStoreAccessManager
import com.alpha.repairaudit.monitoring.files.mediastore.PermissionAccessLevel
import kotlinx.coroutines.CancellationException

/**
 * Resolution target when a permission or capability is missing, denied, or restricted.
 */
enum class PermissionResolutionAction {
    OPEN_USAGE_ACCESS,
    OPEN_MEDIASTORE_SCOPE,
    OPEN_SAF_FOLDERS,
    REQUEST_NOTIFICATIONS,
    OPEN_BATTERY_SETTINGS,
    OPEN_APP_SETTINGS,
    NONE
}

/**
 * Rich capability check result combining the core [CapabilityStatus] with human-readable
 * functional impact and resolution guidance for B4.4 / B4.5.
 */
data class CheckedPermissionItem(
    val capability: CapabilityId,
    val title: String,
    val status: CapabilityStatus,
    val details: String,
    val functionalImpact: String,
    val isCriticalForFullSession: Boolean,
    val resolutionAction: PermissionResolutionAction,
    val checkedAtEpochMillis: Long
)

/**
 * Aggregated report produced by [PermissionStatusChecker].
 */
data class PermissionReadinessReport(
    val items: List<CheckedPermissionItem>,
    val checkedAtEpochMillis: Long
) {
    val grantedCount: Int get() = items.count { it.status == CapabilityStatus.GRANTED }
    val limitedCount: Int get() = items.count { it.status == CapabilityStatus.LIMITED }
    val deniedCount: Int get() = items.count { it.status == CapabilityStatus.DENIED }
    val unsupportedCount: Int get() = items.count { it.status == CapabilityStatus.UNSUPPORTED }
    val unavailableCount: Int get() = items.count { it.status == CapabilityStatus.UNAVAILABLE }

    val hasActionableGaps: Boolean
        get() = items.any {
            it.isCriticalForFullSession &&
                (it.status == CapabilityStatus.DENIED ||
                    it.status == CapabilityStatus.UNAVAILABLE ||
                    it.status == CapabilityStatus.LIMITED)
        }
}

/**
 * Reusable permission and special-access status checker (B4.4) implementing [CapabilityProbe]
 * and returning explicit [CapabilityStatus] values:
 * `GRANTED`, `DENIED`, `LIMITED`, `UNSUPPORTED`, and `UNAVAILABLE`.
 */
class PermissionStatusChecker(
    private val usageAccessManager: UsageAccessManager,
    private val mediaStoreAccessManager: MediaStoreAccessManager,
    private val safFolderManager: SafFolderManager,
    private val checkNotificationStatus: () -> CapabilityStatus,
    private val checkBatteryOptimizationStatus: () -> CapabilityStatus,
    private val checkBackgroundExecutionStatus: () -> CapabilityStatus,
    private val checkUsbObservationStatus: () -> CapabilityStatus,
    private val checkPackageLookupStatus: () -> CapabilityStatus,
    private val checkUsageStatsServiceSupported: () -> Boolean = { true },
    private val clock: () -> Long = { System.currentTimeMillis() }
) : CapabilityProbe {

    override suspend fun inspect(
        request: CapabilityRequest,
        checkedAtEpochMillis: Long
    ): CapabilityResult {
        val targetId = request.targetId
        val item = when {
            request.capability == CapabilityId.SAF_FOLDER_ACCESS && !targetId.isNullOrBlank() ->
                inspectSafFolderTarget(targetId, checkedAtEpochMillis)
            request.capability == CapabilityId.MEDIASTORE_ACCESS && !targetId.isNullOrBlank() ->
                inspectMediaStore(mediaCategoriesForTargetId(targetId), checkedAtEpochMillis)
            else ->
                inspectItem(
                    capability = request.capability,
                    selectedMediaCategories = MediaCategory.entries.toSet(),
                    now = checkedAtEpochMillis
                )
        }
        return CapabilityResult(
            capability = request.capability,
            status = item.status,
            checkedAtEpochMillis = checkedAtEpochMillis,
            targetId = targetId,
            details = item.details,
            source = EvidenceSource.CAPABILITY_CHECK
        )
    }

    private suspend fun inspectSafFolderTarget(
        targetId: String,
        now: Long
    ): CheckedPermissionItem {
        return try {
            val folder = safFolderManager.getMonitoredFoldersWithStatus()
                .firstOrNull { it.target.id == targetId }
                ?: return CheckedPermissionItem(
                    capability = CapabilityId.SAF_FOLDER_ACCESS,
                    title = "SAF Monitored Folder",
                    status = CapabilityStatus.DENIED,
                    details = "SAF folder target '$targetId' is not registered with persisted access.",
                    functionalImpact = "Target folder cannot be audited until re-selected via SAF.",
                    isCriticalForFullSession = true,
                    resolutionAction = PermissionResolutionAction.OPEN_SAF_FOLDERS,
                    checkedAtEpochMillis = now
                )
            val (status, details, action) = when (val access = folder.accessStatus) {
                is FolderAccessStatus.Accessible -> Triple(
                    CapabilityStatus.GRANTED,
                    "SAF folder '${folder.target.displayName}' has usable persisted access.",
                    PermissionResolutionAction.NONE
                )
                is FolderAccessStatus.PermissionRevoked -> Triple(
                    CapabilityStatus.DENIED,
                    access.reason,
                    PermissionResolutionAction.OPEN_SAF_FOLDERS
                )
                is FolderAccessStatus.TargetUnavailable -> Triple(
                    CapabilityStatus.UNAVAILABLE,
                    access.reason,
                    PermissionResolutionAction.OPEN_SAF_FOLDERS
                )
                is FolderAccessStatus.Error -> Triple(
                    CapabilityStatus.UNAVAILABLE,
                    access.message,
                    PermissionResolutionAction.OPEN_SAF_FOLDERS
                )
            }
            CheckedPermissionItem(
                capability = CapabilityId.SAF_FOLDER_ACCESS,
                title = "SAF Monitored Folder",
                status = status,
                details = details,
                functionalImpact = "Per-target SAF folder readiness for '${folder.target.displayName}'.",
                isCriticalForFullSession = true,
                resolutionAction = action,
                checkedAtEpochMillis = now
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            CheckedPermissionItem(
                capability = CapabilityId.SAF_FOLDER_ACCESS,
                title = "SAF Monitored Folder",
                status = CapabilityStatus.UNAVAILABLE,
                details = "Unable to check SAF target '$targetId': ${ex.localizedMessage ?: ex::class.java.simpleName}",
                functionalImpact = "SAF target readiness could not be verified.",
                isCriticalForFullSession = true,
                resolutionAction = PermissionResolutionAction.OPEN_SAF_FOLDERS,
                checkedAtEpochMillis = now
            )
        }
    }

    private fun mediaCategoriesForTargetId(targetId: String): Set<MediaCategory> {
        val normalized = targetId.lowercase()
        return when {
            normalized == "target-images" || normalized.contains("image") -> setOf(MediaCategory.IMAGES)
            normalized == "target-video" || normalized.contains("video") -> setOf(MediaCategory.VIDEO)
            normalized == "target-audio" || normalized.contains("audio") -> setOf(MediaCategory.AUDIO)
            else -> MediaCategory.entries.toSet()
        }
    }

    /**
     * Checks all V1 permissions, special accesses, and platform capabilities.
     */
    suspend fun checkAll(
        selectedMediaCategories: Set<MediaCategory> = MediaCategory.entries.toSet()
    ): PermissionReadinessReport {
        val now = clock()
        val capabilities = listOf(
            CapabilityId.USAGE_ACCESS,
            CapabilityId.SAF_FOLDER_ACCESS,
            CapabilityId.MEDIASTORE_ACCESS,
            CapabilityId.POST_NOTIFICATIONS,
            CapabilityId.BATTERY_OPTIMIZATION_EXEMPTION,
            CapabilityId.BACKGROUND_EXECUTION,
            CapabilityId.USB_CONNECTION_OBSERVATION,
            CapabilityId.PACKAGE_LABEL_LOOKUP,
            CapabilityId.FOREGROUND_SERVICE_START,
            CapabilityId.EXPERIMENTAL_USB_MODE
        )
        val items = capabilities.map { capability ->
            inspectItem(capability, selectedMediaCategories, now)
        }
        return PermissionReadinessReport(items = items, checkedAtEpochMillis = now)
    }

    suspend fun inspectItem(
        capability: CapabilityId,
        selectedMediaCategories: Set<MediaCategory> = MediaCategory.entries.toSet(),
        now: Long = clock()
    ): CheckedPermissionItem {
        return when (capability) {
            CapabilityId.USAGE_ACCESS -> inspectUsageAccess(now)
            CapabilityId.SAF_FOLDER_ACCESS -> inspectSafFolders(now)
            CapabilityId.MEDIASTORE_ACCESS -> inspectMediaStore(selectedMediaCategories, now)
            CapabilityId.POST_NOTIFICATIONS -> inspectNotifications(now)
            CapabilityId.BATTERY_OPTIMIZATION_EXEMPTION -> inspectBatteryOptimization(now)
            CapabilityId.BACKGROUND_EXECUTION -> inspectBackgroundExecution(now)
            CapabilityId.USB_CONNECTION_OBSERVATION -> inspectUsbObservation(now)
            CapabilityId.PACKAGE_LABEL_LOOKUP -> inspectPackageLookup(now)
            CapabilityId.FOREGROUND_SERVICE_START -> CheckedPermissionItem(
                capability = capability,
                title = "Foreground Service Monitoring",
                status = CapabilityStatus.UNSUPPORTED,
                details = "V1 standby intentionally uses WorkManager only and does not start a foreground service.",
                functionalImpact = "Continuous real-time background polling is not used in V1 lightweight standby.",
                isCriticalForFullSession = false,
                resolutionAction = PermissionResolutionAction.NONE,
                checkedAtEpochMillis = now
            )
            CapabilityId.EXPERIMENTAL_USB_MODE -> CheckedPermissionItem(
                capability = capability,
                title = "Privileged USB / MTP Transfer Details",
                status = CapabilityStatus.UNSUPPORTED,
                details = "Standard unprivileged Android apps cannot inspect individual file identities transferred over USB/MTP.",
                functionalImpact = "Only public USB attach/detach and state signals can be logged.",
                isCriticalForFullSession = false,
                resolutionAction = PermissionResolutionAction.NONE,
                checkedAtEpochMillis = now
            )
        }
    }

    private fun inspectUsageAccess(now: Long): CheckedPermissionItem {
        val supported = try {
            checkUsageStatsServiceSupported()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            false
        }
        if (!supported) {
            return CheckedPermissionItem(
                capability = CapabilityId.USAGE_ACCESS,
                title = "Usage Access (App Activity)",
                status = CapabilityStatus.UNSUPPORTED,
                details = "UsageStatsManager is not available on this device profile.",
                functionalImpact = "Foreground app transitions cannot be collected on this device.",
                isCriticalForFullSession = true,
                resolutionAction = PermissionResolutionAction.NONE,
                checkedAtEpochMillis = now
            )
        }

        val check = usageAccessManager.checkStatus()
        val (status, impact, action) = when (check.status) {
            UsageAccessStatus.GRANTED -> Triple(
                CapabilityStatus.GRANTED,
                "Foreground and background app transitions will be collected during repair sessions.",
                PermissionResolutionAction.NONE
            )
            UsageAccessStatus.DENIED -> Triple(
                CapabilityStatus.DENIED,
                "App-activity timeline will be unavailable and recorded as a coverage gap.",
                PermissionResolutionAction.OPEN_USAGE_ACCESS
            )
            UsageAccessStatus.UNAVAILABLE -> Triple(
                CapabilityStatus.UNAVAILABLE,
                "Usage Access status could not be verified.",
                PermissionResolutionAction.OPEN_USAGE_ACCESS
            )
        }

        return CheckedPermissionItem(
            capability = CapabilityId.USAGE_ACCESS,
            title = "Usage Access (App Activity)",
            status = status,
            details = check.statusMessage,
            functionalImpact = impact,
            isCriticalForFullSession = true,
            resolutionAction = action,
            checkedAtEpochMillis = now
        )
    }

    private suspend fun inspectSafFolders(now: Long): CheckedPermissionItem {
        return try {
            val monitored = safFolderManager.getMonitoredFoldersWithStatus()
            if (monitored.isEmpty()) {
                return CheckedPermissionItem(
                    capability = CapabilityId.SAF_FOLDER_ACCESS,
                    title = "SAF Monitored Folders",
                    status = CapabilityStatus.DENIED,
                    details = "No SAF folders are currently selected in the monitoring scope.",
                    functionalImpact = "Non-media folders (such as Documents or Downloads) will not be audited until selected.",
                    isCriticalForFullSession = true,
                    resolutionAction = PermissionResolutionAction.OPEN_SAF_FOLDERS,
                    checkedAtEpochMillis = now
                )
            }

            val accessible = monitored.count { it.accessStatus is FolderAccessStatus.Accessible }
            val revoked = monitored.count { it.accessStatus is FolderAccessStatus.PermissionRevoked }
            val unavailable = monitored.count {
                it.accessStatus is FolderAccessStatus.TargetUnavailable ||
                    it.accessStatus is FolderAccessStatus.Error
            }

            when {
                accessible == monitored.size -> CheckedPermissionItem(
                    capability = CapabilityId.SAF_FOLDER_ACCESS,
                    title = "SAF Monitored Folders",
                    status = CapabilityStatus.GRANTED,
                    details = "All $accessible selected SAF folder(s) have usable persisted permissions.",
                    functionalImpact = "Selected SAF folders can be scanned for baseline and post-repair hashes.",
                    isCriticalForFullSession = true,
                    resolutionAction = PermissionResolutionAction.NONE,
                    checkedAtEpochMillis = now
                )
                accessible > 0 -> CheckedPermissionItem(
                    capability = CapabilityId.SAF_FOLDER_ACCESS,
                    title = "SAF Monitored Folders",
                    status = CapabilityStatus.LIMITED,
                    details = "$accessible of ${monitored.size} folder(s) usable; $revoked revoked, $unavailable unavailable.",
                    functionalImpact = "Folder audit coverage is restricted and will mark reports PARTIAL unless resolved.",
                    isCriticalForFullSession = true,
                    resolutionAction = PermissionResolutionAction.OPEN_SAF_FOLDERS,
                    checkedAtEpochMillis = now
                )
                revoked > 0 -> CheckedPermissionItem(
                    capability = CapabilityId.SAF_FOLDER_ACCESS,
                    title = "SAF Monitored Folders",
                    status = CapabilityStatus.DENIED,
                    details = "Persisted permission was revoked for all ${monitored.size} selected folder(s).",
                    functionalImpact = "Selected SAF folders cannot be read until permissions are re-granted.",
                    isCriticalForFullSession = true,
                    resolutionAction = PermissionResolutionAction.OPEN_SAF_FOLDERS,
                    checkedAtEpochMillis = now
                )
                else -> CheckedPermissionItem(
                    capability = CapabilityId.SAF_FOLDER_ACCESS,
                    title = "SAF Monitored Folders",
                    status = CapabilityStatus.UNAVAILABLE,
                    details = "Selected SAF folder provider(s) are currently unavailable or moved.",
                    functionalImpact = "Selected SAF folders cannot be scanned until storage becomes available or is re-selected.",
                    isCriticalForFullSession = true,
                    resolutionAction = PermissionResolutionAction.OPEN_SAF_FOLDERS,
                    checkedAtEpochMillis = now
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            CheckedPermissionItem(
                capability = CapabilityId.SAF_FOLDER_ACCESS,
                title = "SAF Monitored Folders",
                status = CapabilityStatus.UNAVAILABLE,
                details = "Unable to check SAF folders: ${ex.localizedMessage ?: ex::class.java.simpleName}",
                functionalImpact = "SAF folder readiness could not be verified.",
                isCriticalForFullSession = true,
                resolutionAction = PermissionResolutionAction.OPEN_SAF_FOLDERS,
                checkedAtEpochMillis = now
            )
        }
    }

    private fun inspectMediaStore(
        selectedMediaCategories: Set<MediaCategory>,
        now: Long
    ): CheckedPermissionItem {
        return try {
            val targetCategories = if (selectedMediaCategories.isEmpty()) {
                MediaCategory.entries.toSet()
            } else {
                selectedMediaCategories
            }
            val map = mediaStoreAccessManager.checkAllCategoriesAccess()
            val results = targetCategories.mapNotNull { map[it] }

            val fullCount = results.count { it.accessLevel == PermissionAccessLevel.FULL }
            val partialCount = results.count { it.accessLevel == PermissionAccessLevel.PARTIAL }
            val deniedCount = results.count { it.accessLevel == PermissionAccessLevel.DENIED }
            val unsupportedCount = results.count { it.accessLevel == PermissionAccessLevel.UNSUPPORTED }

            val (status, details, impact, action) = when {
                results.isNotEmpty() && unsupportedCount == results.size -> Quad(
                    CapabilityStatus.UNSUPPORTED,
                    "MediaStore categories are unsupported on this SDK configuration.",
                    "MediaStore collection scanning is unavailable.",
                    PermissionResolutionAction.NONE
                )
                results.isNotEmpty() && fullCount == results.size -> Quad(
                    CapabilityStatus.GRANTED,
                    "Full MediaStore access granted for ${targetCategories.joinToString { it.name }}.",
                    "Selected media collections can be scanned before and after repair.",
                    PermissionResolutionAction.NONE
                )
                partialCount > 0 || (fullCount > 0 && deniedCount > 0) -> Quad(
                    CapabilityStatus.LIMITED,
                    "Partial/mixed media access ($fullCount full, $partialCount user-selected, $deniedCount denied).",
                    "Only user-selected or granted media categories are visible; coverage will be partial.",
                    PermissionResolutionAction.OPEN_MEDIASTORE_SCOPE
                )
                else -> Quad(
                    CapabilityStatus.DENIED,
                    "Media permissions denied for ${targetCategories.joinToString { it.name }}.",
                    "MediaStore collections cannot be scanned unless granted or picked via Photo Picker.",
                    PermissionResolutionAction.OPEN_MEDIASTORE_SCOPE
                )
            }

            CheckedPermissionItem(
                capability = CapabilityId.MEDIASTORE_ACCESS,
                title = "MediaStore & Photo Access",
                status = status,
                details = details,
                functionalImpact = impact,
                isCriticalForFullSession = true,
                resolutionAction = action,
                checkedAtEpochMillis = now
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            CheckedPermissionItem(
                capability = CapabilityId.MEDIASTORE_ACCESS,
                title = "MediaStore & Photo Access",
                status = CapabilityStatus.UNAVAILABLE,
                details = "MediaStore status check failed: ${ex.localizedMessage ?: ex::class.java.simpleName}",
                functionalImpact = "MediaStore availability could not be verified.",
                isCriticalForFullSession = true,
                resolutionAction = PermissionResolutionAction.OPEN_MEDIASTORE_SCOPE,
                checkedAtEpochMillis = now
            )
        }
    }

    private fun inspectNotifications(now: Long): CheckedPermissionItem {
        val status = safeStatusCheck(checkNotificationStatus)
        val (details, impact, action) = when (status) {
            CapabilityStatus.GRANTED -> Triple(
                "App notifications are enabled.",
                "Audit reminders and session alerts can be displayed.",
                PermissionResolutionAction.NONE
            )
            CapabilityStatus.DENIED -> Triple(
                "Notification permission is denied or blocked.",
                "Session status reminders may be suppressed, though scanning still runs.",
                PermissionResolutionAction.REQUEST_NOTIFICATIONS
            )
            CapabilityStatus.UNSUPPORTED -> Triple(
                "Notifications are not supported on this device profile.",
                "Session alerts will not appear.",
                PermissionResolutionAction.NONE
            )
            else -> Triple(
                "Notification availability could not be verified.",
                "Notification alerts may be unavailable.",
                PermissionResolutionAction.OPEN_APP_SETTINGS
            )
        }
        return CheckedPermissionItem(
            capability = CapabilityId.POST_NOTIFICATIONS,
            title = "Session Notifications",
            status = status,
            details = details,
            functionalImpact = impact,
            isCriticalForFullSession = false,
            resolutionAction = action,
            checkedAtEpochMillis = now
        )
    }

    private fun inspectBatteryOptimization(now: Long): CheckedPermissionItem {
        val status = safeStatusCheck(checkBatteryOptimizationStatus)
        val (details, impact, action) = when (status) {
            CapabilityStatus.GRANTED -> Triple(
                "Battery optimization exemption is granted.",
                "WorkManager standby and periodic checks are less likely to be throttled.",
                PermissionResolutionAction.NONE
            )
            CapabilityStatus.DENIED -> Triple(
                "Battery optimization is still active for Repair Session Audit.",
                "System Doze mode may delay WorkManager standby checks (logged as monitoring gaps if delayed).",
                PermissionResolutionAction.OPEN_BATTERY_SETTINGS
            )
            CapabilityStatus.LIMITED -> Triple(
                "Battery optimization is partially restricted by OEM power rules.",
                "Standby checks may experience occasional system delays.",
                PermissionResolutionAction.OPEN_BATTERY_SETTINGS
            )
            CapabilityStatus.UNSUPPORTED -> Triple(
                "Battery optimization exemption controls are unsupported on this device.",
                "System manages background timing automatically.",
                PermissionResolutionAction.NONE
            )
            CapabilityStatus.UNAVAILABLE -> Triple(
                "PowerManager battery optimization state could not be checked.",
                "Battery restriction status is unknown.",
                PermissionResolutionAction.OPEN_BATTERY_SETTINGS
            )
        }
        return CheckedPermissionItem(
            capability = CapabilityId.BATTERY_OPTIMIZATION_EXEMPTION,
            title = "Battery Optimization Exemption",
            status = status,
            details = details,
            functionalImpact = impact,
            isCriticalForFullSession = false,
            resolutionAction = action,
            checkedAtEpochMillis = now
        )
    }

    private fun inspectBackgroundExecution(now: Long): CheckedPermissionItem {
        val status = safeStatusCheck(checkBackgroundExecutionStatus)
        val (details, impact, action) = when (status) {
            CapabilityStatus.GRANTED -> Triple(
                "Background execution is unrestricted for WorkManager standby tasks.",
                "Lightweight standby scheduling operates normally.",
                PermissionResolutionAction.NONE
            )
            CapabilityStatus.LIMITED -> Triple(
                "Background execution is restricted by Android battery/background settings.",
                "WorkManager standby checks may be deferred until the app is opened.",
                PermissionResolutionAction.OPEN_APP_SETTINGS
            )
            CapabilityStatus.DENIED -> Triple(
                "Background execution is denied by system restriction.",
                "Standby tasks cannot execute in the background.",
                PermissionResolutionAction.OPEN_APP_SETTINGS
            )
            CapabilityStatus.UNSUPPORTED -> Triple(
                "Background execution restriction checks are unsupported on this API level.",
                "WorkManager scheduling behaves per platform default.",
                PermissionResolutionAction.NONE
            )
            CapabilityStatus.UNAVAILABLE -> Triple(
                "Unable to inspect ActivityManager background restriction status.",
                "Background restriction status is unknown.",
                PermissionResolutionAction.OPEN_APP_SETTINGS
            )
        }
        return CheckedPermissionItem(
            capability = CapabilityId.BACKGROUND_EXECUTION,
            title = "Background WorkManager Execution",
            status = status,
            details = details,
            functionalImpact = impact,
            isCriticalForFullSession = false,
            resolutionAction = action,
            checkedAtEpochMillis = now
        )
    }

    private fun inspectUsbObservation(now: Long): CheckedPermissionItem {
        val status = safeStatusCheck(checkUsbObservationStatus)
        val (details, impact) = when (status) {
            CapabilityStatus.GRANTED -> Pair(
                "Public USB connection and state broadcasts are supported on this device.",
                "USB attach/detach signals can be logged (exact MTP file names remain unavailable)."
            )
            CapabilityStatus.UNSUPPORTED -> Pair(
                "USB host/accessory hardware features are not reported by this device.",
                "USB connection observation may not produce events."
            )
            else -> Pair(
                "UsbManager service could not be queried.",
                "USB signal readiness is currently unavailable."
            )
        }
        return CheckedPermissionItem(
            capability = CapabilityId.USB_CONNECTION_OBSERVATION,
            title = "USB Connection Signal Observation",
            status = status,
            details = details,
            functionalImpact = impact,
            isCriticalForFullSession = false,
            resolutionAction = PermissionResolutionAction.NONE,
            checkedAtEpochMillis = now
        )
    }

    private fun inspectPackageLookup(now: Long): CheckedPermissionItem {
        val status = safeStatusCheck(checkPackageLookupStatus)
        val (details, impact) = when (status) {
            CapabilityStatus.GRANTED -> Pair(
                "Full package label lookup is available.",
                "App names in timeline entries can be resolved."
            )
            CapabilityStatus.LIMITED -> Pair(
                "Package visibility is filtered by Android 11+ rules (launcher/visible apps only).",
                "Some background or non-launcher packages may display package IDs instead of app labels."
            )
            else -> Pair(
                "PackageManager label lookup could not be verified.",
                "App labels may fall back to package names."
            )
        }
        return CheckedPermissionItem(
            capability = CapabilityId.PACKAGE_LABEL_LOOKUP,
            title = "App Label Lookup",
            status = status,
            details = details,
            functionalImpact = impact,
            isCriticalForFullSession = false,
            resolutionAction = PermissionResolutionAction.NONE,
            checkedAtEpochMillis = now
        )
    }

    private fun safeStatusCheck(block: () -> CapabilityStatus): CapabilityStatus {
        return try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            CapabilityStatus.UNAVAILABLE
        }
    }

    private data class Quad<A, B, C, D>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D
    )

    companion object {
        @SuppressLint("InlinedApi")
        fun create(
            context: Context,
            inventoryRepository: FileInventoryRepository
        ): PermissionStatusChecker {
            val appContext = context.applicationContext
            return PermissionStatusChecker(
                usageAccessManager = UsageAccessManager.create(appContext),
                mediaStoreAccessManager = MediaStoreAccessManager.create(appContext),
                safFolderManager = SafFolderManager.create(appContext, inventoryRepository),
                checkNotificationStatus = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val granted = ContextCompat.checkSelfPermission(
                            appContext,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) == PackageManager.PERMISSION_GRANTED
                        if (granted) CapabilityStatus.GRANTED else CapabilityStatus.DENIED
                    } else {
                        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                        when {
                            nm == null -> CapabilityStatus.UNAVAILABLE
                            nm.areNotificationsEnabled() -> CapabilityStatus.GRANTED
                            else -> CapabilityStatus.DENIED
                        }
                    }
                },
                checkBatteryOptimizationStatus = {
                    val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
                    when {
                        pm == null -> CapabilityStatus.UNSUPPORTED
                        pm.isIgnoringBatteryOptimizations(appContext.packageName) -> CapabilityStatus.GRANTED
                        else -> CapabilityStatus.DENIED
                    }
                },
                checkBackgroundExecutionStatus = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                        when {
                            am == null -> CapabilityStatus.UNAVAILABLE
                            am.isBackgroundRestricted -> CapabilityStatus.LIMITED
                            else -> CapabilityStatus.GRANTED
                        }
                    } else {
                        CapabilityStatus.GRANTED
                    }
                },
                checkUsbObservationStatus = {
                    val pm = appContext.packageManager
                    val usbManager = appContext.getSystemService(Context.USB_SERVICE) as? UsbManager
                    val hasUsbFeature = pm.hasSystemFeature(PackageManager.FEATURE_USB_HOST) ||
                        pm.hasSystemFeature(PackageManager.FEATURE_USB_ACCESSORY)
                    when {
                        usbManager != null || hasUsbFeature -> CapabilityStatus.GRANTED
                        else -> CapabilityStatus.UNSUPPORTED
                    }
                },
                checkPackageLookupStatus = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        val hasQueryAll = ContextCompat.checkSelfPermission(
                            appContext,
                            Manifest.permission.QUERY_ALL_PACKAGES
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasQueryAll) CapabilityStatus.GRANTED else CapabilityStatus.LIMITED
                    } else {
                        CapabilityStatus.GRANTED
                    }
                },
                checkUsageStatsServiceSupported = {
                    appContext.getSystemService(Context.USAGE_STATS_SERVICE) is UsageStatsManager
                }
            )
        }

        fun buildBatteryOptimizationSettingsIntent(context: Context): Intent {
            val pm = context.packageManager
            val batteryListIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            if (batteryListIntent.resolveActivity(pm) != null) {
                return batteryListIntent
            }
            return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
        }
    }
}
