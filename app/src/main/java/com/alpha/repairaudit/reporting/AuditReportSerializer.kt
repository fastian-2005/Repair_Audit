package com.alpha.repairaudit.reporting

import com.alpha.repairaudit.core.model.EvidenceClassification
import com.alpha.repairaudit.ui.components.*
import com.alpha.repairaudit.ui.sessions.SessionFormatters
import com.alpha.repairaudit.ui.sessions.SessionFormatters.displayName
import com.alpha.repairaudit.ui.standby.StandbyFormatters
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * B9.7 – Deterministic local-only serializer for [AuditReportDocument] supporting
 * [com.alpha.repairaudit.core.model.ReportExportFormat.JSON] and
 * [com.alpha.repairaudit.core.model.ReportExportFormat.PDF].
 *
 * Implemented with pure Kotlin/JVM serialization (zero platform-stub dependencies) so
 * both Android runtime and JVM verification tests produce byte-identical output.
 */
object AuditReportSerializer {

    const val PACKAGE_LIMITATIONS = "Package inventory covers visible apps in the current profile only; it is not a guarantee of all installed apps. Inferred inventory differences have unknown event times and cannot reconstruct transient install/uninstall activity. Updates and component configuration changes do not prove APK tampering or internal app data changes."
    private fun packageMap(p: com.alpha.repairaudit.core.model.InstalledPackage): Map<String, Any?> = linkedMapOf(
        "packageName" to p.packageName, "appLabel" to p.appLabel, "versionName" to p.versionName,
        "versionCode" to p.versionCode, "metadataStatus" to p.metadataStatus.name,
        "firstInstallAtEpochMillis" to p.firstInstallAtEpochMillis, "lastUpdateAtEpochMillis" to p.lastUpdateAtEpochMillis,
        "enabledState" to p.enabledState, "componentStates" to p.componentStates)
    const val EXPORT_POLICY_LOCAL_ONLY = "LOCAL_ONLY_NO_EXTERNAL_UPLOAD"

