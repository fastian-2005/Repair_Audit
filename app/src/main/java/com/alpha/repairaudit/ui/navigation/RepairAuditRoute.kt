package com.alpha.repairaudit.ui.navigation

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Auth screen entry mode.
 */
enum class AuthMode {
    SETUP,
    UNLOCK;

    companion object {
        fun fromRaw(raw: String?): AuthMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: UNLOCK
    }
}

/**
 * Canonical Jetpack Compose Navigation routes for Repair Audit.
 */
sealed class RepairAuditRoute(val route: String) {

    data object Welcome : RepairAuditRoute(ROUTE_WELCOME)

    data object Onboarding : RepairAuditRoute(ROUTE_ONBOARDING)

    data object Authentication : RepairAuditRoute(ROUTE_AUTHENTICATION_PATTERN) {
        const val ARG_MODE = "mode"

        fun createRoute(mode: AuthMode = AuthMode.UNLOCK): String =
            "$ROUTE_AUTHENTICATION?$ARG_MODE=${mode.name}"
    }

    data object Dashboard : RepairAuditRoute(ROUTE_DASHBOARD)

    data object Settings : RepairAuditRoute(ROUTE_SETTINGS)

    data object RepairSessions : RepairAuditRoute(ROUTE_REPAIR_SESSIONS)

    data object RepairSessionDetail : RepairAuditRoute(ROUTE_REPAIR_SESSION_DETAIL_PATTERN) {
        const val ARG_SESSION_ID = "sessionId"

        fun createRoute(sessionId: String): String {
            require(sessionId.isNotBlank()) { "sessionId must not be blank" }
            return "$ROUTE_REPAIR_SESSIONS/${encodePathSegment(sessionId)}"
        }
    }

    data object Timeline : RepairAuditRoute(ROUTE_TIMELINE_PATTERN) {
        const val ARG_SESSION_ID = "sessionId"

        fun createRoute(sessionId: String? = null): String =
            if (sessionId.isNullOrBlank()) {
                ROUTE_TIMELINE
            } else {
                "$ROUTE_TIMELINE?$ARG_SESSION_ID=${encodePathSegment(sessionId)}"
            }
    }

    data object Reports : RepairAuditRoute(ROUTE_REPORTS_PATTERN) {
        const val ARG_SESSION_ID = "sessionId"

        fun createRoute(sessionId: String? = null): String =
            if (sessionId.isNullOrBlank()) {
                ROUTE_REPORTS
            } else {
                "$ROUTE_REPORTS?$ARG_SESSION_ID=${encodePathSegment(sessionId)}"
            }
    }

    data object SafFolders : RepairAuditRoute(ROUTE_SAF_FOLDERS)

    data object MediaStoreAccess : RepairAuditRoute(ROUTE_MEDIASTORE_ACCESS)

    data object Capabilities : RepairAuditRoute(ROUTE_CAPABILITIES)

    data object UsageAccess : RepairAuditRoute(ROUTE_USAGE_ACCESS)

    data object PermissionReadiness : RepairAuditRoute(ROUTE_PERMISSION_READINESS)

    data object PreRepairChecklist : RepairAuditRoute(ROUTE_PRE_REPAIR_CHECKLIST)

    data object CredentialReset : RepairAuditRoute(ROUTE_CREDENTIAL_RESET)

    data object StandbySettings : RepairAuditRoute(ROUTE_STANDBY_SETTINGS)

    data object StandbyStatus : RepairAuditRoute(ROUTE_STANDBY_STATUS)

    data object FullSessionSetup : RepairAuditRoute(ROUTE_FULL_SESSION_SETUP)

    data object BaselineScanProgress : RepairAuditRoute(ROUTE_BASELINE_SCAN_PROGRESS_PATTERN) {
        const val ARG_SESSION_ID = "sessionId"

        fun createRoute(sessionId: String): String {
            require(sessionId.isNotBlank()) { "sessionId must not be blank" }
            return "$ROUTE_BASELINE_SCAN_PROGRESS/${encodePathSegment(sessionId)}"
        }
    }

