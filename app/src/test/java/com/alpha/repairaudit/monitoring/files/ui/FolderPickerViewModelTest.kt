package com.alpha.repairaudit.monitoring.files.ui

import android.net.TestUri
import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.monitoring.files.FolderAccessStatus
import com.alpha.repairaudit.monitoring.files.SafFolderManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class FolderPickerViewModelTest {

    private lateinit var store: FakeStore
    private lateinit var repository: FakeFileInventoryRepository
    private lateinit var manager: SafFolderManager
    private var simulatedAccessStatus: FolderAccessStatus = FolderAccessStatus.Accessible
    private lateinit var viewModel: FolderPickerViewModel

    @Before
    fun setUp() {
        store = FakeStore()
        repository = FakeFileInventoryRepository(store)
        simulatedAccessStatus = FolderAccessStatus.Accessible

        manager = SafFolderManager(
            repository = repository,
            takePersistablePermission = {},
            releasePersistablePermission = {},
            checkFolderAccess = { simulatedAccessStatus },
            resolveDisplayName = { uri -> "Test-$uri" },
            idGenerator = { "target-1" },
            ioDispatcher = Dispatchers.Unconfined
        )
        // Pass a direct scope for JVM tests
        viewModel = FolderPickerViewModel(manager, CoroutineScope(Dispatchers.Unconfined))
    }

    @Test
    fun onFolderSelected_nullUri_updatesStateWithCancelledMessage() = runBlocking {
        viewModel.onFolderSelected(null)

        val state = viewModel.uiState.value
        assertEquals("Folder selection was cancelled.", state.message)
        assertFalse(state.isError)
    }

    @Test
    fun onRemoveFolder_existingTarget_removesAndUpdatesMessage() = runBlocking {
        repository.replaceScanTargets(
            listOf(ScanTarget("target-1", ScanTargetType.SAF_FOLDER, "Docs", "content://test/docs"))
        )

        viewModel.onRemoveFolder("target-1")

        val state = viewModel.uiState.value
        assertEquals("Folder removed from monitoring and permission released.", state.message)
        assertFalse(state.isError)
        assertTrue(repository.getScanTargets().isEmpty())
    }

    @Test
    fun onRemoveFolder_nonExistentTarget_updatesErrorState() = runBlocking {
        viewModel.onRemoveFolder("missing-id")

        val state = viewModel.uiState.value
        assertEquals("Failed to remove folder.", state.message)
        assertTrue(state.isError)
    }

    @Test
    fun refreshAccessStatus_detectsRevokedAccess_updatesStateFlag() = runBlocking {
        repository.replaceScanTargets(
            listOf(ScanTarget("target-1", ScanTargetType.SAF_FOLDER, "Docs", "content://test/docs"))
        )
        simulatedAccessStatus = FolderAccessStatus.PermissionRevoked("Revoked by user")

        viewModel.refreshAccessStatus()

        val state = viewModel.uiState.value
        assertTrue(state.hasRevokedOrUnavailableAccess)
        val monitored = viewModel.monitoredFolders.value
        assertEquals(1, monitored.size)
        assertTrue(monitored.first().accessStatus is FolderAccessStatus.PermissionRevoked)
    }

    @Test
    fun refreshAccessStatus_accessibleFolders_clearsIssueFlag() = runBlocking {
        repository.replaceScanTargets(
            listOf(ScanTarget("target-1", ScanTargetType.SAF_FOLDER, "Docs", "content://test/docs"))
        )
        simulatedAccessStatus = FolderAccessStatus.Accessible

        viewModel.refreshAccessStatus()

        val state = viewModel.uiState.value
        assertFalse(state.hasRevokedOrUnavailableAccess)
        val monitored = viewModel.monitoredFolders.value
        assertEquals(1, monitored.size)
        assertTrue(monitored.first().accessStatus is FolderAccessStatus.Accessible)
    }

    @Test
    fun refreshAccessStatus_errorStatus_updatesIssueFlag() = runBlocking {
        repository.replaceScanTargets(
            listOf(ScanTarget("target-1", ScanTargetType.SAF_FOLDER, "Docs", "content://test/docs"))
        )
        simulatedAccessStatus = FolderAccessStatus.Error("Provider failed")

        viewModel.refreshAccessStatus()

        val state = viewModel.uiState.value
        assertTrue(state.hasRevokedOrUnavailableAccess)
        val monitored = viewModel.monitoredFolders.value
        assertEquals(1, monitored.size)
        assertTrue(monitored.first().accessStatus is FolderAccessStatus.Error)
    }

    @Test
    fun clearMessage_resetsUiStateMessage() = runBlocking {
        viewModel.onFolderSelected(null)
        assertNotNull(viewModel.uiState.value.message)

        viewModel.clearMessage()
        assertNull(viewModel.uiState.value.message)
        assertFalse(viewModel.uiState.value.isError)
    }

    @Test
    fun refreshAccessStatus_withNotifySummary_tracksUsableAndUnusableFolderCounts() = runBlocking {
        repository.replaceScanTargets(
            listOf(
                ScanTarget("target-1", ScanTargetType.SAF_FOLDER, "Docs", "content://test/docs"),
                ScanTarget("target-2", ScanTargetType.SAF_FOLDER, "Pics", "content://test/pics")
            )
        )
        val perTargetManager = SafFolderManager(
            repository = repository,
            takePersistablePermission = {},
            checkFolderAccess = { uri ->
                if (uri.endsWith("docs")) FolderAccessStatus.Accessible
                else FolderAccessStatus.PermissionRevoked("Revoked")
            },
            resolveDisplayName = { "Folder" },
            ioDispatcher = Dispatchers.Unconfined
        )
        val multiViewModel = FolderPickerViewModel(perTargetManager, CoroutineScope(Dispatchers.Unconfined))

        multiViewModel.refreshAccessStatus(notifySummary = true)

        val state = multiViewModel.uiState.value
        assertEquals(1, state.usableFoldersCount)
        assertEquals(1, state.unusableFoldersCount)
        assertTrue(state.hasRevokedOrUnavailableAccess)
        assertTrue(state.isError)
        assertTrue(state.message?.contains("1 of 2") == true)
        assertFalse(multiViewModel.areAllSelectedFoldersUsable())
    }

    @Test
    fun prepareReGrant_setsPendingTargetAndParsesTargetUri() = runBlocking {
        val target = ScanTarget("target-1", ScanTargetType.SAF_FOLDER, "Docs", "content://test/docs")
        val testViewModel = FolderPickerViewModel(
            safFolderManager = manager,
            coroutineScope = CoroutineScope(Dispatchers.Unconfined),
            parseUri = { TestUri(it) }
        )
        val hintUri = testViewModel.prepareReGrant(target)

        assertEquals("target-1", testViewModel.uiState.value.pendingReGrantTargetId)
        assertEquals("content://test/docs", hintUri?.toString())
    }
}
