package com.alpha.repairaudit.ui.capabilities

/**
 * Describes a single monitored capability or explicit platform/scope limitation.
 */
data class CapabilityDisclosureItem(
    val id: String,
    val title: String,
    val summary: String,
    val technicalReason: String,
    val isMonitorable: Boolean
)

/**
 * Complete capability and limitation dataset presented during onboarding and from Settings/Dashboard.
 */
data class CapabilityExplanationUiState(
    val canMonitorItems: List<CapabilityDisclosureItem> = defaultCanMonitorItems(),
    val cannotMonitorItems: List<CapabilityDisclosureItem> = defaultCannotMonitorItems()
) {
    companion object {
        fun defaultCanMonitorItems(): List<CapabilityDisclosureItem> = listOf(
            CapabilityDisclosureItem(
                id = "saf_folders",
                title = "User-Selected SAF Folders",
                summary = "Enumerates files, captures size and last-modified timestamps, and computes streaming SHA-256 hashes before and after repair.",
                technicalReason = "Uses Android Storage Access Framework (OpenDocumentTree) with persisted read-only tree permissions.",
                isMonitorable = true
            ),
            CapabilityDisclosureItem(
                id = "mediastore_collections",
                title = "Accessible MediaStore & Photo Picker Items",
                summary = "Scans permitted images, videos, and audio categories and tracks Photo Picker URI access lifetimes (persistable, temporary, expired, or unavailable).",
                technicalReason = "Respects Android 13+ granular media permissions and Android 14+ partial/selected visual media access.",
                isMonitorable = true
            ),
            CapabilityDisclosureItem(
                id = "foreground_app_activity",
                title = "Foreground App Transitions (with Usage Access)",
                summary = "Logs which packages entered the foreground/background during an active repair session when Usage Access is granted.",
                technicalReason = "Reads UsageStatsManager events; clearly marks coverage gaps if Usage Access is denied or revoked.",
                isMonitorable = true
            ),
            CapabilityDisclosureItem(
                id = "device_usb_signals",
                title = "Screen, Keyguard & Public USB Connection Signals",
                summary = "Records screen/unlock state changes and USB attach/detach or charging/capability broadcasts.",
                technicalReason = "Captures timeline context around physical handling without overclaiming file-transfer contents.",
                isMonitorable = true
            ),
            CapabilityDisclosureItem(
                id = "coverage_and_gaps",
                title = "Monitoring Gaps & Honest Report Coverage",
                summary = "Detects revoked permissions, delayed WorkManager standby work, or incomplete baselines and marks reports PARTIAL when scope is degraded.",
                technicalReason = "Maintains tamper-aware audit transparency rather than silently omitting missing evidence.",
                isMonitorable = true
            )
        )

        fun defaultCannotMonitorItems(): List<CapabilityDisclosureItem> = listOf(
            CapabilityDisclosureItem(
                id = "private_app_files",
                title = "Inaccessible Private App Files",
                summary = "Cannot read, list, or hash other applications' private internal storage or restricted system directories.",
                technicalReason = "Android sandboxing blocks access to /data/data/<package> and scoped app-private storage (including Android/data on modern Android).",
                isMonitorable = false
            ),
            CapabilityDisclosureItem(
                id = "file_open_events",
                title = "Unavailable File-Open or Read Events",
                summary = "Cannot detect when someone merely opens or views a file without modifying its content or metadata.",
                technicalReason = "Standard Android APIs do not provide system-wide file-open/read hooks across apps; auditing relies on before-and-after inventory and hash comparisons.",
                isMonitorable = false
            ),
            CapabilityDisclosureItem(
                id = "usb_mtp_identities",
                title = "Exact USB / MTP Transfer Identities",
                summary = "Cannot identify exact file names, paths, or contents copied over a USB/MTP cable connection.",
                technicalReason = "Unprivileged Android apps can only observe USB attachment and public state signals—not individual MTP object transfers.",
                isMonitorable = false
            ),
            CapabilityDisclosureItem(
                id = "outside_selected_scope",
                title = "Files Outside Selected & Accessible Scope",
                summary = "Cannot detect changes in folders you did not grant via SAF or media categories without granted permission.",
                technicalReason = "Audits cover only user-selected SAF folders and accessible MediaStore items; unchosen or revoked locations are excluded.",
                isMonitorable = false
            ),
            CapabilityDisclosureItem(
                id = "standby_and_unlocked_limits",
                title = "Standby & Unlocked Device Boundaries",
                summary = "Full-session file scanning does not run during Lightweight standby, and auditing cannot block physical access on an unlocked device.",
                technicalReason = "V1 standby runs WorkManager lightweight checks only (no foreground service); combine auditing with Android screen lock or Maintenance/Guest controls.",
                isMonitorable = false
            )
        )
    }
}