    fun toJson(
        document: AuditReportDocument,
        exportedAtEpochMillis: Long
    ): String {
        val ov = document.overview
        val fi = document.fileIntegrity
        val mc = document.monitoringCoverage

        val root = linkedMapOf<String, Any?>(
            "schemaVersion" to 1,
            "exportPolicy" to EXPORT_POLICY_LOCAL_ONLY,
            "exportedAtEpochMillis" to exportedAtEpochMillis,
            "overview" to linkedMapOf<String, Any?>(
                "reportId" to ov.reportId,
                "generatedAtEpochMillis" to ov.generatedAtEpochMillis,
                "sessionId" to ov.sessionId,
                "sessionStatus" to ov.sessionStatus.name,
                "createdAtEpochMillis" to ov.createdAtEpochMillis,
                "startedAtEpochMillis" to ov.startedAtEpochMillis,
                "finalScanRequestedAtEpochMillis" to ov.finalScanRequestedAtEpochMillis,
                "endedAtEpochMillis" to ov.endedAtEpochMillis,
                "durationMillis" to ov.durationMillis,
                "fileScopeCoverage" to ov.fileScopeCoverage.name,
                "overallMonitoringCoverageLabel" to ov.overallMonitoringCoverageLabel,
                "overallMonitoringCoverageDetail" to ov.overallMonitoringCoverageDetail,
                "hasPartialBaselineWarning" to ov.hasPartialBaselineWarning,
                "partialBaselineWarning" to ov.partialBaselineWarning,
                "watchedAppCount" to ov.watchedAppCount,
                "scanTargetCount" to ov.scanTargetCount,
                "standbyEnabledBeforeSession" to ov.standbyEnabledBeforeSession,
                "device" to linkedMapOf<String, Any?>(
                    "manufacturer" to ov.deviceManufacturer,
                    "model" to ov.deviceModel,
                    "androidVersion" to ov.androidVersion,
                    "apiLevel" to ov.apiLevel,
                    "appVersion" to ov.appVersion,
                    "observedAtEpochMillis" to ov.deviceObservedAtEpochMillis
                )
            ),
            "evidenceClassifications" to linkedMapOf<String, Any?>(
                EvidenceClassification.OBSERVED.name to document.evidenceSummary.observedCount,
                EvidenceClassification.INFERRED.name to document.evidenceSummary.inferredCount,
                EvidenceClassification.UNAVAILABLE.name to document.evidenceSummary.unavailableCount,
                "evidenceRecordCount" to document.evidenceSummary.evidenceRecordCount,
                "inferredDisclaimer" to
                    "INFERRED findings are derived from scan comparisons or heuristics and are NOT confirmed events."
            ),
            "packageMonitoring" to linkedMapOf<String, Any?>(
                "limitations" to PACKAGE_LIMITATIONS,
                "inventoryStatus" to if (document.packageSnapshots.isEmpty()) "UNAVAILABLE" else if (document.packageSnapshots.size < 2) "PARTIAL" else "CAPTURED_VISIBLE_SCOPE",
                "snapshots" to document.packageSnapshots.map { snap -> linkedMapOf<String, Any?>(
                    "phase" to snap.phase.name, "capturedAtEpochMillis" to snap.capturedAtEpochMillis,
                    "visibility" to snap.inventory.visibility.name, "packages" to snap.inventory.packages.map(::packageMap)) },
                "events" to document.packageChanges.map { e -> linkedMapOf<String, Any?>(
                    "id" to e.id, "sessionId" to e.sessionId, "packageName" to e.packageName, "eventType" to e.type.name,
                    "eventAtEpochMillis" to e.eventAtEpochMillis, "eventTimeStatus" to if (e.eventAtEpochMillis == null) "UNKNOWN" else "RECEIVED_AT",
                    "collectedAtEpochMillis" to e.collectedAtEpochMillis, "classification" to e.classification.name,
                    "before" to e.before?.let(::packageMap), "after" to e.after?.let(::packageMap)) }
            ),
            "appActivity" to linkedMapOf<String, Any?>(
                "totalEvents" to document.appActivity.totalEvents,
                "appLifecycleEventCount" to document.appActivity.appLifecycleEventCount,
                "screenKeyguardEventCount" to document.appActivity.screenKeyguardEventCount,
                "watchedAppEventCount" to document.appActivity.watchedAppEventCount,
                "unavailableReason" to document.appActivity.unavailableReason,
                "appSummaries" to document.appActivity.appSummaries.map { row ->
                    linkedMapOf<String, Any?>(
                        "packageName" to row.packageName,
                        "appLabel" to row.appLabel,
                        "wasWatched" to row.wasWatched,
                        "eventCount" to row.eventCount,
                        "firstEventAtEpochMillis" to row.firstEventAtEpochMillis,
                        "lastEventAtEpochMillis" to row.lastEventAtEpochMillis
                    )
                },
                "events" to document.appActivity.events.map { ev ->
                    linkedMapOf<String, Any?>(
                        "id" to ev.id,
                        "packageName" to ev.packageName,
                        "appLabel" to ev.appLabel,
                        "eventType" to ev.eventType.name,
                        "eventTypeLabel" to ev.eventTypeLabel,
                        "platformEventType" to ev.platformEventType,
                        "isScreenOrKeyguard" to ev.isScreenOrKeyguard,
                        "wasWatched" to ev.wasWatched,
                        "eventAtEpochMillis" to ev.eventAtEpochMillis,
                        "collectedAtEpochMillis" to ev.collectedAtEpochMillis,
                        "source" to ev.source.name,
                        "classification" to ev.classification.name
                    )
                }
            ),
            "fileIntegrity" to linkedMapOf<String, Any?>(
                "comparisonStatusLabel" to fi.comparisonStatusLabel,
                "isFinalComparison" to fi.isFinalComparison,
                "baselineScan" to fi.baselineScan?.toJsonMap(),
                "comparisonScan" to fi.comparisonScan?.toJsonMap(),
                "cancelledOrFailedScanWarnings" to fi.cancelledOrFailedScanWarnings,
                "addedFiles" to fi.addedFiles.toJsonList(),
                "removedFiles" to fi.removedFiles.toJsonList(),
                "modifiedFiles" to fi.modifiedFiles.toJsonList(),
                "likelyRenamedOrMovedFiles" to fi.likelyRenamedOrMovedFiles.toJsonList(),
                "duplicateFiles" to fi.duplicateFiles.toJsonList(),
                "unavailableFiles" to fi.unavailableFiles.toJsonList()
            ),
            "monitoringCoverage" to linkedMapOf<String, Any?>(
                "collectors" to mc.collectors.map { c ->
                    linkedMapOf<String, Any?>(
                        "collector" to c.collector.name,
                        "worked" to c.worked,
                        "status" to c.status?.name,
                        "checkedAtEpochMillis" to c.checkedAtEpochMillis,
                        "lastSuccessfulCollectionAtEpochMillis" to c.lastSuccessfulCollectionAtEpochMillis,
                        "details" to c.details
                    )
                },
                "permissionsCapturedAtEpochMillis" to mc.permissionsCapturedAtEpochMillis,
                "permissions" to mc.permissions.map { p ->
                    linkedMapOf<String, Any?>(
                        "capability" to p.capability.name,
                        "targetId" to p.targetId,
                        "targetName" to p.targetName,
                        "status" to p.status.name,
                        "checkedAtEpochMillis" to p.checkedAtEpochMillis,
                        "details" to p.details
                    )
                },
                "scans" to mc.scans.map { s ->
                    linkedMapOf<String, Any?>(
                        "scanId" to s.scanId,
                        "type" to s.type.name,
                        "status" to s.status.name,
                        "requestedAtEpochMillis" to s.requestedAtEpochMillis,
                        "startedAtEpochMillis" to s.startedAtEpochMillis,
                        "endedAtEpochMillis" to s.endedAtEpochMillis,
                        "itemCount" to s.itemCount,
                        "hashedCount" to s.hashedCount,
                        "isCompleteSelectedScope" to s.isCompleteSelectedScope,
                        "details" to s.details,
                        "targetOutcomes" to s.targetOutcomes.map { t ->
                            linkedMapOf<String, Any?>(
                                "targetId" to t.targetId,
                                "targetName" to t.targetName,
                                "targetType" to t.targetType?.name,
                                "status" to t.status.name,
                                "enumeratedCount" to t.enumeratedCount,
                                "hashedCount" to t.hashedCount,
                                "accessCoverage" to t.accessCoverage.name,
                                "details" to t.details
                            )
                        }
                    )
                },
                "gaps" to mc.gaps.map { g ->
                    linkedMapOf<String, Any?>(
                        "id" to g.id,
                        "collector" to g.collector.name,
                        "reason" to g.reason.name,
                        "recoveryState" to g.recoveryState.name,
                        "intervalKnowledge" to g.intervalKnowledge.name,
                        "startedAtEpochMillis" to g.startedAtEpochMillis,
                        "endedAtEpochMillis" to g.endedAtEpochMillis,
                        "detectedAtEpochMillis" to g.detectedAtEpochMillis,
                        "details" to g.details,
                        "unobservableStatement" to g.unobservableStatement
                    )
                },
                "usbObservations" to mc.usbObservations.map { u ->
                    linkedMapOf<String, Any?>(
                        "id" to u.id,
                        "connectionState" to u.connectionState.name,
                        "usbPowerPresent" to u.usbPowerPresent,
                        "configured" to u.configured,
                        "adbEnabled" to u.adbEnabled,
                        "modeCapability" to u.modeCapability.name,
                        "modeInterpretation" to "Experimental detected modes only; not proof that files were copied.",
                        "mtpEnabled" to u.mtpEnabled,
                        "ptpEnabled" to u.ptpEnabled,
                        "modeSource" to u.modeSource.name,
                        "eventAtEpochMillis" to u.eventAtEpochMillis,
                        "collectedAtEpochMillis" to u.collectedAtEpochMillis,
                        "classification" to u.classification.name,
                        "details" to u.details
                    )
                }
            ),
            "limitations" to linkedMapOf<String, Any?>(
                "inaccessibleFileScopes" to document.limitations.inaccessibleFileScopes,
                "unavailableAppActivityNotes" to document.limitations.unavailableAppActivityNotes,
                "monitoringGapNotes" to document.limitations.monitoringGapNotes,
                "usbAndMtpLimitations" to document.limitations.usbAndMtpLimitations,
                "generalLimitations" to document.limitations.generalLimitations
            )
        )

        return buildString {
            appendJsonValue(root, indentLevel = 0)
        }
    }