    data object FileChanges : RepairAuditRoute(ROUTE_FILE_CHANGES_PATTERN) {
        const val ARG_SESSION_ID = "sessionId"

        fun createRoute(sessionId: String): String {
            require(sessionId.isNotBlank()) { "sessionId must not be blank" }
            return "$ROUTE_FILE_CHANGES/${encodePathSegment(sessionId)}"
        }
    }

    data object MonitoringHealth : RepairAuditRoute(ROUTE_MONITORING_HEALTH_PATTERN) {
        const val ARG_SESSION_ID = "sessionId"

        fun createRoute(sessionId: String? = null): String =
            if (sessionId.isNullOrBlank()) {
                ROUTE_MONITORING_HEALTH
            } else {
                "$ROUTE_MONITORING_HEALTH?$ARG_SESSION_ID=${encodePathSegment(sessionId)}"
            }
    }

    data object EvidenceDetail : RepairAuditRoute(ROUTE_EVIDENCE_DETAIL_PATTERN) {
        const val ARG_SESSION_ID = "sessionId"
        const val ARG_FINDING_ID = "findingId"
        const val ARG_EVIDENCE_ID = "evidenceId"
        const val ARG_BASELINE_SCAN_ID = "baselineScanId"
        const val ARG_COMPARISON_SCAN_ID = "comparisonScanId"

        fun createRoute(
            sessionId: String? = null,
            findingId: String? = null,
            evidenceId: String? = null,
            baselineScanId: String? = null,
            comparisonScanId: String? = null
        ): String {
            val params = buildList {
                sessionId?.takeIf { it.isNotBlank() }?.let { add("$ARG_SESSION_ID=${encodePathSegment(it)}") }
                findingId?.takeIf { it.isNotBlank() }?.let { add("$ARG_FINDING_ID=${encodePathSegment(it)}") }
                evidenceId?.takeIf { it.isNotBlank() }?.let { add("$ARG_EVIDENCE_ID=${encodePathSegment(it)}") }
                baselineScanId?.takeIf { it.isNotBlank() }?.let { add("$ARG_BASELINE_SCAN_ID=${encodePathSegment(it)}") }
                comparisonScanId?.takeIf { it.isNotBlank() }?.let { add("$ARG_COMPARISON_SCAN_ID=${encodePathSegment(it)}") }
            }
            return if (params.isEmpty()) {
                ROUTE_EVIDENCE_DETAIL
            } else {
                "$ROUTE_EVIDENCE_DETAIL?${params.joinToString("&")}"
            }
        }
    }

