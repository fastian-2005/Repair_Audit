package com.alpha.repairaudit.ui.components

/** Copy adapters are used only for app-generated status prose, never file names or stored data. */
fun consumerCopy(text: String): String {
    // Operational failures may contain vendor or exception details after the colon.
    if (Regex("(?i)^(?:failed\\b|unable\\b)|\\b(?:failed|failure|error|exception)\\b[^:\\n]*:").containsMatchIn(text)) {
        return friendlyErrorMessage()
    }
    var result = when (text) {
        "SAF Folder Scope" -> "Folders to check"
        "MediaStore & Photo Picker" -> "Photos, videos and audio"
        "Usage Access Guidance" -> "App activity access"
        "Permission Readiness" -> "Review access"
        "Pre-Repair Checklist" -> "Before handing over"
        "Capabilities & Limitations" -> "What the app can check"
        "Owner PIN Reset" -> "Reset app PIN"
        "Standby Settings" -> "Background check settings"
        "Standby Status" -> "Recent background checks"
        "Full Session Setup" -> "Start repair check"
        "Baseline Scan Progress" -> "Checking your files"
        "File Changes & Duplicates" -> "File changes"
        "Monitoring Health" -> "Check status"
        "Evidence Details" -> "Change details"
        "Foreground App Transitions" -> "Apps opened"
        "Lightweight Standby" -> "Background checks"
        "Session" -> "Repair check"
        "Standby" -> "Background checks"
        "Session Timeline" -> "Activity during repair"
        "Session History" -> "Past repair checks"
        "Monitoring is currently INACTIVE; activity is not being observed." ->
            "Checks are off. Phone activity is not being recorded."
        "SAF Monitored Folder", "SAF Monitored Folders" -> "Selected folders"
        "Foreground Service Monitoring" -> "Continuous background checks"
        "Privileged USB / MTP Transfer Details" -> "Files copied by cable"
        "Usage Access (App Activity)" -> "Apps opened"
        "MediaStore & Photo Access" -> "Photos, videos and audio"
        "Session Notifications" -> "Repair alerts"
        "Battery Optimization Exemption" -> "Battery restrictions"
        "Background WorkManager Execution" -> "Background checks"
        "USB Connection Signal Observation" -> "USB connections"
        "App Label Lookup" -> "App names"
        "V1 standby intentionally uses WorkManager only and does not start a foreground service." ->
            "Background checks run occasionally. They are not continuous."
        "Continuous real-time background polling is not used in V1 lightweight standby." ->
            "Activity between background checks may be missed."
        "Standard unprivileged Android apps cannot inspect individual file identities transferred over USB/MTP." ->
            "Your phone does not tell this app which files were copied through a cable."
        "Only public USB attach/detach and state signals can be logged." ->
            "Available connection records do not confirm that files were copied."
        "USB attach/detach signals can be logged (exact MTP file names remain unavailable)." ->
            "Connections may be recorded. The app cannot confirm which files were copied."
        "Capturing a complete selected-scope SHA-256 baseline. Monitoring has not started." ->
            "Checking your selected files before repair. Monitoring starts only after this check finishes."
        "The complete baseline is saved. The session is transitioning to active full-mode monitoring." ->
            "Your starting record is saved. Monitoring is starting."
        "Full-mode monitoring is active for this session's frozen targets and watched apps. Finish the session after the device returns from repair." ->
            "Your repair check is running. Finish it when your phone comes back."
        "The repair session is active, but one or more collectors reported a system pause, interruption, or manual-resume notice." ->
            "Your repair check needs attention. Some checks may be paused; review access or finish when your phone comes back."
        "Ongoing collection has stopped. Full mode remains held until the final file scan and report generation finish." ->
            "Checking your files again and preparing your report."
        "Final inventory scan and audit report are saved. Pre-session Lightweight Standby preferences have been reconciled." ->
            "Your report is ready. Review changes and anything the app could not check."
        "Advanced details", "Advanced check details", "Advanced activity details",
        "Advanced USB details", "Advanced access details", "Advanced folder details",
        "Advanced file details", "Advanced diagnostics", "Advanced exports and saved copies" ->
            "More information"
        "App details" -> "App information"
        "Detailed check status" -> "What was checked"
        "Check delays" -> "Late checks"
        "Missed activity details" -> "Missed checks"
        else -> text
    }
    // Remove record references before translating their labels.
    result = result
        .replace(Regex("(?i)\\b(?:session|scan|report|finding|target|record|item|event)\\s*(?:id|identifier)\\s*[:=]?\\s*[a-z0-9_-]+"), "")
        .replace(Regex("(?i)\\b(?:session|scan|report|finding|target|record|item|event)[-_][a-z0-9_-]+\\b"), "")
        .replace(Regex("\\b\\d{12,}\\b"), "")
    val terms = listOf(
        "Usage Stats Collector" to "Apps opened", "USB Signal Collector" to "Cable connections",
        "File Scan Collector" to "File checks", "Monitoring Controller" to "Repair check",
        "evidence" to "information", "Evidence" to "Information",
        "heuristics" to "comparisons", "heuristic" to "comparison",
        "selected scope" to "selected items", "selected-scope" to "selected items",
        "unobservable" to "not recorded", "reconstructed" to "recovered",
        "reconcile" to "review", "reconciled" to "restored",
        "frozen targets" to "chosen folders", "targets" to "selected items",
        "hashes" to "file checks", "hashed" to "checked",
        "app lifecycle" to "apps opened or left", "resumed" to "opened", "paused" to "left",
        "stopped" to "closed", "screen interactive" to "screen turned on",
        "screen non-interactive" to "screen turned off",
        "inferred" to "possible", "observed" to "recorded",
        "unavailable" to "not available", "monitoring gaps" to "missed checks",
        "evidence" to "information", "capability" to "access check",
        "repair session" to "repair check", "session" to "repair check",
        "app records" to "app activity", "snapshot" to "saved check",
        "inventory" to "files", "timestamps" to "times", "timestamp" to "time",
        "manual resume" to "continue", "capabilities" to "what can be checked",
        "File Integrity" to "File changes", "Monitoring Coverage" to "What was checked",
        "USB Signals" to "USB Connection", "Moved to Foreground" to "App opened",
        "Moved to Background" to "App closed or left", "Foreground" to "App opened",
        "Standby" to "Background checks",
        "SHA-256" to "file comparison", "cryptographic" to "protected", "MediaStore" to "media library",
        "Storage Access Framework" to "Android folder picker", "SAF" to "folder access",
        "WorkManager" to "Android scheduling", "Keyguard" to "phone lock", "keyguard" to "phone lock",
        "foreground app transitions" to "apps opened", "Foreground App Transitions" to "Apps opened",
        "Lightweight Standby" to "Background checks", "Full Repair Session" to "Repair check",
        "full-mode" to "repair", "baseline" to "starting check", "Baseline" to "Starting check",
        "enumeration" to "folder check", "Enumerate" to "Check folder", "persisted URI permissions" to "saved folder access",
        "collector" to "check", "Collector" to "Check", "evidence chain" to "report integrity",
        "WorkManager" to "background checks", "MediaStore" to "media library",
        "MTP" to "USB file sharing", "PTP" to "USB photo sharing", "ADB" to "phone connection",
        "Doze" to "battery saving mode", "UsageStats" to "app activity",
        "URI" to "folder link", "SHA-256" to "file check",
        "Android's folder picker" to "folder chooser", "Android’s folder picker" to "folder chooser",
        "Android Settings" to "phone settings", "Usage Access" to "app activity access",
        "Android" to "your phone",
        "USB" to "cable",
        "Usage Stats" to "app activity",
        "inventory scan" to "file check", "Inventory Scan" to "File check",
        "monitoring gap" to "missed check", "Monitoring Gap" to "Missed check",
        "collector" to "check", "Collector" to "Check",
        "fingerprint" to "file check", "Fingerprint" to "File check",
        "integrity" to "changes", "Integrity" to "Changes",
        "health" to "status", "Health" to "Status",
        "scheduling" to "check timing", "Scheduling" to "Check timing",
        "coverage" to "what was checked", "Coverage" to "What was checked",
        "scan" to "check", "Scan" to "Check",
        "foreground service" to "background check", "Foreground Service" to "background check",
        "API" to "phone feature", "MIME" to "file type",
        "cryptographic hash" to "file check", "hash" to "file check",
        "package name" to "app name", "package" to "app",
        "baseline" to "starting check", "Baseline" to "Starting check",
        "monitoring" to "checking", "Monitoring" to "Checking",
        "permission" to "access", "Permission" to "Access",
        "enumeration" to "folder check", "provider" to "storage",
        "diagnostic" to "check", "Diagnostic" to "Check",
        "technical" to "extra", "Technical" to "Extra",
        "identifier" to "name", "Identifier" to "Name",
        "PARTIAL" to "Some items could not be checked", "GRANTED" to "Allowed", "DENIED" to "Not allowed")
    terms.sortedByDescending { it.first.length }.forEach { (before, after) ->
        result = result.replace(Regex("(?i)\\b${Regex.escape(before)}\\b"), after)
    }
    val lowerResult = result.lowercase()
    if (listOf(
            "exception", "java.", "stack trace", "content://", "file://",
            "sha-256", "sha256", "workmanager", "mediastore", "mtp", "ptp", "adb",
            "database", "query failed", "api level", "package name", "technical record"
        ).any(lowerResult::contains)
    ) return friendlyErrorMessage()
    if (Regex("\\b[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+\\b").containsMatchIn(result) ||
        Regex("(?i)\\b(database|sql|appops|datastore|worker|checkpoint|digest|exception|stack|sdk|epoch|opcode|checksum|enumerat\\w*|persist\\w*|heuristic\\w*|telemetry)\\b").containsMatchIn(result)) {
        return "Some information could not be checked. Review access and try again."
    }
    return result
        .replace(Regex("(?i)\\b(?:content|file)://\\S+"), "selected folder")
        .replace(Regex("(?i)\\b[a-f0-9]{32,}\\b"), "")
        .replace(Regex("(?i)\\b(?:[a-z][a-z0-9_]*\\.){1,}[a-z0-9_.]+\\b"), "app")
        .replace(Regex("(?i)\\b(?:session|scan|report|finding|target|record)\\s*id\\s*[:=]?\\s*[a-z0-9_-]+"), "")
        .replace(Regex("(?i)\\b(?:session|scan|report|finding|target|record)\\s+[a-z0-9_-]{6,}\\b"), "")
        .replace(Regex("(?i)\\b(?:session|scan|report|finding|target|record)[-_][a-z0-9_-]{3,}\\b"), "")
        .replace(Regex("(?i)\\b[0-9a-f]{8}-[0-9a-f-]{20,}\\b"), "")
        .replace(Regex("(?i)[a-z]:\\\\(?:[^\\\\\\s]+\\\\)*[^\\\\\\s]*"), "selected folder")
        .replace(Regex("(?i)/storage/[^\\s]+"), "selected folder")
        .replace(Regex("(?i)/data/[^\\s]+"), "selected folder")
        .replace(Regex("(?<!\\w)/(?:[^/\\s]+/){2,}[^/\\s]*"), "selected folder")
        .replace(
            Regex("\\b(?:SUCCESS|FAILED|ERROR|GRANTED|DENIED|REVOKED|PARTIAL|UNKNOWN|UNAVAILABLE|UNSUPPORTED|ACTIVE|INACTIVE|INTERRUPTED|OBSERVED|INFERRED|CANCELLED|CANCELED|NOT_CHECKED|NOT_EVALUATED|MANUAL_RESUME_REQUIRED)\\b"),
            "check result"
        )
        .replace(Regex("\\s{2,}"), " ")
        .trim()
}
fun friendlyStatus(value: String): String = when (value) {
    "FULL_REPAIR_SESSION" -> "Repair check"
    "LIGHTWEIGHT_STANDBY" -> "Background checks"
    "INACTIVE", "STOPPED", "DISABLED" -> "Off"
    "GRANTED", "ENABLED" -> "Allowed"
    "DENIED" -> "Access needed"
    "REVOKED", "PERMISSION_REVOKED" -> "Access was removed"
    "UNAVAILABLE", "UNSUPPORTED" -> "Could not check"
    "LIMITED", "PARTIAL" -> "Some items could not be checked"
    "PENDING", "PREPARING", "READY" -> "Getting ready"
    "ACTIVE", "RUNNING" -> "Checking"
    "INTERRUPTED", "MANUAL_RESUME_REQUIRED", "PAUSED_BY_SYSTEM", "RECOVERY_PENDING" -> "Needs your attention"
    "AWAITING_FINAL_SCAN" -> "Finishing your check"
    "COMPLETED" -> "Finished"
    "FAILED", "ERROR", "CLOUD_ITEM_OFFLINE", "PROVIDER_UNAVAILABLE", "READ_ERROR" -> "Could not finish"
    "OBSERVED" -> "Recorded"
    "INFERRED" -> "Possible change"
    "ACCESSIBLE", "READABLE", "SUCCESS", "PASSED", "COMPLETE" -> "Checked"
    "RECOVERED" -> "Checks restored"
    "CANCELLED", "CANCELED", "SKIPPED" -> "Not run"
    "PERMISSION_MISSING" -> "Access needed"
    "UNKNOWN", "NOT_CHECKED", "NOT_EVALUATED" -> "Not checked"
    else -> "Check needed"
}

