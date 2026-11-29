package com.alpha.repairaudit.monitoring.files

import android.net.TestUri
import android.net.Uri
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.FileNotFoundException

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

        var idCounter = 1
        manager = SafFolderManager(
            repository = repository,
            takePersistablePermission = { uri -> permissionsTaken.add(uri) },
            releasePersistablePermission = { uri -> permissionsReleased.add(uri) },
            checkFolderAccess = { _ -> simulatedAccessStatus },
            resolveDisplayName = { uri ->
                when {
                    uri.toString().contains("Documents") -> "Documents"
                    uri.toString().contains("Downloads") -> "Downloads"
                    else -> "Folder"
                }
            },
            parseUri = { TestUri(it) },
            idGenerator = { "target-${idCounter++}" },
            ioDispatcher = Dispatchers.Unconfined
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
    fun addFolder_validNewUri_storesScanTargetAndTakesPermission() = runBlocking {
        val uri = TestUri("content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        val result = manager.addFolder(uri)
        assertTrue("Expected Success result, got $result", result is SafFolderResult.Success)
        val success = result as SafFolderResult.Success
        assertEquals("Documents", success.target.displayName)
        assertEquals(ScanTargetType.SAF_FOLDER, success.target.type)

        val stored = repository.getScanTargets()
        assertEquals(1, stored.size)
        assertEquals(success.target, stored.first())
        assertEquals(1, permissionsTaken.size)
    }

    @Test
    fun addFolder_takePersistablePermissionThrowsSecurityException_returnsErrorWithoutStoringTarget() = runBlocking {
        val failingManager = SafFolderManager(
            repository = repository,
            takePersistablePermission = { throw SecurityException("Provider denied persistable grant") },
            resolveDisplayName = { "Documents" },
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )

        val uri = TestUri("content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        val result = failingManager.addFolder(uri)

        assertTrue("Expected Error result on SecurityException, got $result", result is SafFolderResult.Error)
        assertTrue(repository.getScanTargets().isEmpty())
    }

    @Test
    fun addFolder_equivalentEncodedUriRepresentations_detectsDuplicate() = runBlocking {
        val uri1 = TestUri("content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        val res1 = manager.addFolder(uri1)
        assertTrue(res1 is SafFolderResult.Success)

        val uri2 = TestUri("content://com.android.externalstorage.documents/tree/primary:Documents")
        val res2 = manager.addFolder(uri2)

        assertTrue("Equivalent URI representations must be recognized as Duplicate, got $res2", res2 is SafFolderResult.Duplicate)
        assertEquals(1, repository.getScanTargets().size)
    }

    @Test
    fun addFolder_differentDocumentIds_treatedAsNonDuplicate() = runBlocking {
        val uri1 = TestUri("content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        val res1 = manager.addFolder(uri1)
        assertTrue(res1 is SafFolderResult.Success)

        val uri2 = TestUri("content://com.android.externalstorage.documents/tree/primary%3ADownloads")
        val res2 = manager.addFolder(uri2)

        assertTrue("Different document IDs must be treated as new Success, got $res2", res2 is SafFolderResult.Success)
        assertEquals(2, repository.getScanTargets().size)
    }

    @Test
    fun addFolder_differentProviderAuthorities_treatedAsNonDuplicate() = runBlocking {
        val uri1 = TestUri("content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        val res1 = manager.addFolder(uri1)
        assertTrue(res1 is SafFolderResult.Success)

        val uri2 = TestUri("content://com.example.otherprovider.documents/tree/primary%3ADocuments")
        val res2 = manager.addFolder(uri2)

        assertTrue("Different provider authorities must be treated as new Success, got $res2", res2 is SafFolderResult.Success)
        assertEquals(2, repository.getScanTargets().size)
    }

    @Test
    fun addFolder_existingTargetWithRevokedPermission_returnsReGrantedAndPreservesTargetIdentity() = runBlocking {
        val uri = TestUri("content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        val firstResult = manager.addFolder(uri)
        assertTrue(firstResult is SafFolderResult.Success)
        val originalTarget = (firstResult as SafFolderResult.Success).target

        simulatedAccessStatus = FolderAccessStatus.PermissionRevoked("Revoked")

        val reResult = manager.addFolder(uri)
        assertTrue("Expected ReGranted result, got $reResult", reResult is SafFolderResult.ReGranted)
        val reGranted = reResult as SafFolderResult.ReGranted
        assertEquals(originalTarget.id, reGranted.target.id)
        assertEquals(originalTarget.displayName, reGranted.target.displayName)
    }

    @Test
    fun evaluateFolderAccess_persistedPermissionPresentAndProviderAccessible_returnsAccessible() {
        val status = SafFolderManager.evaluateFolderAccess(
            hasPersistedReadPermission = { true },
            probeProviderRoot = { ProviderProbeResult.Accessible }
        )
        assertEquals(FolderAccessStatus.Accessible, status)
    }

    @Test
    fun evaluateFolderAccess_persistedPermissionPresentButFolderDeleted_returnsTargetUnavailable() {
        val status = SafFolderManager.evaluateFolderAccess(
            hasPersistedReadPermission = { true },
            probeProviderRoot = { throw FileNotFoundException("Folder deleted from storage") }
        )
        assertTrue("Persisted permission alone must NOT imply Accessible when provider target is missing", status is FolderAccessStatus.TargetUnavailable)
    }

    @Test
    fun evaluateFolderAccess_persistedPermissionPresentButProviderFails_returnsErrorNeverAccessible() {
        val status = SafFolderManager.evaluateFolderAccess(
            hasPersistedReadPermission = { true },
            probeProviderRoot = { throw IllegalStateException("Provider crashed") }
        )
        assertTrue("Unexpected provider failure must return Error, never Accessible", status is FolderAccessStatus.Error)
        assertFalse(status is FolderAccessStatus.Accessible)
    }

    @Test
    fun evaluateFolderAccess_permissionCheckThrowsUnexpectedException_returnsErrorNeverAccessible() {
        val status = SafFolderManager.evaluateFolderAccess(
            hasPersistedReadPermission = { throw RuntimeException("ContentResolver failure") },
            probeProviderRoot = { ProviderProbeResult.Accessible }
        )
        assertTrue("Permission-check exception must return Error, never Accessible", status is FolderAccessStatus.Error)
        assertFalse(status is FolderAccessStatus.Accessible)
    }

    @Test
    fun evaluateFolderAccess_persistedPermissionMissing_returnsPermissionRevokedWithoutProbing() {
        var providerProbed = false
        val status = SafFolderManager.evaluateFolderAccess(
            hasPersistedReadPermission = { false },
            probeProviderRoot = {
                providerProbed = true
                ProviderProbeResult.Accessible
            }
        )
        assertTrue(status is FolderAccessStatus.PermissionRevoked)
        assertFalse("Provider should not be probed when persisted permission is missing", providerProbed)
    }

    @Test
    fun checkTargetAccess_checkFolderAccessThrowsUnexpectedException_returnsErrorNeverAccessible() {
        val throwingManager = SafFolderManager(
            repository = repository,
            takePersistablePermission = {},
            checkFolderAccess = { throw RuntimeException("Binder failure") },
            resolveDisplayName = { "Docs" },
            parseUri = { TestUri(it) }
        )

        val target = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Docs", "content://test/docs")
        val status = throwingManager.checkTargetAccess(target)
        assertTrue(status is FolderAccessStatus.Error)
    }

    @Test
    fun getMonitoredFoldersWithStatus_executesChecksOffCallerThread() = runBlocking {
        val callerThreadName = Thread.currentThread().name
        var workerThreadName: String? = null

        val ioManager = SafFolderManager(
            repository = repository,
            takePersistablePermission = {},
            checkFolderAccess = {
                workerThreadName = Thread.currentThread().name
                FolderAccessStatus.Accessible
            },
            resolveDisplayName = { "Docs" },
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.IO
        )

        repository.replaceScanTargets(
            listOf(ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Docs", "content://test/docs"))
        )

        val monitored = ioManager.getMonitoredFoldersWithStatus()
        assertEquals(1, monitored.size)
        assertTrue(workerThreadName != null)
        assertNotEquals(callerThreadName, workerThreadName)
    }

    @Test
    fun removeFolder_nonExistentTarget_returnsFalse() = runBlocking {
        val removed = manager.removeFolder("non-existent-id")
        assertFalse(removed)
    }

    @Test
    fun removeFolder_existingSingleTarget_removesTargetAndReleasesPermission() = runBlocking {
        val target = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "My Docs", "content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        repository.replaceScanTargets(listOf(target))
        assertEquals(1, repository.getScanTargets().size)

        val removed = manager.removeFolder("saf-1")
        assertTrue(removed)
        assertTrue(repository.getScanTargets().isEmpty())
        assertEquals(1, permissionsReleased.size)
    }

    @Test
    fun removeFolder_oneOfTwoTargetsSharingPermission_doesNotReleasePermissionForRemainingTarget() = runBlocking {
        val target1 = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Docs View 1", "content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        val target2 = ScanTarget("saf-2", ScanTargetType.SAF_FOLDER, "Docs View 2", "content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        repository.replaceScanTargets(listOf(target1, target2))

        val removed1 = manager.removeFolder("saf-1")
        assertTrue(removed1)
        assertEquals(1, repository.getScanTargets().size)
        assertEquals("saf-2", repository.getScanTargets().first().id)
        assertTrue("Permission must NOT be released while target-2 still requires it", permissionsReleased.isEmpty())

        val removed2 = manager.removeFolder("saf-2")
        assertTrue(removed2)
        assertTrue(repository.getScanTargets().isEmpty())
        assertEquals(1, permissionsReleased.size)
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
