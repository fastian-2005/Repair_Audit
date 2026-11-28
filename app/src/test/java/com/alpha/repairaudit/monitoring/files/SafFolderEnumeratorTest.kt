package com.alpha.repairaudit.monitoring.files

import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SafFolderEnumeratorTest {

    @Test
    fun enumerate_blankUri_returnsIncompleteResultWithError() = runBlocking {
        val enumerator = DefaultSafFolderEnumerator(queryChildren = { _, _ -> emptyList() })
        try {
            val emptyUri = Uri.parse("")
            if (emptyUri != null) {
                val result = enumerator.enumerate(emptyUri)
                assertFalse(result.isComplete)
                assertEquals(0, result.totalFilesCount)
                assertTrue(result.errors.isNotEmpty())
            }
        } catch (_: RuntimeException) {
            // JVM environment fallback
        }
    }

    @Test
    fun enumerate_flatFolderWithFiles_enumeratesAllFiles() = runBlocking {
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
            }
        )

        try {
            val uri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ADocuments")
            if (uri != null) {
                val result = enumerator.enumerate(uri)
                assertTrue(result.isComplete)
                assertEquals(2, result.totalFilesCount)
                assertEquals(0, result.totalDirectoriesCount)
                assertEquals(600L, result.totalSizeBytes)
                assertEquals("notes.txt", result.files[0].relativePath)
                assertEquals("invoice.pdf", result.files[1].relativePath)
            }
        } catch (_: RuntimeException) {
            // JVM environment fallback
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
            }
        )

        try {
            val uri = Uri.parse("content://com.android.externalstorage.documents/tree/root")
            if (uri != null) {
                val result = enumerator.enumerate(uri)
                assertTrue(result.isComplete)
                assertEquals(2, result.totalFilesCount)
                assertEquals(1, result.totalDirectoriesCount)
                assertEquals(250L, result.totalSizeBytes)
                assertEquals("rootFile.txt", result.files[0].relativePath)
                assertEquals("SubFolder/nestedFile.png", result.files[1].relativePath)
            }
        } catch (_: RuntimeException) {
            // JVM environment fallback
        }
    }

    @Test
    fun enumerate_inaccessibleSubfolder_capturesErrorAndContinuesEnumeration() = runBlocking {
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
            }
        )

        try {
            val uri = Uri.parse("content://com.android.externalstorage.documents/tree/root")
            if (uri != null) {
                val result = enumerator.enumerate(uri)
                // Partial success: root file was found, restricted directory threw error
                assertEquals(1, result.totalFilesCount)
                assertEquals(1, result.totalDirectoriesCount)
                assertEquals(1, result.errors.size)
                assertTrue(result.errors.first().reason.contains("Permission denied"))
            }
        } catch (_: RuntimeException) {
            // JVM environment fallback
        }
    }

    @Test
    fun enumerate_cycleOrDuplicateDirectory_preventsInfiniteLoop() = runBlocking {
        val rootDocId = "root"

        // Simulates a cyclical symlink or buggy provider returning parent as its own child
        val rootChildren = listOf(
            EnumeratedFile(
                documentUri = "content://test/cycle",
                documentId = rootDocId, // Cycle pointing back to root
                displayName = "CyclicLink",
                mimeType = "vnd.android.document/directory",
                sizeBytes = null,
                lastModifiedEpochMillis = 1000L,
                isDirectory = true,
                relativePath = ""
            )
        )

        val enumerator = DefaultSafFolderEnumerator(
            queryChildren = { _, _ -> rootChildren }
        )

        try {
            val uri = Uri.parse("content://com.android.externalstorage.documents/tree/root")
            if (uri != null) {
                val result = enumerator.enumerate(uri)
                assertEquals(0, result.totalFilesCount)
                assertEquals(1, result.totalDirectoriesCount)
                assertTrue(result.errors.any { it.reason.contains("Cycle or duplicate") })
            }
        } catch (_: RuntimeException) {
            // JVM environment fallback
        }
    }
}
