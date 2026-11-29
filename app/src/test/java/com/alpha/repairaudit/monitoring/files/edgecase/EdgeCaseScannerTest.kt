package com.alpha.repairaudit.monitoring.files.edgecase

import android.net.TestUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class EdgeCaseScannerTest {

    private lateinit var runner: EdgeCaseTestRunner

    @Before
    fun setUp() {
        runner = EdgeCaseTestRunner(
            parseUri = { TestUri(it) },
            ioDispatcher = Dispatchers.Unconfined
        )
    }

    @Test
    fun testLargeFileStreaming_handlesLargeFileWithoutMemoryExhaustion() = runBlocking {
        val res = runner.testLargeFileStreaming()
        assertEquals(EdgeCaseType.LARGE_FILES, res.edgeCaseType)
        assertEquals(EdgeCaseTestStatus.PASSED, res.status)
        assertEquals(1, res.itemsProcessed)
        assertNull(res.failureDetails)
        assertTrue("Memory delta should be minimal", res.memoryAllocatedBytes < 10_000_000L)
    }

    @Test
    fun testNestedDirectoryDepthLimit_stopsAtMaxDepth50WithoutStackOverflow() = runBlocking {
        val res = runner.testNestedDirectoryDepthLimit()
        assertEquals(EdgeCaseType.NESTED_DIRECTORIES, res.edgeCaseType)
        assertEquals(EdgeCaseTestStatus.PASSED, res.status)
        assertEquals(50, res.itemsProcessed)
        assertNull(res.failureDetails)
    }

    @Test
    fun testCloudBackedStorageOffline_mapsFileNotFoundToCloudOfflineStatus() = runBlocking {
        val res = runner.testCloudBackedStorageOffline()
        assertEquals(EdgeCaseType.CLOUD_BACKED_STORAGE, res.edgeCaseType)
        assertEquals(EdgeCaseTestStatus.PASSED, res.status)
        assertNull(res.failureDetails)
    }

    @Test
    fun testUnreadableStreamHandling_mapsStreamFailureToReadErrorStatus() = runBlocking {
        val res = runner.testUnreadableStreamHandling()
        assertEquals(EdgeCaseType.UNREADABLE_FILES, res.edgeCaseType)
        assertEquals(EdgeCaseTestStatus.PASSED, res.status)
        assertNull(res.failureDetails)
    }

    @Test
    fun testRevokedPermissionsHandling_mapsSecurityExceptionToPermissionDeniedStatus() = runBlocking {
        val res = runner.testRevokedPermissionsHandling()
        assertEquals(EdgeCaseType.REVOKED_PERMISSIONS, res.edgeCaseType)
        assertEquals(EdgeCaseTestStatus.PASSED, res.status)
        assertNull(res.failureDetails)
    }

    @Test
    fun testMovedOrDeletedFolderHandling_mapsMissingFolderToProviderUnavailableStatus() = runBlocking {
        val res = runner.testMovedOrDeletedFolderHandling()
        assertEquals(EdgeCaseType.MOVED_FOLDERS, res.edgeCaseType)
        assertEquals(EdgeCaseTestStatus.PASSED, res.status)
        assertNull(res.failureDetails)
    }

    @Test
    fun testUnavailableProviderHandling_mapsNullStreamToProviderUnavailableStatus() = runBlocking {
        val res = runner.testUnavailableProviderHandling()
        assertEquals(EdgeCaseType.UNAVAILABLE_PROVIDERS, res.edgeCaseType)
        assertEquals(EdgeCaseTestStatus.PASSED, res.status)
        assertNull(res.failureDetails)
    }

    @Test
    fun runDiagnosticSuite_executesAll7SimulatedCasesAndConfirmsResilience() = runBlocking {
        val report = runner.runDiagnosticSuite()
        assertEquals(7, report.totalCases)
        assertEquals(7, report.passedCount)
        assertEquals(0, report.failedCount)
        assertTrue(report.isResilientNoCrashes)

        val testedTypes = report.results.map { it.edgeCaseType }.toSet()
        assertEquals(EdgeCaseType.entries.toSet(), testedTypes)
    }

    @Test
    fun runDiagnosticSuite_executesOffCallerThreadOnIoDispatcher() = runBlocking {
        val callerThreadName = Thread.currentThread().name
        var uriParseThreadName: String? = null

        val ioRunner = EdgeCaseTestRunner(
            parseUri = { uriStr ->
                uriParseThreadName = Thread.currentThread().name
                TestUri(uriStr)
            },
            ioDispatcher = Dispatchers.IO
        )

        val report = ioRunner.runDiagnosticSuite()
        assertEquals(7, report.passedCount)
        assertTrue(uriParseThreadName != null)
        assertNotEquals("Simulated self-test suite must execute off caller thread", callerThreadName, uriParseThreadName)
    }

    @Test
    fun runDiagnosticSuite_unexpectedExceptionInScenario_doesNotCrashSuite() = runBlocking {
        val crashingRunner = EdgeCaseTestRunner(
            parseUri = { throw IllegalStateException("Unexpected URI parser failure") },
            ioDispatcher = Dispatchers.Unconfined
        )

        val report = crashingRunner.runDiagnosticSuite()
        assertEquals(7, report.totalCases)
        assertEquals(7, report.failedCount)
        assertFalse(report.isResilientNoCrashes)
        assertTrue(report.results.all { it.status == EdgeCaseTestStatus.FAILED && it.failureDetails?.contains("Unexpected exception") == true })
    }

    @Test
    fun runDiagnosticSuite_cancellationException_propagates() = runBlocking {
        val cancellingRunner = EdgeCaseTestRunner(
            parseUri = { throw CancellationException("Suite cancelled") },
            ioDispatcher = Dispatchers.Unconfined
        )

        try {
            cancellingRunner.runDiagnosticSuite()
            fail("Expected CancellationException to propagate")
        } catch (ce: CancellationException) {
            assertEquals("Suite cancelled", ce.localizedMessage)
        }
    }
}