    companion object {
        const val ROUTE_WELCOME = "welcome"
        const val ROUTE_ONBOARDING = "onboarding"
        const val ROUTE_AUTHENTICATION = "authentication"
        const val ROUTE_AUTHENTICATION_PATTERN = "authentication?mode={mode}"
        const val ROUTE_DASHBOARD = "dashboard"
        const val ROUTE_SETTINGS = "settings"
        const val ROUTE_REPAIR_SESSIONS = "repair_sessions"
        const val ROUTE_REPAIR_SESSION_DETAIL_PATTERN = "repair_sessions/{sessionId}"
        const val ROUTE_TIMELINE = "timeline"
        const val ROUTE_TIMELINE_PATTERN = "timeline?sessionId={sessionId}"
        const val ROUTE_REPORTS = "reports"
        const val ROUTE_REPORTS_PATTERN = "reports?sessionId={sessionId}"
        const val ROUTE_SAF_FOLDERS = "saf_folders"
        const val ROUTE_MEDIASTORE_ACCESS = "mediastore_access"
        const val ROUTE_CAPABILITIES = "capabilities"
        const val ROUTE_USAGE_ACCESS = "usage_access"
        const val ROUTE_PERMISSION_READINESS = "permission_readiness"
        const val ROUTE_PRE_REPAIR_CHECKLIST = "pre_repair_checklist"
        const val ROUTE_CREDENTIAL_RESET = "credential_reset"
        const val ROUTE_STANDBY_SETTINGS = "standby_settings"
        const val ROUTE_STANDBY_STATUS = "standby_status"
        const val ROUTE_FULL_SESSION_SETUP = "full_session_setup"
        const val ROUTE_BASELINE_SCAN_PROGRESS = "baseline_scan_progress"
        const val ROUTE_BASELINE_SCAN_PROGRESS_PATTERN = "baseline_scan_progress/{sessionId}"
        const val ROUTE_FILE_CHANGES = "file_changes"
        const val ROUTE_FILE_CHANGES_PATTERN = "file_changes/{sessionId}"
        const val ROUTE_MONITORING_HEALTH = "monitoring_health"
        const val ROUTE_MONITORING_HEALTH_PATTERN = "monitoring_health?sessionId={sessionId}"
        const val ROUTE_EVIDENCE_DETAIL = "evidence_detail"
        const val ROUTE_EVIDENCE_DETAIL_PATTERN =
            "evidence_detail?sessionId={sessionId}&findingId={findingId}&evidenceId={evidenceId}&baselineScanId={baselineScanId}&comparisonScanId={comparisonScanId}"

        val topLevelRoutes: Set<String> = setOf(
            ROUTE_DASHBOARD,
            ROUTE_REPAIR_SESSIONS,
            ROUTE_TIMELINE,
            ROUTE_TIMELINE_PATTERN,
            ROUTE_REPORTS,
            ROUTE_REPORTS_PATTERN,
            ROUTE_SETTINGS
        )

        /**
         * Returns true when the given destination route belongs to the primary authenticated
         * shell and should display the bottom navigation bar.
         */
        fun shouldShowBottomBar(currentRoute: String?): Boolean {
            if (currentRoute == null) return false
            val baseRoute = currentRoute.substringBefore('?')
            return baseRoute == ROUTE_DASHBOARD ||
                baseRoute == ROUTE_REPAIR_SESSIONS ||
                baseRoute == ROUTE_TIMELINE ||
                baseRoute == ROUTE_REPORTS ||
                baseRoute == ROUTE_SETTINGS
        }

        /**
         * Returns true when the given destination contains owner-protected data or controls
         * and must remain inaccessible while the app is locked (B5.5).
         */
        fun requiresUnlockedAuth(currentRoute: String?): Boolean {
            if (currentRoute == null) return false
            val baseRoute = currentRoute.substringBefore('?')
            return baseRoute != ROUTE_WELCOME &&
                baseRoute != ROUTE_ONBOARDING &&
                baseRoute != ROUTE_AUTHENTICATION
        }

        private fun encodePathSegment(value: String): String =
            URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")
    }
}

/**
 * Primary top-level destinations surfaced in the bottom navigation bar once the user
 * has completed onboarding and passed the authentication gate.
 */
enum class TopLevelDestination(
    val baseRoute: String,
    val navigationRoute: String,
    val label: String
) {
    DASHBOARD(
        baseRoute = RepairAuditRoute.ROUTE_DASHBOARD,
        navigationRoute = RepairAuditRoute.Dashboard.route,
        label = "Dashboard"
    ),
    REPAIR_SESSIONS(
        baseRoute = RepairAuditRoute.ROUTE_REPAIR_SESSIONS,
        navigationRoute = RepairAuditRoute.RepairSessions.route,
        label = "Repair checks"
    ),
    TIMELINE(
        baseRoute = RepairAuditRoute.ROUTE_TIMELINE,
        navigationRoute = RepairAuditRoute.Timeline.createRoute(),
        label = "Activity"
    ),
    REPORTS(
        baseRoute = RepairAuditRoute.ROUTE_REPORTS,
        navigationRoute = RepairAuditRoute.Reports.createRoute(),
        label = "Reports"
    ),
    SETTINGS(
        baseRoute = RepairAuditRoute.ROUTE_SETTINGS,
        navigationRoute = RepairAuditRoute.Settings.route,
        label = "Settings"
    )
}
