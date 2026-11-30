package com.alpha.repairaudit.monitoring.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [FolderAccessStatus] property semantics.
 *
 * Key invariants:
 * - [FolderAccessStatus.Accessible] = persisted permission present AND root accessible.
 * - [FolderAccessStatus.TargetUnavailable] = persisted permission present, root NOT accessible.
 * - [FolderAccessStatus.PermissionRevoked] = no persisted permission (default), root NOT accessible.
 * - [FolderAccessStatus.Error] = unexpected failure, root NOT accessible.
 * - [FolderAccessStatus.Accessible] never implies that all descendants are readable.
 *   Descendant access is verified independently during enumeration/scanning.
 */
class SafFolderAccessStatusTest {

    @Test
    fun accessible_hasPersistedPermissionAndIsRootAccessible() {
        val status = FolderAccessStatus.Accessible
        assertTrue(status.hasPersistedPermission)
        assertTrue(status.isRootAccessible)
    }

    @Test
    fun permissionRevoked_noPersistedPermissionByDefault_notRootAccessible() {
        val status = FolderAccessStatus.PermissionRevoked("Revoked by system")
        assertFalse(status.hasPersistedPermission)
        assertFalse(status.isRootAccessible)
    }

    @Test
    fun permissionRevoked_withPersistedPermissionOverride_reportedCorrectly() {
        // e.g. permission present but provider-level denial (StorageProvider refused read)
        val status = FolderAccessStatus.PermissionRevoked("Provider denied", hasPersistedPermission = true)
        assertTrue(status.hasPersistedPermission)
        assertFalse(status.isRootAccessible)
    }

    @Test
    fun targetUnavailable_hasPersistedPermissionButNotRootAccessible() {
        val status = FolderAccessStatus.TargetUnavailable("SD card unmounted")
        assertTrue(
            "TargetUnavailable must report hasPersistedPermission=true (permission was present, folder moved/deleted)",
            status.hasPersistedPermission
        )
        assertFalse(
            "TargetUnavailable must report isRootAccessible=false (folder no longer accessible)",
            status.isRootAccessible
        )
    }

    @Test
    fun error_notRootAccessible_permissionFlagFalseByDefault() {
        val status = FolderAccessStatus.Error("Provider crash")
        assertFalse(status.isRootAccessible)
        assertFalse(status.hasPersistedPermission)
    }

    @Test
    fun error_withPersistedPermissionFlagTrue_reportedCorrectly() {
        // e.g. permission was present but provider threw unexpected exception
        val status = FolderAccessStatus.Error("NullPointerException in provider", hasPersistedPermission = true)
        assertTrue(status.hasPersistedPermission)
        assertFalse(status.isRootAccessible)
    }

    @Test
    fun evaluateFolderAccess_successPath_returnAccessibleWithBothFlagsTrue() {
        val status = SafFolderManager.evaluateFolderAccess(
            hasPersistedReadPermission = { true },
            probeProviderRoot = { ProviderProbeResult.Accessible }
        )
        assertTrue(status is FolderAccessStatus.Accessible)
        assertTrue(status.hasPersistedPermission)
        assertTrue(status.isRootAccessible)
    }

    @Test
    fun evaluateFolderAccess_providerFails_returnsErrorWithPersistedPermission() {
        val status = SafFolderManager.evaluateFolderAccess(
            hasPersistedReadPermission = { true },
            probeProviderRoot = { throw RuntimeException("Provider crashed") }
        )
        assertTrue(status is FolderAccessStatus.Error)
        assertTrue(
            "Error returned when provider fails while permission is present must still report hasPersistedPermission",
            status.hasPersistedPermission
        )
        assertFalse(status.isRootAccessible)
    }

    @Test
    fun evaluateFolderAccess_providerUnavailable_returnsTargetUnavailableWithPermission() {
        val status = SafFolderManager.evaluateFolderAccess(
            hasPersistedReadPermission = { true },
            probeProviderRoot = { ProviderProbeResult.Unavailable("Folder deleted") }
        )
        assertTrue(status is FolderAccessStatus.TargetUnavailable)
        assertTrue(status.hasPersistedPermission)
        assertFalse(status.isRootAccessible)
    }

    @Test
    fun evaluateFolderAccess_permissionMissing_returnsPermissionRevokedWithoutProbing() {
        var probed = false
        val status = SafFolderManager.evaluateFolderAccess(
            hasPersistedReadPermission = { false },
            probeProviderRoot = {
                probed = true
                ProviderProbeResult.Accessible
            }
        )
        assertTrue(status is FolderAccessStatus.PermissionRevoked)
        assertFalse(status.hasPersistedPermission)
        assertFalse(status.isRootAccessible)
        assertFalse("Provider must not be probed when permission is missing", probed)
    }

    @Test
    fun evaluateFolderAccess_accessible_doesNotClaimAllDescendantsReadable() {
        // Verifies the documented invariant: Accessible only means "root cursor returns a row".
        // Enumeration of descendants must separately validate their accessibility.
        val status = SafFolderManager.evaluateFolderAccess(
            hasPersistedReadPermission = { true },
            probeProviderRoot = { ProviderProbeResult.Accessible }
        )
        assertTrue(status is FolderAccessStatus.Accessible)
        // The only claims made by Accessible:
        assertEquals(true, status.hasPersistedPermission)
        assertEquals(true, status.isRootAccessible)
        // No claim about descendants — that is intentionally absent from the status type.
    }

    @Test
    fun statusDistinction_permissionVsAvailability_eachCaseCoveredSeparately() {
        // Permission present, root accessible:
        val case1 = FolderAccessStatus.Accessible
        // Permission present, root gone (deleted/unmounted):
        val case2 = FolderAccessStatus.TargetUnavailable("Deleted")
        // Permission missing:
        val case3 = FolderAccessStatus.PermissionRevoked("Revoked")
        // Unexpected failure:
        val case4 = FolderAccessStatus.Error("NullPointerException")

        assertEquals(true, case1.hasPersistedPermission)
        assertEquals(true, case1.isRootAccessible)

        assertEquals(true, case2.hasPersistedPermission)
        assertEquals(false, case2.isRootAccessible)

        assertEquals(false, case3.hasPersistedPermission)
        assertEquals(false, case3.isRootAccessible)

        assertEquals(false, case4.hasPersistedPermission)
        assertEquals(false, case4.isRootAccessible)
    }
}
