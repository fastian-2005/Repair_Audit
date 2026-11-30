package com.alpha.repairaudit.monitoring.files

import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.core.model.FileScanItem
import com.alpha.repairaudit.core.model.ScanType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IncrementalScannerTest {

    private val scanner = IncrementalScanner()

    private fun priorItem(
        id: String = "item-1",
        scanRunId: String = "baseline-s1",
        targetId: String = "target-1",
        documentUri: String? = "content://docs/file1",
        providerItemId: String? = "doc-1",
        displayName: String? = "report.pdf",
        mimeType: String? = "application/pdf",
        sizeBytes: Long? = 1024L,
        modifiedAtEpochMillis: Long? = 1_700_000_000_000L,
        sha256: String? = "a".repeat(64),
        hashStatus: FileHashStatus = FileHashStatus.SUCCESS,
        accessStatus: FileAccessStatus = FileAccessStatus.READABLE,
        scannedAtEpochMillis: Long = 1_700_000_010_000L,
        details: String? = null
    ): FileScanItem = FileScanItem(
        id = id,
        scanRunId = scanRunId,
        sessionId = "s1",
        targetId = targetId,
        displayName = displayName,
        documentUri = documentUri,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        createdAtEpochMillis = null,
        modifiedAtEpochMillis = modifiedAtEpochMillis,
        sha256 = sha256,
        hashStatus = hashStatus,
        accessStatus = accessStatus,
        scannedAtEpochMillis = scannedAtEpochMillis,
        classification = if (hashStatus == FileHashStatus.SUCCESS) {
            EvidenceClassification.OBSERVED
        } else {
            EvidenceClassification.UNAVAILABLE
        },
        details = details,
        providerItemId = providerItemId
    )

    private fun candidate(
        targetId: String = "target-1",
        documentUri: String? = "content://docs/file1",
        providerItemId: String? = "doc-1",
        displayName: String? = "report.pdf",
        mimeType: String? = "application/pdf",
        sizeBytes: Long? = 1024L,
        modifiedAtEpochMillis: Long? = 1_700_000_000_000L,
        isTrashedHint: Boolean? = null,
        isDirectory: Boolean = false,
        accessStatus: FileAccessStatus = FileAccessStatus.READABLE
    ): IncrementalCandidate = IncrementalCandidate(
        targetId = targetId,
        documentUri = documentUri,
        providerItemId = providerItemId,
        displayName = displayName,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        modifiedAtEpochMillis = modifiedAtEpochMillis,
        isTrashedHint = isTrashedHint,
        isDirectory = isDirectory,
        accessStatus = accessStatus
    )

    @Test
    fun lookupIndex_prefersNewestTimestampAndSuccessfulHashOnTie() {
        val older = priorItem(id = "old", scannedAtEpochMillis = 100L, sha256 = "1".repeat(64))
        val tieFailed = priorItem(
            id = "tie-fail",
            scannedAtEpochMillis = 200L,
            sha256 = null,
            hashStatus = FileHashStatus.READ_ERROR,
            accessStatus = FileAccessStatus.READ_ERROR
        )
        val tieSuccess = priorItem(id = "tie-ok", scannedAtEpochMillis = 200L, sha256 = "2".repeat(64))

        val index = IncrementalLookupIndex.fromPriorItems(listOf(tieSuccess, older, tieFailed))
        val found = index.findPrior("target-1", "content://docs/file1", "doc-1")
        assertEquals("tie-ok", found?.id)
        assertEquals("2".repeat(64), found?.sha256)
    }

    @Test
    fun lookupIndex_fallsBackToProviderItemIdWhenUriMissing() {
        val item = priorItem(documentUri = null, providerItemId = "media-42")
        val index = IncrementalLookupIndex.fromPriorItems(listOf(item))
        val found = index.findPrior("target-1", "content://media/different", "media-42")
        assertEquals("item-1", found?.id)
    }

    @Test
    fun evaluate_baselineAndFinalRequireFullScanByDefault() {
        val index = IncrementalLookupIndex.fromPriorItems(listOf(priorItem()))
        val cand = candidate()

        val baselineDecision = scanner.evaluate(cand, index, ScanType.BASELINE)
        assertTrue(baselineDecision is IncrementalDecision.RequiresExamination)
        assertEquals(IncrementalReason.FULL_SCAN_REQUIRED, baselineDecision.reason)

        val finalDecision = scanner.evaluate(cand, index, ScanType.FINAL)
        assertTrue(finalDecision is IncrementalDecision.RequiresExamination)
        assertEquals(IncrementalReason.FULL_SCAN_REQUIRED, finalDecision.reason)
    }

    @Test
    fun evaluate_periodicReusesHashWhenMetadataSizeAndTimestampMatch() {
        val prior = priorItem(details = "relativePath=Documents/; isTrashed=false")
        val index = IncrementalLookupIndex.fromPriorItems(listOf(prior))
        val cand = candidate(isTrashedHint = false)

        val decision = scanner.evaluate(cand, index, ScanType.PERIODIC)
        assertTrue(decision is IncrementalDecision.ReusePriorHash)
        val reused = decision as IncrementalDecision.ReusePriorHash
        assertEquals(prior.sha256, reused.reusedHashInfo.sha256)
        assertEquals(prior.scanRunId, reused.reusedHashInfo.priorScanRunId)
        assertEquals(prior.id, reused.reusedHashInfo.priorItemId)
        assertEquals(IncrementalReason.METADATA_AND_SIZE_UNCHANGED, reused.reason)
    }

    @Test
    fun evaluate_recoveryScanAlsoAllowsIncrementalReuse() {
        val prior = priorItem()
        val index = IncrementalLookupIndex.fromPriorItems(listOf(prior))
        val decision = scanner.evaluate(candidate(), index, ScanType.RECOVERY)
        assertTrue(decision is IncrementalDecision.ReusePriorHash)
    }

    @Test
    fun evaluate_detectsNewFileWhenNotInIndex() {
        val decision = scanner.evaluate(candidate(), IncrementalLookupIndex.EMPTY, ScanType.PERIODIC)
        assertTrue(decision is IncrementalDecision.RequiresExamination)
        assertEquals(IncrementalReason.NEW_FILE, decision.reason)
    }

    @Test
    fun evaluate_retriesWhenPriorHashWasUnsuccessful() {
        val prior = priorItem(
            sha256 = null,
            hashStatus = FileHashStatus.CLOUD_ITEM_OFFLINE,
            accessStatus = FileAccessStatus.CLOUD_ITEM_OFFLINE
        )
        val index = IncrementalLookupIndex.fromPriorItems(listOf(prior))
        val decision = scanner.evaluate(candidate(), index, ScanType.PERIODIC)
        assertTrue(decision is IncrementalDecision.RequiresExamination)
        assertEquals(IncrementalReason.PRIOR_HASH_UNSUCCESSFUL, decision.reason)
    }

    @Test
    fun evaluate_detectsSizeChangeOrMissingSize() {
        val index = IncrementalLookupIndex.fromPriorItems(listOf(priorItem(sizeBytes = 1024L)))

        val changed = scanner.evaluate(candidate(sizeBytes = 2048L), index, ScanType.PERIODIC)
        assertEquals(IncrementalReason.SIZE_MISSING_OR_CHANGED, changed.reason)

        val missing = scanner.evaluate(candidate(sizeBytes = null), index, ScanType.PERIODIC)
        assertEquals(IncrementalReason.SIZE_MISSING_OR_CHANGED, missing.reason)
    }

    @Test
    fun evaluate_detectsModifiedTimestampChangeOrMissing() {
        val index = IncrementalLookupIndex.fromPriorItems(listOf(priorItem(modifiedAtEpochMillis = 1_700_000_000_000L)))

        val changed = scanner.evaluate(candidate(modifiedAtEpochMillis = 1_700_000_005_000L), index, ScanType.PERIODIC)
        assertEquals(IncrementalReason.MODIFIED_TIMESTAMP_MISSING_OR_CHANGED, changed.reason)

        val missing = scanner.evaluate(candidate(modifiedAtEpochMillis = null), index, ScanType.PERIODIC)
        assertEquals(IncrementalReason.MODIFIED_TIMESTAMP_MISSING_OR_CHANGED, missing.reason)
    }

    @Test
    fun evaluate_detectsMetadataChangesInNameMimeOrTrashedState() {
        val prior = priorItem(details = "isTrashed=false")
        val index = IncrementalLookupIndex.fromPriorItems(listOf(prior))

        val renamed = scanner.evaluate(
            candidate(displayName = "renamed.pdf", isTrashedHint = false),
            index,
            ScanType.PERIODIC
        )
        assertEquals(IncrementalReason.METADATA_CHANGED, renamed.reason)

        val mimeChanged = scanner.evaluate(
            candidate(mimeType = "application/octet-stream", isTrashedHint = false),
            index,
            ScanType.PERIODIC
        )
        assertEquals(IncrementalReason.METADATA_CHANGED, mimeChanged.reason)

        val trashedChanged = scanner.evaluate(
            candidate(isTrashedHint = true),
            index,
            ScanType.PERIODIC
        )
        assertEquals(IncrementalReason.METADATA_CHANGED, trashedChanged.reason)
    }

    @Test
    fun evaluate_marksDirectoriesAndInaccessibleCandidates() {
        val index = IncrementalLookupIndex.fromPriorItems(listOf(priorItem()))

        val dirDecision = scanner.evaluate(candidate(isDirectory = true), index, ScanType.PERIODIC)
        assertEquals(IncrementalReason.CURRENT_ITEM_INACCESSIBLE, dirDecision.reason)

        val errorDecision = scanner.evaluate(
            candidate(accessStatus = FileAccessStatus.PERMISSION_DENIED),
            index,
            ScanType.PERIODIC
        )
        assertEquals(IncrementalReason.CURRENT_ITEM_INACCESSIBLE, errorDecision.reason)
    }

    @Test
    fun extractIsTrashedHint_parsesBooleanFlagsSafely() {
        assertEquals(true, IncrementalScanner.extractIsTrashedHint("isTrashed=true; size=10"))
        assertEquals(false, IncrementalScanner.extractIsTrashedHint("relativePath=DCIM/; isTrashed=false"))
        assertNull(IncrementalScanner.extractIsTrashedHint("relativePath=DCIM/"))
        assertNull(IncrementalScanner.extractIsTrashedHint(null))
    }
}