    fun toPlainTextReport(
        document: AuditReportDocument,
        exportedAtEpochMillis: Long
    ): String {
        val overview = document.overview
        val files = document.fileIntegrity
        return buildString {
            appendLine("REPAIR AUDIT - YOUR REPAIR REPORT")
            appendLine("Made: ${SessionFormatters.formatTimestamp(overview.generatedAtEpochMillis)}")
            appendLine("Saved: ${SessionFormatters.formatTimestamp(exportedAtEpochMillis)}")
            appendLine("Repair check: ${friendlyStatus(overview.sessionStatus.name)}")
            appendLine("Phone: ${listOfNotNull(overview.deviceManufacturer, overview.deviceModel).joinToString(" ").ifBlank { "Not known" }}")
            appendLine("Started: ${SessionFormatters.formatTimestamp(overview.startedAtEpochMillis)}")
            appendLine("Finished: ${SessionFormatters.formatTimestamp(overview.endedAtEpochMillis)}")
            appendLine(if (overview.fileScopeCoverage == com.alpha.repairaudit.core.model.ReportCoverage.COMPLETE_SELECTED_SCOPE)
                "All selected files could be checked." else "Some selected files could not be checked.")
            appendLine()
            appendLine("APPS OPENED")
            if (document.appActivity.events.isEmpty()) appendLine("No app activity was recorded.")
            document.appActivity.events.forEach {
                val name = if (it.isScreenOrKeyguard) "Phone" else friendlyAppName(it.appLabel, it.packageName)
                appendLine("- $name: ${activityName(it.eventType)} at ${SessionFormatters.formatTimestamp(it.eventAtEpochMillis)}")
            }
            appendLine()
            appendLine("APPS ADDED, REMOVED OR UPDATED")
            if (document.packageChanges.isEmpty()) appendLine("No app changes were recorded.")
            document.packageChanges.forEach {
                val action = when (it.type) {
                    com.alpha.repairaudit.core.model.PackageChangeType.APP_INSTALLED -> "App added"
                    com.alpha.repairaudit.core.model.PackageChangeType.APP_UNINSTALLED -> "App removed"
                    com.alpha.repairaudit.core.model.PackageChangeType.APP_UPDATED -> "App updated"
                    com.alpha.repairaudit.core.model.PackageChangeType.APP_COMPONENTS_CHANGED -> "App settings changed"
                }
                appendLine("- ${friendlyAppName((it.after ?: it.before)?.appLabel, it.packageName)}: $action")
                appendLine("  ${it.eventAtEpochMillis?.let { time -> SessionFormatters.formatTimestamp(time) } ?: "Exact time not known"}")
            }
            appendLine()
            appendLine("FILE CHANGES")
            appendLine("Possible changes were found by comparing your files before and after repair.")
            appendFileCategory("New files", files.addedFiles)
            appendFileCategory("Files not found", files.removedFiles)
            appendFileCategory("Changed files", files.modifiedFiles)
            appendFileCategory("Possibly moved or renamed", files.likelyRenamedOrMovedFiles)
            appendFileCategory("Matching copies", files.duplicateFiles)
            appendFileCategory("Files that could not be checked", files.unavailableFiles)
            appendLine()
            appendLine("CABLE CONNECTIONS")
            if (document.monitoringCoverage.usbObservations.isEmpty()) appendLine("No cable connections were recorded.")
            document.monitoringCoverage.usbObservations.forEach {
                val message = usbMessage(it.connectionState, it.mtpEnabled, it.ptpEnabled)
                appendLine("- ${SessionFormatters.formatTimestamp(it.eventAtEpochMillis ?: it.collectedAtEpochMillis)}: ${message.title}. ${message.description}")
            }
            appendLine()
            appendLine("WHAT COULD BE CHECKED")
            document.monitoringCoverage.collectors.forEach {
                appendLine("- ${it.collector.displayName()}: ${it.status?.let { status -> friendlyStatus(status.name) } ?: "Not checked"}")
            }
            document.monitoringCoverage.permissions.forEach {
                val name = it.targetName?.let(::friendlyLocation) ?: capabilityName(it.capability)
                appendLine("- $name: ${friendlyStatus(it.status.name)}")
            }
            document.monitoringCoverage.scans.forEach {
                appendLine("- ${it.type.displayName()}: ${friendlyStatus(it.status.name)}, ${it.itemCount} files")
                it.targetOutcomes.forEach { target ->
                    appendLine("  ${friendlyLocation(target.targetName)}: ${friendlyStatus(target.status.name)}")
                }
            }
            document.monitoringCoverage.gaps.forEach {
                appendLine("- ${it.reason.displayName()}; noticed ${SessionFormatters.formatTimestamp(it.detectedAtEpochMillis)}. Some activity was not recorded.")
            }
            appendLine()
            appendLine("WHAT MAY BE MISSING")
            readableReportLimitations(document).forEach { appendLine("- $it") }
        }
    }

