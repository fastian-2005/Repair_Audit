package com.alpha.repairaudit.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RepairAuditRouteTest {

    @Test
    fun allRequiredRoutePatterns_areDefined() {
        assertEquals("welcome", RepairAuditRoute.Welcome.route)
        assertEquals("onboarding", RepairAuditRoute.Onboarding.route)
        assertEquals("authentication?mode={mode}", RepairAuditRoute.Authentication.route)
        assertEquals("dashboard", RepairAuditRoute.Dashboard.route)
        assertEquals("settings", RepairAuditRoute.Settings.route)
        assertEquals("repair_sessions", RepairAuditRoute.RepairSessions.route)
        assertEquals("repair_sessions/{sessionId}", RepairAuditRoute.RepairSessionDetail.route)
        assertEquals("timeline?sessionId={sessionId}", RepairAuditRoute.Timeline.route)
        assertEquals("reports?sessionId={sessionId}", RepairAuditRoute.Reports.route)
        assertEquals("saf_folders", RepairAuditRoute.SafFolders.route)
        assertEquals("mediastore_access", RepairAuditRoute.MediaStoreAccess.route)
        assertEquals("capabilities", RepairAuditRoute.Capabilities.route)
        assertEquals("usage_access", RepairAuditRoute.UsageAccess.route)
        assertEquals("permission_readiness", RepairAuditRoute.PermissionReadiness.route)
        assertEquals("pre_repair_checklist", RepairAuditRoute.PreRepairChecklist.route)
        assertEquals("credential_reset", RepairAuditRoute.CredentialReset.route)
        assertEquals("standby_settings", RepairAuditRoute.StandbySettings.route)
        assertEquals("standby_status", RepairAuditRoute.StandbyStatus.route)
        assertEquals("full_session_setup", RepairAuditRoute.FullSessionSetup.route)
        assertEquals("baseline_scan_progress/{sessionId}", RepairAuditRoute.BaselineScanProgress.route)
        assertEquals("file_changes/{sessionId}", RepairAuditRoute.FileChanges.route)
        assertEquals("monitoring_health?sessionId={sessionId}", RepairAuditRoute.MonitoringHealth.route)
        assertEquals(
            "evidence_detail?sessionId={sessionId}&findingId={findingId}&evidenceId={evidenceId}&baselineScanId={baselineScanId}&comparisonScanId={comparisonScanId}",
            RepairAuditRoute.EvidenceDetail.route
        )
    }

    @Test
    fun createRoute_buildsValidParameterizedRoutes() {
        assertEquals(
            "authentication?mode=SETUP",
            RepairAuditRoute.Authentication.createRoute(AuthMode.SETUP)
        )
        assertEquals(
            "authentication?mode=UNLOCK",
            RepairAuditRoute.Authentication.createRoute(AuthMode.UNLOCK)
        )
        assertEquals(
            "repair_sessions/session%2042",
            RepairAuditRoute.RepairSessionDetail.createRoute("session 42")
        )
        assertEquals(
            "baseline_scan_progress/session%2042",
            RepairAuditRoute.BaselineScanProgress.createRoute("session 42")
        )
        assertEquals(
            "file_changes/session%2042",
            RepairAuditRoute.FileChanges.createRoute("session 42")
        )
        assertEquals("timeline", RepairAuditRoute.Timeline.createRoute())
        assertEquals("timeline?sessionId=abc-1", RepairAuditRoute.Timeline.createRoute("abc-1"))
        assertEquals("reports", RepairAuditRoute.Reports.createRoute())
        assertEquals("reports?sessionId=abc-1", RepairAuditRoute.Reports.createRoute("abc-1"))
        assertEquals("monitoring_health", RepairAuditRoute.MonitoringHealth.createRoute())
        assertEquals("monitoring_health?sessionId=abc%201", RepairAuditRoute.MonitoringHealth.createRoute("abc 1"))
        assertEquals("evidence_detail", RepairAuditRoute.EvidenceDetail.createRoute())
        assertEquals(
            "evidence_detail?sessionId=s-1&findingId=f%201&baselineScanId=b-1&comparisonScanId=c-1",
            RepairAuditRoute.EvidenceDetail.createRoute(
                sessionId = "s-1",
                findingId = "f 1",
                baselineScanId = "b-1",
                comparisonScanId = "c-1"
            )
        )
    }

    @Test
    fun repairSessionDetail_blankId_throwsIllegalArgumentException() {
        assertThrows(IllegalArgumentException::class.java) {
            RepairAuditRoute.RepairSessionDetail.createRoute("   ")
        }
    }

    @Test
    fun authModeFromRaw_parsesCaseInsensitivelyAndFallsBackToUnlock() {
        assertEquals(AuthMode.SETUP, AuthMode.fromRaw("setup"))
        assertEquals(AuthMode.SETUP, AuthMode.fromRaw("SETUP"))
        assertEquals(AuthMode.UNLOCK, AuthMode.fromRaw("unlock"))
        assertEquals(AuthMode.UNLOCK, AuthMode.fromRaw(null))
        assertEquals(AuthMode.UNLOCK, AuthMode.fromRaw("unknown"))
    }

    @Test
    fun shouldShowBottomBar_returnsTrueOnlyForTopLevelAuthenticatedRoutes() {
        assertTrue(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.Dashboard.route))
        assertTrue(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.RepairSessions.route))
        assertTrue(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.Timeline.route))
        assertTrue(RepairAuditRoute.shouldShowBottomBar("timeline?sessionId=123"))
        assertTrue(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.Reports.route))
        assertTrue(RepairAuditRoute.shouldShowBottomBar("reports?sessionId=123"))
        assertTrue(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.Settings.route))

        assertFalse(RepairAuditRoute.shouldShowBottomBar(null))
        assertFalse(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.Welcome.route))
        assertFalse(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.Onboarding.route))
        assertFalse(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.Authentication.route))
        assertFalse(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.RepairSessionDetail.route))
        assertFalse(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.SafFolders.route))
        assertFalse(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.MediaStoreAccess.route))
        assertFalse(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.Capabilities.route))
        assertFalse(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.UsageAccess.route))
        assertFalse(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.PermissionReadiness.route))
        assertFalse(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.PreRepairChecklist.route))
        assertFalse(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.CredentialReset.route))
        assertFalse(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.StandbySettings.route))
        assertFalse(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.StandbyStatus.route))
        assertFalse(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.FullSessionSetup.route))
        assertFalse(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.MonitoringHealth.route))
        assertFalse(RepairAuditRoute.shouldShowBottomBar("monitoring_health?sessionId=123"))
        assertFalse(RepairAuditRoute.shouldShowBottomBar(RepairAuditRoute.EvidenceDetail.route))
        assertFalse(RepairAuditRoute.shouldShowBottomBar("evidence_detail?sessionId=123&findingId=f-1"))
    }

    @Test
    fun requiresUnlockedAuth_protectsOwnerScreensAndAllowsPreAuthRoutes() {
        assertFalse(RepairAuditRoute.requiresUnlockedAuth(null))
        assertFalse(RepairAuditRoute.requiresUnlockedAuth(RepairAuditRoute.Welcome.route))
        assertFalse(RepairAuditRoute.requiresUnlockedAuth(RepairAuditRoute.Onboarding.route))
        assertFalse(RepairAuditRoute.requiresUnlockedAuth(RepairAuditRoute.Authentication.route))
        assertFalse(RepairAuditRoute.requiresUnlockedAuth("authentication?mode=UNLOCK"))

        assertTrue(RepairAuditRoute.requiresUnlockedAuth(RepairAuditRoute.Dashboard.route))
        assertTrue(RepairAuditRoute.requiresUnlockedAuth(RepairAuditRoute.RepairSessions.route))
        assertTrue(RepairAuditRoute.requiresUnlockedAuth(RepairAuditRoute.RepairSessionDetail.route))
        assertTrue(RepairAuditRoute.requiresUnlockedAuth("timeline?sessionId=123"))
        assertTrue(RepairAuditRoute.requiresUnlockedAuth("reports?sessionId=123"))
        assertTrue(RepairAuditRoute.requiresUnlockedAuth(RepairAuditRoute.Settings.route))
        assertTrue(RepairAuditRoute.requiresUnlockedAuth(RepairAuditRoute.CredentialReset.route))
        assertTrue(RepairAuditRoute.requiresUnlockedAuth(RepairAuditRoute.PreRepairChecklist.route))
        assertTrue(RepairAuditRoute.requiresUnlockedAuth(RepairAuditRoute.PermissionReadiness.route))
        assertTrue(RepairAuditRoute.requiresUnlockedAuth(RepairAuditRoute.StandbySettings.route))
        assertTrue(RepairAuditRoute.requiresUnlockedAuth(RepairAuditRoute.StandbyStatus.route))
        assertTrue(RepairAuditRoute.requiresUnlockedAuth(RepairAuditRoute.FullSessionSetup.route))
        assertTrue(RepairAuditRoute.requiresUnlockedAuth("monitoring_health?sessionId=123"))
        assertTrue(RepairAuditRoute.requiresUnlockedAuth(RepairAuditRoute.EvidenceDetail.route))
        assertTrue(RepairAuditRoute.requiresUnlockedAuth("evidence_detail?sessionId=123&findingId=f-1"))
    }
}
