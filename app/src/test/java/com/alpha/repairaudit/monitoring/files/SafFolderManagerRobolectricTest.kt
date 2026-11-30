package com.alpha.repairaudit.monitoring.files

import android.net.Uri
import android.provider.DocumentsContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Robolectric-based unit tests that exercise the actual Android `Uri` and `DocumentsContract`
 * implementations (not the stub `TestUri`) to verify SAF tree URI identity semantics.
 *
 * These tests run on a real Android `Uri` class using Robolectric's shadow framework and
 * confirm that `SafFolderManager.isSameFolderUri`, `DocumentsContract.getTreeDocumentId`,
 * and `DocumentsContract.buildChildDocumentsUriUsingTree` behave correctly with real URIs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class SafFolderManagerRobolectricTest {

    // -------------------------------------------------------------------------
    // DocumentsContract URI helpers using real Android Uri implementation
    // -------------------------------------------------------------------------

    @Test
    fun realUri_parseAndToString_roundtrips() {
        val uriString = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
        val uri = Uri.parse(uriString)
        assertNotNull(uri)
        assertEquals(uriString, uri.toString())
        assertEquals("com.android.externalstorage.documents", uri.authority)
    }

    @Test
    fun realUri_DocumentsContract_getTreeDocumentId_decodesEncodedColon() {
        val uriString = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
        val uri = Uri.parse(uriString)
        val treeDocId = DocumentsContract.getTreeDocumentId(uri)
        // Real Android URI decoding: %3A → ':'
        assertEquals("primary:Documents", treeDocId)
    }

    @Test
    fun realUri_DocumentsContract_buildChildDocumentsUriUsingTree_producesCorrectUri() {
        val treeUri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
        assertNotNull(childrenUri)
        val childStr = childrenUri.toString()
        assertTrue(
            "Children URI must encode the document ID in its path, got: $childStr",
            childStr.contains("document/primary%3ADocuments/children")
        )
        assertEquals("primary:Documents", DocumentsContract.getDocumentId(childrenUri))
        assertEquals("primary:Documents", DocumentsContract.getTreeDocumentId(childrenUri))
        assertEquals("com.android.externalstorage.documents", childrenUri.authority)
    }

    @Test
    fun realUri_DocumentsContract_isTreeUri_returnsTrueForTreeUri() {
        val treeUri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        assertTrue(DocumentsContract.isTreeUri(treeUri))
    }

    @Test
    fun realUri_DocumentsContract_isTreeUri_returnsFalseForNonTreeUri() {
        val plainUri = Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADocuments")
        assertFalse(DocumentsContract.isTreeUri(plainUri))
    }

    @Test
    fun realUri_DocumentsContract_buildDocumentUriUsingTree_producesExpectedUri() {
        val treeUri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        val docId = "primary:Documents/subdir"
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        assertNotNull(docUri)
        assertTrue(docUri.toString().contains("document"))
        assertEquals("com.android.externalstorage.documents", docUri.authority)
    }

    // -------------------------------------------------------------------------
    // isSameFolderUri via SafFolderManager.areEquivalentFolderUris (real Android Uri)
    // -------------------------------------------------------------------------

    @Test
    fun isSameFolderUri_identicalEncodedUri_sameIdentity() {
        val uriStr = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
        val uri1 = Uri.parse(uriStr)
        val uri2 = Uri.parse(uriStr)
        assertTrue(SafFolderManager.areEquivalentFolderUris(uri1, uri2))
    }

    @Test
    fun isSameFolderUri_encodedVsUnencoded_sameDocumentId_treatedAsSameIdentity() {
        // %3A and ':' both decode to 'primary:Documents' via DocumentsContract.getTreeDocumentId
        val encoded = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        val decoded = Uri.parse("content://com.android.externalstorage.documents/tree/primary:Documents")
        // Both should give treeDocId = "primary:Documents"
        val id1 = DocumentsContract.getTreeDocumentId(encoded)
        val id2 = DocumentsContract.getTreeDocumentId(decoded)
        assertEquals("primary:Documents", id1)
        assertEquals("primary:Documents", id2)
        assertTrue(SafFolderManager.areEquivalentFolderUris(encoded, decoded))
    }

    @Test
    fun isSameFolderUri_differentDocumentIds_treatedAsDifferentFolders() {
        val documentsUri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        val downloadsUri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ADownload")
        assertFalse(SafFolderManager.areEquivalentFolderUris(documentsUri, downloadsUri))
    }

    @Test
    fun isSameFolderUri_differentAuthorities_treatedAsDifferentProviders() {
        val uri1 = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        val uri2 = Uri.parse("content://com.example.otherprovider.documents/tree/primary%3ADocuments")
        assertFalse(SafFolderManager.areEquivalentFolderUris(uri1, uri2))
    }

    @Test
    fun isSameFolderUri_googleDriveSafUri_identicalString_sameIdentity() {
        val uriStr = "content://com.google.android.apps.docs.storage.legacy/tree/encoded-document-id"
        val uri1 = Uri.parse(uriStr)
        val uri2 = Uri.parse(uriStr)
        assertTrue(SafFolderManager.areEquivalentFolderUris(uri1, uri2))
    }

    @Test
    fun isSameFolderUri_sdCardVsInternalStorage_differentAuthoritiesOrDocIds() {
        val internal = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        val sdCard = Uri.parse("content://com.android.externalstorage.documents/tree/ABCD-1234%3ADocuments")
        val internalDocId = DocumentsContract.getTreeDocumentId(internal)
        val sdCardDocId = DocumentsContract.getTreeDocumentId(sdCard)
        assertEquals("primary:Documents", internalDocId)
        assertEquals("ABCD-1234:Documents", sdCardDocId)
        assertFalse(
            "Internal and SD card Documents folders must have different identities",
            SafFolderManager.areEquivalentFolderUris(internal, sdCard)
        )
    }

    // -------------------------------------------------------------------------
    // SAF duplicate detection via SafFolderManager.isSameFolderUri (string-level)
    // -------------------------------------------------------------------------

    @Test
    fun safFolderManagerIsSameFolderUri_encodedVsDecoded_detectsDuplicate() {
        val manager = SafFolderManager(
            repository = object : com.alpha.repairaudit.core.repository.FileInventoryRepository {
                override fun observeScanTargets() = kotlinx.coroutines.flow.flowOf(emptyList<com.alpha.repairaudit.core.model.ScanTarget>())
                override suspend fun getScanTargets() = emptyList<com.alpha.repairaudit.core.model.ScanTarget>()
                override suspend fun replaceScanTargets(targets: List<com.alpha.repairaudit.core.model.ScanTarget>) {}
                override suspend fun saveScanRun(run: com.alpha.repairaudit.core.model.ScanRun) {}
                override suspend fun saveScanResult(result: com.alpha.repairaudit.core.model.FileScanResult) {}
                override suspend fun getScanRun(scanRunId: String) = null
                override suspend fun getScanResult(scanRunId: String) = null
                override suspend fun getBaselineScan(sessionId: String) = null
                override suspend fun getScans(sessionId: String) = emptyList<com.alpha.repairaudit.core.model.ScanRun>()
                override fun observeScans(sessionId: String) = kotlinx.coroutines.flow.flowOf(emptyList<com.alpha.repairaudit.core.model.ScanRun>())
                override suspend fun getFileItems(scanRunId: String) = emptyList<com.alpha.repairaudit.core.model.FileScanItem>()
                override suspend fun getSessionFileItems(sessionId: String) = emptyList<com.alpha.repairaudit.core.model.FileScanItem>()
                override suspend fun getFileItem(id: String) = null
                override suspend fun saveFindings(findings: List<com.alpha.repairaudit.core.model.FileChangeFinding>) {}
                override fun observeFindings(sessionId: String) = kotlinx.coroutines.flow.flowOf(emptyList<com.alpha.repairaudit.core.model.FileChangeFinding>())
                override suspend fun getFindings(sessionId: String) = emptyList<com.alpha.repairaudit.core.model.FileChangeFinding>()
                override suspend fun getFinding(id: String) = null
            },
            takePersistablePermission = {},
            resolveDisplayName = { uri -> uri.lastPathSegment ?: "Folder" }
        )

        // Real Android Uri with percent-encoded and decoded variants
        val encoded = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
        val decoded = "content://com.android.externalstorage.documents/tree/primary:Documents"
        assertTrue(
            "Encoded and decoded SAF tree URIs pointing to same document ID must be detected as duplicate",
            manager.isSameFolderUri(encoded, decoded)
        )
    }

    @Test
    fun safFolderManagerIsSameFolderUri_differentDocIds_notDuplicate() {
        val manager = SafFolderManager(
            repository = object : com.alpha.repairaudit.core.repository.FileInventoryRepository {
                override fun observeScanTargets() = kotlinx.coroutines.flow.flowOf(emptyList<com.alpha.repairaudit.core.model.ScanTarget>())
                override suspend fun getScanTargets() = emptyList<com.alpha.repairaudit.core.model.ScanTarget>()
                override suspend fun replaceScanTargets(targets: List<com.alpha.repairaudit.core.model.ScanTarget>) {}
                override suspend fun saveScanRun(run: com.alpha.repairaudit.core.model.ScanRun) {}
                override suspend fun saveScanResult(result: com.alpha.repairaudit.core.model.FileScanResult) {}
                override suspend fun getScanRun(scanRunId: String) = null
                override suspend fun getScanResult(scanRunId: String) = null
                override suspend fun getBaselineScan(sessionId: String) = null
                override suspend fun getScans(sessionId: String) = emptyList<com.alpha.repairaudit.core.model.ScanRun>()
                override fun observeScans(sessionId: String) = kotlinx.coroutines.flow.flowOf(emptyList<com.alpha.repairaudit.core.model.ScanRun>())
                override suspend fun getFileItems(scanRunId: String) = emptyList<com.alpha.repairaudit.core.model.FileScanItem>()
                override suspend fun getSessionFileItems(sessionId: String) = emptyList<com.alpha.repairaudit.core.model.FileScanItem>()
                override suspend fun getFileItem(id: String) = null
                override suspend fun saveFindings(findings: List<com.alpha.repairaudit.core.model.FileChangeFinding>) {}
                override fun observeFindings(sessionId: String) = kotlinx.coroutines.flow.flowOf(emptyList<com.alpha.repairaudit.core.model.FileChangeFinding>())
                override suspend fun getFindings(sessionId: String) = emptyList<com.alpha.repairaudit.core.model.FileChangeFinding>()
                override suspend fun getFinding(id: String) = null
            },
            takePersistablePermission = {},
            resolveDisplayName = { uri -> uri.lastPathSegment ?: "Folder" }
        )

        val documents = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
        val downloads = "content://com.android.externalstorage.documents/tree/primary%3ADownload"
        assertFalse(manager.isSameFolderUri(documents, downloads))
    }

    // -------------------------------------------------------------------------
    // FolderAccessStatus property accessors
    // -------------------------------------------------------------------------

    @Test
    fun folderAccessStatus_accessible_hasPersistedPermissionAndIsRootAccessible() {
        val status = FolderAccessStatus.Accessible
        assertTrue(status.hasPersistedPermission)
        assertTrue(status.isRootAccessible)
    }

    @Test
    fun folderAccessStatus_permissionRevoked_noPersistedPermissionByDefault() {
        val status = FolderAccessStatus.PermissionRevoked("Revoked by system")
        assertFalse(status.hasPersistedPermission)
        assertFalse(status.isRootAccessible)
    }

    @Test
    fun folderAccessStatus_targetUnavailable_hasPersistedPermissionButNotRootAccessible() {
        val status = FolderAccessStatus.TargetUnavailable("Volume unmounted")
        assertTrue("TargetUnavailable must report permission as present", status.hasPersistedPermission)
        assertFalse("TargetUnavailable must report root as not accessible", status.isRootAccessible)
    }

    @Test
    fun folderAccessStatus_error_notRootAccessible() {
        val status = FolderAccessStatus.Error("Provider failed")
        assertFalse(status.isRootAccessible)
    }
}