fun friendlyAppName(appName: String?, packageName: String? = null): String {
    val candidate = appName?.trim().orEmpty()
    if (candidate.isNotEmpty() &&
        !candidate.contains(Regex("://|[/\\\\]|[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")) &&
        !candidate.matches(Regex("(?i)[a-f0-9]{32,}|[0-9a-f]{8}-[0-9a-f-]{27,}"))) {
        return candidate
    }
    val fallback = packageName?.trim().orEmpty()
    return if (fallback == "android" || fallback.startsWith("com.android.")) "Phone system" else "App"
}

/** Explains the existing saved-copy check without exposing its implementation. */
fun savedCopyCheck(status: com.alpha.repairaudit.core.model.VerificationStatus): String = when (status) {
    com.alpha.repairaudit.core.model.VerificationStatus.VERIFIED -> "Saved copy checked; it matches the report."
    com.alpha.repairaudit.core.model.VerificationStatus.FAILED -> "This saved copy does not match the report. Save it again."
    com.alpha.repairaudit.core.model.VerificationStatus.UNAVAILABLE -> "The saved copy could not be checked."
    com.alpha.repairaudit.core.model.VerificationStatus.NOT_PERFORMED -> "The saved copy has not been checked."
}

fun friendlyErrorMessage(): String =
    "We couldn't finish this check. Make sure the selected items are available, then try again."

