package com.alpha.repairaudit.platform.capability

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.data.local.repository.CapabilityProbe

class PlatformCapabilityProbe(
    private val reader: PlatformStateReader,
    private val resolveTarget: suspend (String) -> ScanTarget?
) : CapabilityProbe {
    override suspend fun inspect(request: CapabilityRequest, checkedAtEpochMillis: Long): CapabilityResult {
        val (status, details) = when (request.capability) {
            CapabilityId.USAGE_ACCESS -> if (reader.usageAccessGranted())
                CapabilityStatus.GRANTED to "Usage Access is granted"
            else CapabilityStatus.DENIED to "Usage Access is not granted"
            CapabilityId.POST_NOTIFICATIONS -> if (reader.notificationsEnabled())
                CapabilityStatus.GRANTED to "Notifications are enabled for this app"
            else CapabilityStatus.DENIED to "Notifications are disabled for this app"
            CapabilityId.FOREGROUND_SERVICE_START ->
                CapabilityStatus.UNAVAILABLE to "No foreground service is implemented in V1; not evaluated"
            CapabilityId.BATTERY_OPTIMIZATION_EXEMPTION -> if (reader.batteryOptimizationIgnored())
                CapabilityStatus.GRANTED to "App is exempt from battery optimization"
            else CapabilityStatus.DENIED to "App is subject to battery optimization (exemption is optional)"
            CapabilityId.BACKGROUND_EXECUTION -> when (reader.backgroundRestricted()) {
                true -> CapabilityStatus.DENIED to "Background restriction is enabled for this app"
                false -> CapabilityStatus.GRANTED to
                    "No background restriction flag is set; WorkManager execution remains best-effort"
                null -> CapabilityStatus.UNAVAILABLE to
                    "Background-restriction state is not exposed before Android 9"
            }
            CapabilityId.SAF_FOLDER_ACCESS -> inspectSaf(request.targetId)
            CapabilityId.MEDIASTORE_ACCESS -> inspectMedia(request.targetId)
            CapabilityId.USB_CONNECTION_OBSERVATION ->
                CapabilityStatus.UNAVAILABLE to "Not verified on a tested device; see the USB diagnostics"
            CapabilityId.EXPERIMENTAL_USB_MODE ->
                CapabilityStatus.UNAVAILABLE to "Experimental hidden USB_STATE broadcast; device-dependent and not verified"
            CapabilityId.PACKAGE_LABEL_LOOKUP -> if (reader.sdkInt < 30)
                CapabilityStatus.GRANTED to "No package-visibility restriction before Android 11"
            else CapabilityStatus.LIMITED to "Package visibility limits label lookup to visible packages"
        }
        return CapabilityResult(request.capability, status, checkedAtEpochMillis, request.targetId, details)
    }

    private suspend fun inspectSaf(targetId: String?): Pair<CapabilityStatus, String> {
        if (targetId == null) return CapabilityStatus.UNAVAILABLE to "Target id is required"
        val target = resolveTarget(targetId)
            ?: return CapabilityStatus.UNAVAILABLE to "Target is not among the saved scan targets"
        if (target.type != ScanTargetType.SAF_FOLDER)
            return CapabilityStatus.UNAVAILABLE to "Target is not a SAF folder"
        return if (reader.hasPersistedReadGrant(requireNotNull(target.uri)))
            CapabilityStatus.GRANTED to "Persisted read grant present; folder reachability is verified by the scan"
        else CapabilityStatus.DENIED to "No persisted read grant for this folder"
    }

    private suspend fun inspectMedia(targetId: String?): Pair<CapabilityStatus, String> {
        if (targetId == null) return CapabilityStatus.UNAVAILABLE to "Target id is required"
        val target = resolveTarget(targetId)
            ?: return CapabilityStatus.UNAVAILABLE to "Target is not among the saved scan targets"
        return when (target.type) {
            ScanTargetType.SAF_FOLDER -> CapabilityStatus.UNAVAILABLE to "Target is not a MediaStore collection"
            ScanTargetType.MEDIASTORE_FILES ->
                CapabilityStatus.UNSUPPORTED to "MediaStore.Files is not supported in V1; use a SAF folder"
            else -> when (reader.mediaAccess(target.type)) {
                MediaAccess.FULL -> CapabilityStatus.GRANTED to "Full media access"
                MediaAccess.PARTIAL -> CapabilityStatus.LIMITED to "Partial (user-selected) media access"
                MediaAccess.DENIED -> CapabilityStatus.DENIED to "Media permission denied"
                MediaAccess.NOT_DECLARED ->
                    CapabilityStatus.DENIED to "Media read permission is not declared in the manifest"
            }
        }
    }
}