    /**
     * Generates a valid, multi-page PDF 1.4 document locally with zero platform Bitmap dependencies.
     */
    fun toPdfBytes(
        document: AuditReportDocument,
        exportedAtEpochMillis: Long
    ): ByteArray {
        val text = toPlainTextReport(document, exportedAtEpochMillis)
        val containsNonAscii = text.any { it.code > 127 }
        val disclosedText = if (containsNonAscii) {
            "Some names cannot be shown fully in this saved copy. Open the report in the app to read the original names.\n$text"
        } else {
            text
        }
        val wrappedLines = wrapLines(disclosedText)
        val linesPerPage = 46
        val pages = if (wrappedLines.isEmpty()) listOf(listOf("Empty Report")) else wrappedLines.chunked(linesPerPage)

        val out = ByteArrayOutputStream()
        fun writeAscii(s: String) {
            out.write(s.toByteArray(StandardCharsets.US_ASCII))
        }

        writeAscii("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()

        val pageObjIds = pages.indices.map { 4 + it * 2 }

        offsets += out.size()
        writeAscii("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")

        offsets += out.size()
        writeAscii("2 0 obj\n<< /Type /Pages /Kids [${pageObjIds.joinToString(" ") { "$it 0 R" }}] /Count ${pages.size} >>\nendobj\n")

        offsets += out.size()
        writeAscii("3 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n")

        pages.forEachIndexed { pageIdx, pageLines ->
            val pageObjId = 4 + pageIdx * 2
            val contentObjId = 5 + pageIdx * 2

            val streamBuilder = StringBuilder()
            streamBuilder.append("BT\n/F1 9 Tf\n40 755 Td\n14 TL\n")
            pageLines.forEachIndexed { lineIdx, rawLine ->
                val safe = escapePdfText(sanitizeToAscii(rawLine))
                if (lineIdx == 0) {
                    streamBuilder.append("($safe) Tj\n")
                } else {
                    streamBuilder.append("T* ($safe) Tj\n")
                }
            }
            streamBuilder.append("T* (Page ${pageIdx + 1} of ${pages.size}) Tj\nET\n")
            val contentBytes = streamBuilder.toString().toByteArray(StandardCharsets.US_ASCII)

            offsets += out.size()
            writeAscii(
                "$pageObjId 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] " +
                    "/Resources << /Font << /F1 3 0 R >> >> /Contents $contentObjId 0 R >>\nendobj\n"
            )

            offsets += out.size()
            writeAscii("$contentObjId 0 obj\n<< /Length ${contentBytes.size} >>\nstream\n")
            out.write(contentBytes)
            writeAscii("\nendstream\nendobj\n")
        }

        val xrefOffset = out.size()
        val totalObjects = offsets.size + 1
        writeAscii("xref\n0 $totalObjects\n")
        writeAscii("0000000000 65535 f \n")
        offsets.forEach { offset ->
            writeAscii(String.format(Locale.US, "%010d 00000 n \n", offset))
        }
        writeAscii("trailer\n<< /Size $totalObjects /Root 1 0 R >>\nstartxref\n$xrefOffset\n%%EOF\n")

        return out.toByteArray()
    }

    private fun StringBuilder.appendFileCategory(title: String, items: List<ReportFileItemEntry>) {
        appendLine("  $title: ${items.size}")
        items.forEach { item ->
            val folder = friendlyLocation(item.location)
            val movedFrom = item.secondaryLocation?.let { " (previously in ${friendlyLocation(it)})" }.orEmpty()
            appendLine("    - ${friendlyFileName(item.displayName)} in $folder$movedFrom")
            appendLine("      ${findingDescription(item.changeType)}")
            appendLine("      Last changed: ${SessionFormatters.formatTimestamp(item.modifiedAtEpochMillis)}")
            appendLine("      Checked: ${SessionFormatters.formatTimestamp(item.scannedAtEpochMillis)}")
        }
    }

    private fun wrapLines(text: String): List<String> {
        val maxCharsPerLine = 88
        val result = mutableListOf<String>()
        text.lines().forEach { line ->
            if (line.length <= maxCharsPerLine) {
                result += line
            } else {
                var remaining = line
                while (remaining.length > maxCharsPerLine) {
                    val splitAt = remaining.lastIndexOf(' ', maxCharsPerLine).takeIf { it > maxCharsPerLine / 3 }
                        ?: maxCharsPerLine
                    result += remaining.substring(0, splitAt).trimEnd()
                    remaining = "  " + remaining.substring(splitAt).trimStart()
                }
                if (remaining.isNotBlank()) result += remaining
            }
        }
        return result
    }

    private fun sanitizeToAscii(input: String): String = buildString(input.length) {
        input.forEach { ch ->
            when (ch) {
                '—', '–' -> append('-')
                '→' -> append("->")
                '•' -> append('*')
                '“', '”' -> append('"')
                '‘', '’' -> append('\'')
                in ' '..'~' -> append(ch)
                else -> {
                    val simple = java.text.Normalizer.normalize(ch.toString(), java.text.Normalizer.Form.NFD)
                        .filter { it in ' '..'~' }
                    append(simple.ifEmpty { "?" })
                }
            }
        }
    }

    private fun escapePdfText(input: String): String = buildString(input.length) {
        input.forEach { ch ->
            when (ch) {
                '\\' -> append("\\\\")
                '(' -> append("\\(")
                ')' -> append("\\)")
                else -> append(ch)
            }
        }
    }

    private fun ReportScanRefSummary.toJsonMap(): Map<String, Any?> = linkedMapOf(
        "scanId" to scanId,
        "type" to type.name,
        "status" to status.name,
        "requestedAtEpochMillis" to requestedAtEpochMillis,
        "startedAtEpochMillis" to startedAtEpochMillis,
        "endedAtEpochMillis" to endedAtEpochMillis,
        "itemCount" to itemCount,
        "hashedCount" to hashedCount,
        "isCompleteSelectedScope" to isCompleteSelectedScope,
        "details" to details
    )

    private fun List<ReportFileItemEntry>.toJsonList(): List<Map<String, Any?>> = map { item ->
        linkedMapOf(
            "findingId" to item.findingId,
            "changeType" to item.changeType.name,
            "classification" to item.classification.name,
            "displayName" to item.displayName,
            "location" to item.location,
            "secondaryLocation" to item.secondaryLocation,
            "sizeBytes" to item.sizeBytes,
            "sha256" to item.sha256,
            "accessStatus" to item.accessStatus?.name,
            "hashStatus" to item.hashStatus?.name,
            "modifiedAtEpochMillis" to item.modifiedAtEpochMillis,
            "scannedAtEpochMillis" to item.scannedAtEpochMillis,
            "comparedAtEpochMillis" to item.comparedAtEpochMillis,
            "changeAtEpochMillis" to item.changeAtEpochMillis,
            "explanation" to item.explanation
        )
    }

    private fun StringBuilder.appendJsonValue(value: Any?, indentLevel: Int) {
        when (value) {
            null -> append("null")
            is Boolean -> append(if (value) "true" else "false")
            is Number -> append(value.toString())
            is String -> appendJsonString(value)
            is Map<*, *> -> {
                if (value.isEmpty()) {
                    append("{}")
                } else {
                    append("{\n")
                    val childIndent = indentLevel + 1
                    val entries = value.entries.toList()
                    entries.forEachIndexed { idx, (k, v) ->
                        appendIndent(childIndent)
                        appendJsonString(k.toString())
                        append(": ")
                        appendJsonValue(v, childIndent)
                        if (idx < entries.lastIndex) append(',')
                        append('\n')
                    }
                    appendIndent(indentLevel)
                    append('}')
                }
            }
            is Iterable<*> -> {
                val items = value.toList()
                if (items.isEmpty()) {
                    append("[]")
                } else {
                    append("[\n")
                    val childIndent = indentLevel + 1
                    items.forEachIndexed { idx, item ->
                        appendIndent(childIndent)
                        appendJsonValue(item, childIndent)
                        if (idx < items.lastIndex) append(',')
                        append('\n')
                    }
                    appendIndent(indentLevel)
                    append(']')
                }
            }
            else -> appendJsonString(value.toString())
        }
    }

    private fun StringBuilder.appendIndent(level: Int) {
        repeat(level * 2) { append(' ') }
    }

    private fun StringBuilder.appendJsonString(text: String) {
        append('"')
        text.forEach { ch ->
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        append(String.format(Locale.US, "\\u%04x", ch.code))
                    } else {
                        append(ch)
                    }
                }
            }
        }
        append('"')
    }
}