fun friendlyLocation(value: String): String {
    val cleaned = value.trim()
    if (cleaned.isBlank()) return "Selected location"
    if (cleaned.contains("://")) return "Selected folder"
    if (Regex("(?i)\\btarget[-_][a-z0-9_-]+\\b|\\b[0-9a-f]{8}-[0-9a-f-]{27,}\\b|\\b[a-f0-9]{32,}\\b").containsMatchIn(cleaned)) {
        return "Selected folder"
    }
    val name = cleaned
        .replace(Regex("(?i)^.*?/storage/emulated/\\d+/?"), "")
        .replace(Regex("(?i)^.*?/storage/[^/]+/?"), "")
        .replace(Regex("(?i)^.*?/"), "")
        .replace(Regex("(?i)^.*\\\\"), "")
        .replace("primary:", "", ignoreCase = true)
        .trim()
    return name.ifBlank { "Selected folder" }
}


/** Labels for presentation only; the underlying permission requests stay unchanged. */
fun capabilityName(id: com.alpha.repairaudit.core.model.CapabilityId): String = when (id) {
    com.alpha.repairaudit.core.model.CapabilityId.USAGE_ACCESS -> "Apps opened"
    com.alpha.repairaudit.core.model.CapabilityId.POST_NOTIFICATIONS -> "Alerts"
    com.alpha.repairaudit.core.model.CapabilityId.FOREGROUND_SERVICE_START -> "Continuous checks"
    com.alpha.repairaudit.core.model.CapabilityId.BATTERY_OPTIMIZATION_EXEMPTION -> "Battery saving"
    com.alpha.repairaudit.core.model.CapabilityId.BACKGROUND_EXECUTION -> "Background checks"
    com.alpha.repairaudit.core.model.CapabilityId.SAF_FOLDER_ACCESS -> "Chosen folder"
    com.alpha.repairaudit.core.model.CapabilityId.MEDIASTORE_ACCESS -> "Photos, videos and audio"
    com.alpha.repairaudit.core.model.CapabilityId.USB_CONNECTION_OBSERVATION -> "Cable connections"
    com.alpha.repairaudit.core.model.CapabilityId.EXPERIMENTAL_USB_MODE -> "Cable file sharing"
    com.alpha.repairaudit.core.model.CapabilityId.PACKAGE_LABEL_LOOKUP -> "App names"
}

