package com.alpha.repairaudit.monitoring.files

import android.net.TestUri
import android.provider.DocumentsContract
import com.alpha.repairaudit.fake.FakeCursor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SafFolderEnumeratorTest {

    @Test
    fun enumerate_blankUri_returnsIncompleteResultWithError() = runBlocking {
        val enumerator = DefaultSafFolderEnumerator(
            queryChildren = { _, _ -> emptyList() },
            ioDispatcher = Dispatchers.Unconfined
        )
        val emptyUri = TestUri("")
        val result = enumerator.enumerate(emptyUri)
        assertFalse(result.isComplete)
        assertEquals(0, result.totalFilesCount)
        assertTrue(result.errors.isNotEmpty())
    }

    @Test
    fun extractChildrenFromCursor_nullCursor_recordsFatalErrorAndReturnsEmptyItems() {
        val queryResult = DefaultSafFolderEnumerator.extractChildrenFromCursor(
            cursor = null,
            childrenUriString = "content://com.android.externalstorage.documents/tree/root/children",
            buildDocumentUri = { docId -> "content://test/doc/$docId" }
        )

        assertTrue(queryResult.items.isEmpty())
        assertEquals(1, queryResult.errors.size)
        assertTrue(queryResult.errors.first().isFatal)
        assertTrue(queryResult.errors.first().reason.contains("null cursor"))
    }

    @Test
    fun enumerate_nullCursorFromProvider_marksEnumerationIncompleteWithError() = runBlocking {
        val enumerator = DefaultSafFolderEnumerator(
            queryChildrenWithDiagnostics = { treeUri, parentDocId ->
                DefaultSafFolderEnumerator.extractChildrenFromCursor(
                    cursor = null,
                    childrenUriString = "$treeUri/children/$parentDocId",
                    buildDocumentUri = { "content://test/doc/$it" }
                )
            },
            ioDispatcher = Dispatchers.Unconfined
        )

        val uri = TestUri("content://com.android.externalstorage.documents/tree/root-docs")
        val result = enumerator.enumerate(uri)

        assertFalse("Null SAF cursor MUST NOT be treated as an empty complete folder", result.isComplete)
        assertEquals(0, result.totalFilesCount)
        assertEquals(1, result.errors.size)
        assertTrue(result.errors.first().isFatal)
    }

    @Test
    fun extractChildrenFromCursor_missingDocumentIdRow_recordsErrorInsteadOfSilentlySkipping() {
        val cursor = FakeCursor(
            columns = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            ),
            rows = listOf(
                arrayOf(null, "corrupt_entry.txt", "text/plain", 42L, 1000L),
                arrayOf("doc-valid", "valid.txt", "text/plain", 100L, 2000L)
            )
        )

        val queryResult = DefaultSafFolderEnumerator.extractChildrenFromCursor(
            cursor = cursor,
            childrenUriString = "content://test/children",
            buildDocumentUri = { docId -> "content://test/doc/$docId" }
        )

        assertEquals(1, queryResult.items.size)
        assertEquals("doc-valid", queryResult.items.first().documentId)
        assertEquals(1, queryResult.errors.size)
        assertTrue(queryResult.errors.first().reason.contains("missing or blank document ID"))
    }

    @Test
    fun enumerate_providerDiagnosticErrors_marksEnumerationIncomplete() = runBlocking {
        val enumerator = DefaultSafFolderEnumerator(
            queryChildrenWithDiagnostics = { _, _ ->
                DirectoryQueryResult(
                    items = emptyList(),
                    errors = listOf(
                        EnumerationError(
                            uri = "content://test/children",
                            displayName = null,
                            reason = "Storage provider cursor reported error: Disk I/O failure",
                            isFatal = true
                        )
                    )
                )
            },
            ioDispatcher = Dispatchers.Unconfined
        )

        val uri = TestUri("content://com.android.externalstorage.documents/tree/root")
        val result = enumerator.enumerate(uri)

        assertFalse(result.isComplete)
        assertEquals(1, result.errors.size)
        assertTrue(result.errors.first().reason.contains("Disk I/O failure"))
    }

    @Test
    fun enumerate_executesOffCallerThreadOnIoDispatcher() = runBlocking {
        val callerThreadName = Thread.currentThread().name
        var workerThreadName: String? = null

        val enumerator = DefaultSafFolderEnumerator(
            queryChildren = { _, _ ->
                workerThreadName = Thread.currentThread().name
                emptyList()
            },
            ioDispatcher = Dispatchers.IO
        )

        val uri = TestUri("content://com.android.externalstorage.documents/tree/root")
        val result = enumerator.enumerate(uri)

        assertTrue(result.isComplete)
        assertTrue(workerThreadName != null)
        assertNotEquals("SAF enumeration must run off the caller thread on Dispatchers.IO", callerThreadName, workerThreadName)
    }

    @Test
    fun enumerate_flatFolderWithFiles_enumeratesAllFilesAndReportsComplete() = runBlocking {
        val rootDocId = "root-docs"
        val mockFiles = listOf(
            EnumeratedFile(
                documentUri = "content://test/doc1",
                documentId = "doc1",
                displayName = "notes.txt",
                mimeType = "text/plain",
                sizeBytes = 100L,
                lastModifiedEpochMillis = 1000L,
                isDirectory = false,
                relativePath = ""
            ),
            EnumeratedFile(
                documentUri = "content://test/doc2",
                documentId = "doc2",
                displayName = "invoice.pdf",
                mimeType = "application/pdf",
                sizeBytes = 500L,
                lastModifiedEpochMillis = 2000L,
                isDirectory = false,
                relativePath = ""
            )
        )

        val enumerator = DefaultSafFolderEnumerator(
            queryChildren = { _, parentId ->
                if (parentId == rootDocId) mockFiles else emptyList()
            },
            ioDispatcher = Dispatchers.Unconfined
        )

        val uri = TestUri("content://com.android.externalstorage.documents/tree/root-docs")
        val result = enumerator.enumerate(uri)
        assertTrue("Flat folder enumeration with zero errors must be complete", result.isComplete)
        assertEquals(2, result.totalFilesCount)
        assertEquals(0, result.totalDirectoriesCount)
        assertEquals(600L, result.totalSizeBytes)
        assertEquals("notes.txt", result.files[0].relativePath)
        assertEquals("invoice.pdf", result.files[1].relativePath)
    }

    @Test
    fun enumerate_exactlyMaxItems_reportsComplete() = runBlocking {
        val rootDocId = "root"
        val mockFiles = (1..2).map { i ->
            EnumeratedFile(
                documentUri = "content://test/doc$i",
                documentId = "doc$i",
                displayName = "file$i.txt",
                mimeType = "text/plain",
                sizeBytes = 10L,
                lastModifiedEpochMillis = 1000L,
                isDirectory = false,
                relativePath = ""
            )
        }

        val enumerator = DefaultSafFolderEnumerator(
            queryChildren = { _, parentId -> if (parentId == rootDocId) mockFiles else emptyList() },
            ioDispatcher = Dispatchers.Unconfined
        )

        val uri = TestUri("content://com.android.externalstorage.documents/tree/root")
        val result = enumerator.enumerate(uri, maxItems = 2)
        assertTrue("Reaching maxItems exactly with no remaining children must report complete", result.isComplete)
        assertEquals(2, result.totalFilesCount)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun enumerate_cancellationException_propagatesAndDoesNotComplete() = runBlocking {
        val enumerator = DefaultSafFolderEnumerator(
            queryChildren = { _, _ -> throw CancellationException("Scan cancelled by user") },
            ioDispatcher = Dispatchers.Unconfined
        )

        val uri = TestUri("content://com.android.externalstorage.documents/tree/root")
        try {
            enumerator.enumerate(uri)
            fail("Expected CancellationException to be thrown")
        } catch (ce: CancellationException) {
            assertEquals("Scan cancelled by user", ce.localizedMessage)
        }
    }

    @Test
    fun enumerate_nestedFolders_recursivelyFindsAllFilesWithRelativePaths() = runBlocking {
        val rootDocId = "root"
        val subDocId = "sub1"

        val rootChildren = listOf(
            EnumeratedFile(
                documentUri = "content://test/file1",
                documentId = "f1",
                displayName = "rootFile.txt",
                mimeType = "text/plain",
                sizeBytes = 50L,
                lastModifiedEpochMillis = 1000L,
                isDirectory = false,
                relativePath = ""
            ),
            EnumeratedFile(
                documentUri = "content://test/dir1",
                documentId = subDocId,
                displayName = "SubFolder",
                mimeType = "vnd.android.document/directory",
                sizeBytes = null,
                lastModifiedEpochMillis = 1500L,
                isDirectory = true,
                relativePath = ""
            )
        )

        val subChildren = listOf(
            EnumeratedFile(
                documentUri = "content://test/file2",
                documentId = "f2",
                displayName = "nestedFile.png",
                mimeType = "image/png",
                sizeBytes = 200L,
                lastModifiedEpochMillis = 2000L,
                isDirectory = false,
                relativePath = ""
            )
        )

        val enumerator = DefaultSafFolderEnumerator(
            queryChildren = { _, parentId ->
                when (parentId) {
                    rootDocId -> rootChildren
                    subDocId -> subChildren
                    else -> emptyList()
                }
            },
            ioDispatcher = Dispatchers.Unconfined
        )

        val uri = TestUri("content://com.android.externalstorage.documents/tree/root")
        val result = enumerator.enumerate(uri)
        assertTrue(result.isComplete)
        assertEquals(2, result.totalFilesCount)
        assertEquals(1, result.totalDirectoriesCount)
        assertEquals(250L, result.totalSizeBytes)
        assertEquals("rootFile.txt", result.files[0].relativePath)
        assertEquals("SubFolder/nestedFile.png", result.files[1].relativePath)
    }

    @Test
    fun enumerate_inaccessibleSubfolder_marksEnumerationIncompleteAndPreservesError() = runBlocking {
        val rootDocId = "root"
        val restrictedSubId = "subRestricted"

        val rootChildren = listOf(
            EnumeratedFile(
                documentUri = "content://test/file1",
                documentId = "f1",
                displayName = "file1.txt",
                mimeType = "text/plain",
                sizeBytes = 10L,
                lastModifiedEpochMillis = 1000L,
                isDirectory = false,
                relativePath = ""
            ),
            EnumeratedFile(
                documentUri = "content://test/restricted",
                documentId = restrictedSubId,
                displayName = "PrivateDir",
                mimeType = "vnd.android.document/directory",
                sizeBytes = null,
                lastModifiedEpochMillis = 1000L,
                isDirectory = true,
                relativePath = ""
            )
        )

        val enumerator = DefaultSafFolderEnumerator(
            queryChildren = { _, parentId ->
                when (parentId) {
                    rootDocId -> rootChildren
                    restrictedSubId -> throw SecurityException("Permission denied to subfolder")
                    else -> emptyList()
                }
            },
            ioDispatcher = Dispatchers.Unconfined
        )

        val uri = TestUri("content://com.android.externalstorage.documents/tree/root")
        val result = enumerator.enumerate(uri)
        assertFalse("Inaccessible subfolder MUST mark overall tree enumeration incomplete", result.isComplete)
        assertEquals(1, result.totalFilesCount)
        assertEquals(1, result.totalDirectoriesCount)
        assertEquals(1, result.errors.size)
        assertTrue(result.errors.first().isFatal)
        assertTrue(result.errors.first().reason.contains("Permission denied"))
    }

    @Test
    fun enumerate_reachingMaxDepth_marksEnumerationIncomplete() = runBlocking {
        val mockQueryChildren: (android.net.Uri, String) -> List<EnumeratedFile> = { _, parentId ->
            val depth = parentId.removePrefix("dir_").toIntOrNull() ?: 0
            val nextId = "dir_${depth + 1}"
            listOf(
                EnumeratedFile(
                    documentUri = "content://test/dir/$nextId",
                    documentId = nextId,
                    displayName = "Folder_$depth",
                    mimeType = "vnd.android.document/directory",
                    sizeBytes = null,
                    lastModifiedEpochMillis = 1000L,
                    isDirectory = true,
                    relativePath = ""
                )
            )
        }

        val enumerator = DefaultSafFolderEnumerator(
            queryChildren = mockQueryChildren,
            ioDispatcher = Dispatchers.Unconfined
        )
        val uri = TestUri("content://com.android.externalstorage.documents/tree/dir_0")
        val result = enumerator.enumerate(uri, maxDepth = 2)
        assertFalse("Reaching maxDepth MUST mark enumeration incomplete", result.isComplete)
        assertEquals(2, result.totalDirectoriesCount)
        assertTrue(result.errors.any { it.reason.contains("Maximum directory recursion depth") })
    }

    @Test
    fun enumerate_reachingMaxItems_marksEnumerationIncomplete() = runBlocking {
        val rootDocId = "root"
        val mockFiles = (1..5).map { i ->
            EnumeratedFile(
                documentUri = "content://test/doc$i",
                documentId = "doc$i",
                displayName = "file$i.txt",
                mimeType = "text/plain",
                sizeBytes = 10L,
                lastModifiedEpochMillis = 1000L,
                isDirectory = false,
                relativePath = ""
            )
        }

        val enumerator = DefaultSafFolderEnumerator(
            queryChildren = { _, parentId -> if (parentId == rootDocId) mockFiles else emptyList() },
            ioDispatcher = Dispatchers.Unconfined
        )

        val uri = TestUri("content://com.android.externalstorage.documents/tree/root")
        val result = enumerator.enumerate(uri, maxItems = 2)
        assertFalse("Reaching maxItems MUST mark enumeration incomplete", result.isComplete)
        assertEquals(2, result.totalFilesCount)
        assertTrue(result.errors.any { it.reason.contains("Maximum item limit") })
    }

    @Test
    fun enumerate_cycleOrDuplicateDirectory_preventsInfiniteLoop() = runBlocking {
        val rootDocId = "root"

        val rootChildren = listOf(
            EnumeratedFile(
                documentUri = "content://test/cycle",
                documentId = rootDocId,
                displayName = "CyclicLink",
                mimeType = "vnd.android.document/directory",
                sizeBytes = null,
                lastModifiedEpochMillis = 1000L,
                isDirectory = true,
                relativePath = ""
            )
        )

        val enumerator = DefaultSafFolderEnumerator(
            queryChildren = { _, _ -> rootChildren },
            ioDispatcher = Dispatchers.Unconfined
        )

        val uri = TestUri("content://com.android.externalstorage.documents/tree/root")
        val result = enumerator.enumerate(uri)
        assertEquals(0, result.totalFilesCount)
        assertEquals(1, result.totalDirectoriesCount)
        assertTrue(result.errors.any { it.reason.contains("Cycle or duplicate") })
    }
}
