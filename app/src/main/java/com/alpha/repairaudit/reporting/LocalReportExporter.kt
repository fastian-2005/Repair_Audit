package com.alpha.repairaudit.reporting

import com.alpha.repairaudit.core.model.ReportExportFormat
import com.alpha.repairaudit.core.model.ReportExportMetadata
import com.alpha.repairaudit.core.model.VerificationStatus
import com.alpha.repairaudit.core.repository.FileInventoryRepository
import com.alpha.repairaudit.core.repository.ReportDataProvider
import com.alpha.repairaudit.core.repository.SessionRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID

/**
 * B9.1 & B9.7 – Integration and strictly local-only report exporter.
 *
 * - Reads session, device, permission, app-activity, file-inventory, monitoring-health,
 *   monitoring-gap, USB observation, and evidence data exclusively through [ReportDataProvider].
 * - Exports reports locally (JSON or PDF) with SHA-256 integrity verification and persists
 *   [ReportExportMetadata] + [com.alpha.repairaudit.core.model.ReportSummary] locally.
 * - Never uploads reports or telemetry to any external service.
 */
class LocalReportExporter(
    private val reportDataProvider: ReportDataProvider,
    private val sessionRepository: SessionRepository,
    fileInventoryRepository: FileInventoryRepository? = null,
    private val assembler: AuditReportAssembler = AuditReportAssembler(fileInventoryRepository = fileInventoryRepository),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val fileBytesReader: (File) -> ByteArray = { it.readBytes() }
) {

    fun observeSessions() = sessionRepository.observeSessions()

    fun observeReport(sessionId: String): Flow<AuditReportDocument?> =
        reportDataProvider.observeReportData(sessionId).map { reportData ->
            reportData?.let { assembler.assemble(it) }
        }

    suspend fun getReport(sessionId: String): AuditReportDocument? {
        val data = reportDataProvider.getReportData(sessionId) ?: return null
        return assembler.assemble(data)
    }

    /**
     * Exports the report into app-private local storage ([baseDirectory]/reports/[sessionId]/...)
     * without uploading or transmitting data off the device.
     */
    suspend fun exportToLocalAppStorage(
        sessionId: String,
        format: ReportExportFormat,
        baseDirectory: File
    ): LocalExportResult = withContext(ioDispatcher) {
        try {
            val reportData = reportDataProvider.getReportData(sessionId)
                ?: return@withContext LocalExportResult.Failure("Repair session '$sessionId' was not found.")
            val document = assembler.assemble(reportData)
            val exportedAt = clock()
            val payloadBytes = serialize(document, format, exportedAt)
            val sha256 = sha256Hex(payloadBytes)

            val reportsDir = File(baseDirectory, "reports/${sanitizeFileName(sessionId)}")
            if (!reportsDir.exists() && !reportsDir.mkdirs()) {
                return@withContext LocalExportResult.Failure("Unable to create local reports directory.")
            }
            val extension = when (format) {
                ReportExportFormat.JSON -> "json"
                ReportExportFormat.PDF -> "pdf"
            }
            val outFile = File(reportsDir, "repair-audit-${sanitizeFileName(sessionId)}-$exportedAt.$extension")
            outFile.writeBytes(payloadBytes)
            val verification = verifyWrittenBytes(
                expectedSha256 = sha256,
                exportedAtEpochMillis = exportedAt,
                openInputStream = { fileBytesReader(outFile).inputStream() }
            )

            val summary = assembler.buildSummaryForPersistence(reportData, document)
            if (reportData.summary == null) {
                reportDataProvider.saveReportSummary(summary)
            }
            val metadata = ReportExportMetadata(
                id = "export-${idGenerator()}",
                reportId = summary.id,
                sessionId = sessionId,
                exportedAtEpochMillis = exportedAt,
                format = format,
                destinationUri = outFile.toURI().toString(),
                sha256 = sha256,
                verificationStatus = verification.status,
                verifiedAtEpochMillis = verification.verifiedAtEpochMillis
            )
            reportDataProvider.saveExportMetadata(metadata)

            LocalExportResult.Success(
                metadata = metadata,
                destinationDescription = outFile.absolutePath,
                bytesWritten = payloadBytes.size
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            LocalExportResult.Failure(
                "Local report export failed: ${ex.localizedMessage ?: ex::class.java.simpleName}"
            )
        }
    }

    /**
     * Exports the report directly to a caller-selected local SAF document stream
     * (e.g., `ActivityResultContracts.CreateDocument`) without any network transmission.
     */
    suspend fun exportToDestinationStream(
        sessionId: String,
        format: ReportExportFormat,
        destinationUri: String,
        openOutputStream: () -> OutputStream?,
        openInputStream: (() -> InputStream?)? = null
    ): LocalExportResult = withContext(ioDispatcher) {
        try {
            val reportData = reportDataProvider.getReportData(sessionId)
                ?: return@withContext LocalExportResult.Failure("Repair session '$sessionId' was not found.")
            val document = assembler.assemble(reportData)
            val exportedAt = clock()
            val payloadBytes = serialize(document, format, exportedAt)
            val sha256 = sha256Hex(payloadBytes)

            val stream = openOutputStream()
                ?: return@withContext LocalExportResult.Failure("Unable to open destination file stream for export.")
            stream.use { output ->
                output.write(payloadBytes)
                output.flush()
            }
            val verification = verifyWrittenBytes(
                expectedSha256 = sha256,
                exportedAtEpochMillis = exportedAt,
                openInputStream = openInputStream
            )

            val summary = assembler.buildSummaryForPersistence(reportData, document)
            if (reportData.summary == null) {
                reportDataProvider.saveReportSummary(summary)
            }
            val metadata = ReportExportMetadata(
                id = "export-${idGenerator()}",
                reportId = summary.id,
                sessionId = sessionId,
                exportedAtEpochMillis = exportedAt,
                format = format,
                destinationUri = destinationUri,
                sha256 = sha256,
                verificationStatus = verification.status,
                verifiedAtEpochMillis = verification.verifiedAtEpochMillis
            )
            reportDataProvider.saveExportMetadata(metadata)

            LocalExportResult.Success(
                metadata = metadata,
                destinationDescription = destinationUri,
                bytesWritten = payloadBytes.size
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            LocalExportResult.Failure(
                "Local report export failed: ${ex.localizedMessage ?: ex::class.java.simpleName}"
            )
        }
    }

    private fun serialize(
        document: AuditReportDocument,
        format: ReportExportFormat,
        exportedAtEpochMillis: Long
    ): ByteArray = when (format) {
        ReportExportFormat.JSON ->
            AuditReportSerializer.toJson(document, exportedAtEpochMillis).toByteArray(StandardCharsets.UTF_8)
        ReportExportFormat.PDF ->
            AuditReportSerializer.toPdfBytes(document, exportedAtEpochMillis)
    }

    private fun sanitizeFileName(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9._-]"), "_")

    private fun verifyWrittenBytes(
        expectedSha256: String,
        exportedAtEpochMillis: Long,
        openInputStream: (() -> InputStream?)?
    ): VerificationResult {
        if (openInputStream == null) {
            return VerificationResult(VerificationStatus.NOT_PERFORMED, null)
        }
        return try {
            val stream = openInputStream()
                ?: return VerificationResult(VerificationStatus.UNAVAILABLE, null)
            val actualSha256 = stream.use { sha256Hex(it.readBytes()) }
            if (actualSha256.equals(expectedSha256, ignoreCase = true)) {
                VerificationResult(VerificationStatus.VERIFIED, exportedAtEpochMillis)
            } else {
                VerificationResult(VerificationStatus.FAILED, null)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            VerificationResult(VerificationStatus.UNAVAILABLE, null)
        }
    }

    private data class VerificationResult(
        val status: VerificationStatus,
        val verifiedAtEpochMillis: Long?
    )

    companion object {
        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