fun activityName(type: com.alpha.repairaudit.core.model.AppActivityType): String = when (type) {
    com.alpha.repairaudit.core.model.AppActivityType.FOREGROUND,
    com.alpha.repairaudit.core.model.AppActivityType.RESUMED -> "App opened"
    com.alpha.repairaudit.core.model.AppActivityType.BACKGROUND,
    com.alpha.repairaudit.core.model.AppActivityType.PAUSED -> "App left"
    com.alpha.repairaudit.core.model.AppActivityType.STOPPED -> "App closed"
    com.alpha.repairaudit.core.model.AppActivityType.SCREEN_INTERACTIVE -> "Screen turned on"
    com.alpha.repairaudit.core.model.AppActivityType.SCREEN_NON_INTERACTIVE -> "Screen turned off"
    com.alpha.repairaudit.core.model.AppActivityType.KEYGUARD_SHOWN -> "Phone locked"
    com.alpha.repairaudit.core.model.AppActivityType.KEYGUARD_HIDDEN -> "Phone unlocked"
    com.alpha.repairaudit.core.model.AppActivityType.OTHER -> "App activity"
}

fun findingDescription(type: com.alpha.repairaudit.core.model.FileChangeType): String = when (type) {
    com.alpha.repairaudit.core.model.FileChangeType.ADDED -> "This file appeared between checks. The app cannot tell who added it or exactly when."
    com.alpha.repairaudit.core.model.FileChangeType.REMOVED -> "This file was not found in the later check. The app cannot tell who removed it or exactly when."
    com.alpha.repairaudit.core.model.FileChangeType.MODIFIED -> "This file or its details changed between checks. The app cannot tell who changed it or exactly when."
    com.alpha.repairaudit.core.model.FileChangeType.LIKELY_MOVED_OR_RENAMED -> "A matching file was found with a different name or in another folder. It may have been moved or renamed."
    com.alpha.repairaudit.core.model.FileChangeType.DUPLICATE -> "These files have matching contents."
    com.alpha.repairaudit.core.model.FileChangeType.UNAVAILABLE -> "Some files could not be checked. They are not counted as deleted."
}

