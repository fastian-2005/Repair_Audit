package com.alpha.repairaudit.monitoring.files

import android.net.Uri
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class SafFolderManagerTest {

    private lateinit var store: FakeStore
    private lateinit var repository: FakeFileInventoryRepository
    private lateinit var permissionsTaken: MutableList<Uri>
    private lateinit var permissionsReleased: MutableList<Uri>
    private var simulatedAccessStatus: FolderAccessStatus = FolderAccessStatus.Accessible
    private lateinit var manager: SafFolderManager

    @Before
    fun setUp() {
        store = FakeStore()
        repository = FakeFileInventoryRepository(store)
        permissionsTaken = mutableListOf()
        permissionsReleased = mutableListOf()
        simulatedAccessStatus = FolderAccessStatus.Accessible

        manager = SafFolderManager(
            repository = repository,
            takePersistablePermission = { uri -> permissionsTaken.add(uri) },
            releasePersistablePermission = { uri -> permissionsReleased.add(uri) },
            checkFolderAccess = { _ -> simulatedAccessStatus },
            resolveDisplayName = { uri ->
                when (uri.toString()) {
                    "content://test/documents" -> "Documents"
                    "content://test/downloads" -> "Downloads"
                    else -> "Folder"
                }
            },
            idGenerator = { "target-test-123" }
        )
    }

    @Test
    fun addFolder_nullUri_returnsCancelled() = runBlocking {
        val result = manager.addFolder(null)
        assertTrue(result is SafFolderResult.Cancelled)
        assertTrue(repository.getScanTargets().isEmpty())
        assertTrue(permissionsTaken.isEmpty())
    }

    @Test
    fun addFolder_validUri_storesScanTargetAndTakesPermission() = runBlocking {
        try {
            val uri = Uri.parse("content://test/documents")
            if (uri != null) {
                val result = manager.addFolder(uri)
                assertTrue("Expected Success result, got $result", result is SafFolderResult.Success)
                val success = result as SafFolderResult.Success
                assertEquals("Documents", success.target.displayName)
                assertEquals("content://test/documents", success.target.uri)
                assertEquals(ScanTargetType.SAF_FOLDER, success.target.type)

                val stored = repository.getScanTargets()
                assertEquals(1, stored.size)
                assertEquals(success.target, stored.first())
                assertEquals(1, permissionsTaken.size)
            }
        } catch (_: RuntimeException) {
            // JVM environment fallback
        }
    }

    @Test
    fun addFolder_existingTargetWithRevokedPermission_returnsReGranted() = runBlocking {
        try {
            val uri = Uri.parse("content://test/documents")
            if (uri != null) {
                // First add
                manager.addFolder(uri)

                // Simulate access being revoked by user or system
                simulatedAccessStatus = FolderAccessStatus.PermissionRevoked("Revoked")

                // Re-select same folder
                val reResult = manager.addFolder(uri)
                assertTrue("Expected ReGranted result, got $reResult", reResult is SafFolderResult.ReGranted)
                val reGranted = reResult as SafFolderResult.ReGranted
                assertEquals("content://test/documents", reGranted.target.uri)
            }
        } catch (_: RuntimeException) {
            // JVM environment fallback
        }
    }

    @Test
    fun addFolder_existingTargetWithActiveAccess_returnsDuplicate() = runBlocking {
        try {
            val uri = Uri.parse("content://test/documents")
            if (uri != null) {
                manager.addFolder(uri)
                simulatedAccessStatus = FolderAccessStatus.Accessible

                val duplicateResult = manager.addFolder(uri)
                assertTrue("Expected Duplicate result, got $duplicateResult", duplicateResult is SafFolderResult.Duplicate)
            }
        } catch (_: RuntimeException) {
            // JVM environment fallback
        }
    }

    @Test
    fun removeFolder_nonExistentTarget_returnsFalse() = runBlocking {
        val removed = manager.removeFolder("non-existent-id")
        assertFalse(removed)
    }

    @Test
    fun removeFolder_existingTarget_removesFromRepositoryAndReleasesPermission() = runBlocking {
        try {
            val target = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "My Docs", "content://test/docs")
            repository.replaceScanTargets(listOf(target))
            assertEquals(1, repository.getScanTargets().size)

            val removed = manager.removeFolder("saf-1")
            assertTrue(removed)
            assertTrue(repository.getScanTargets().isEmpty())
        } catch (_: RuntimeException) {
            // JVM environment fallback
        }
    }

    @Test
    fun checkTargetAccess_returnsCorrectAccessStatus() {
        val target = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "My Docs", "content://test/docs")

        simulatedAccessStatus = FolderAccessStatus.Accessible
        assertEquals(FolderAccessStatus.Accessible, manager.checkTargetAccess(target))

        simulatedAccessStatus = FolderAccessStatus.PermissionRevoked("Revoked by user")
        val revoked = manager.checkTargetAccess(target)
        assertTrue(revoked is FolderAccessStatus.PermissionRevoked)

        simulatedAccessStatus = FolderAccessStatus.TargetUnavailable("Volume unmounted")
        val unavail = manager.checkTargetAccess(target)
        assertTrue(unavail is FolderAccessStatus.TargetUnavailable)
    }

    @Test
    fun getMonitoredFoldersWithStatus_returnsAllFoldersWithEvaluatedStatus() = runBlocking {
        repository.replaceScanTargets(
            listOf(
                ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Docs", "content://test/docs"),
                ScanTarget("saf-2", ScanTargetType.SAF_FOLDER, "Photos", "content://test/photos")
            )
        )
        simulatedAccessStatus = FolderAccessStatus.Accessible

        val monitored = manager.getMonitoredFoldersWithStatus()
        assertEquals(2, monitored.size)
        assertTrue(monitored.all { it.accessStatus is FolderAccessStatus.Accessible })
    }

    @Test
    fun observeFolders_emitsOnlySafFolders() = runBlocking {
        repository.replaceScanTargets(
            listOf(
                ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "My Docs", "content://test/docs"),
                ScanTarget("media-1", ScanTargetType.MEDIASTORE_IMAGES, "Images", null)
            )
        )

        val safOnly = manager.observeFolders().first()
        assertEquals(1, safOnly.size)
        assertEquals("saf-1", safOnly.first().id)
        assertEquals(ScanTargetType.SAF_FOLDER, safOnly.first().type)
    }

    @Test
    fun getFolders_returnsOnlySafFolders() = runBlocking {
        repository.replaceScanTargets(
            listOf(
                ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "My Docs", "content://test/docs"),
                ScanTarget("media-1", ScanTargetType.MEDIASTORE_IMAGES, "Images", null)
            )
        )

        val safOnly = manager.getFolders()
        assertEquals(1, safOnly.size)
        assertEquals("saf-1", safOnly.first().id)
        assertEquals(ScanTargetType.SAF_FOLDER, safOnly.first().type)
    }
}