/** Keeps real names readable without displaying generated record references or locations. */
fun friendlyFileName(value: String?): String {
    val name = value?.trim().orEmpty()
    if (name.isBlank()) return "Unnamed file"
    if (name.contains("SHA-256", true) || name.contains("sha256", true)) return "Matching files"
    if (name.contains("://") || name.contains('/') || name.contains('\\')) return friendlyLocation(name)
    if (name.matches(Regex("(?i)[a-f0-9]{32,}|[0-9a-f]{8}-[0-9a-f-]{27,}")) ||
        name.matches(Regex("(?i)(session|scan|finding|target|report|item)[-_].+"))) return "Selected item"
    return name
}

fun capabilityCopy(id: String): Pair<String, String>? = when (id) {
    "saf_folders" -> "Folders you choose" to "Compare selected files before and after repair."
    "mediastore_collections" -> "Photos, videos and audio" to "Check the media you allow. Selected-only access may miss other files."
    "foreground_app_activity" -> "Apps opened" to "See which apps were opened when activity access is allowed. Activity inside apps stays private."
    "device_usb_signals" -> "Screen and cable connections" to "See available screen, lock and cable connection records. A connection does not confirm a file copy."
    "coverage_and_gaps" -> "Anything the app could not check" to "Reports show interrupted checks, missing access and incomplete results."
    "private_app_files" -> "Private app data" to "Android prevents access to private files inside other apps."
    "file_open_events" -> "Files that were only viewed" to "Opening or viewing a file without changing it may leave no detectable change."
    "usb_mtp_identities" -> "Files copied by cable" to "A sharing mode may be noticed, but the app cannot confirm which files were copied."
    "outside_selected_scope" -> "Files you have not selected" to "Only selected files and folders with access can be checked."
    "standby_and_unlocked_limits" -> "Missed activity and an unlocked phone" to "Background checks may be delayed. The app cannot prevent someone using your unlocked phone."
    else -> null
}
