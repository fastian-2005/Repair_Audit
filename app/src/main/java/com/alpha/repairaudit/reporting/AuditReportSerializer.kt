package com.alpha.repairaudit.reporting

import com.alpha.repairaudit.core.model.EvidenceClassification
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
        val ov = document.overview
        val fi = document.fileIntegrity
        val mc = document.monitoringCoverage
        val aa = document.appActivity
        val lim = document.limitations
        return buildString {
            appendLine("REPAIR SESSION AUDIT REPORT ($EXPORT_POLICY_LOCAL_ONLY)")
            appendLine("========================================================================")
            appendLine("Report ID: ${ov.reportId}")
            appendLine("Session ID: ${ov.sessionId} | Status: ${ov.sessionStatus.name}")
            appendLine("Generated: ${SessionFormatters.formatTimestamp(ov.generatedAtEpochMillis)} | Exported: ${SessionFormatters.formatTimestamp(exportedAtEpochMillis)}")
            appendLine("Device: ${ov.deviceManufacturer ?: "Unknown"} ${ov.deviceModel ?: ""} | OS: ${ov.androidVersion ?: "Unknown"} (API ${ov.apiLevel ?: "?"}) | App: ${ov.appVersion ?: "Unknown"}")
            appendLine("Created: ${SessionFormatters.formatTimestamp(ov.createdAtEpochMillis)} | Started: ${SessionFormatters.formatTimestamp(ov.startedAtEpochMillis)}")
            appendLine("Ended: ${SessionFormatters.formatTimestamp(ov.endedAtEpochMillis)} | Duration: ${ov.durationMillis?.let { StandbyFormatters.formatDuration(it) } ?: "Ongoing / Not Ended"}")
            appendLine("File Scope Coverage: ${ov.fileScopeCoverage.name} (${ov.overallMonitoringCoverageLabel})")
            appendLine("Coverage Summary: ${ov.overallMonitoringCoverageDetail}")
            if (ov.hasPartialBaselineWarning && !ov.partialBaselineWarning.isNullOrBlank()) {
                appendLine("WARNING - PARTIAL BASELINE: ${ov.partialBaselineWarning}")
            }
            appendLine()
            appendLine("EVIDENCE CLASSIFICATIONS")
            appendLine("  OBSERVED: ${document.evidenceSummary.observedCount} | INFERRED (NOT CONFIRMED): ${document.evidenceSummary.inferredCount} | UNAVAILABLE: ${document.evidenceSummary.unavailableCount}")
            appendLine("  Note: INFERRED findings are derived from comparisons/heuristics and are NOT confirmed events.")
            appendLine()
            appendLine("APP ACTIVITY (${aa.totalEvents} events: ${aa.appLifecycleEventCount} app, ${aa.screenKeyguardEventCount} screen/keyguard)")
            aa.unavailableReason?.let { appendLine("  Unavailable Notice: $it") }
            aa.events.forEach { ev ->
                appendLine("  - [${ev.classification.name}] ${ev.appLabel} (${ev.packageName}) | ${ev.eventTypeLabel} @ ${SessionFormatters.formatTimestamp(ev.eventAtEpochMillis)} (${ev.eventAtEpochMillis})")
            }
            appendLine()
            appendLine("PACKAGE CHANGES")
            appendLine(PACKAGE_LIMITATIONS)
            document.packageSnapshots.forEach { appendLine("  Inventory ${it.phase}: ${it.inventory.visibility} at ${it.capturedAtEpochMillis}; ${it.inventory.packages.size} visible packages") }
            if (document.packageSnapshots.isEmpty()) appendLine("  Inventory status: UNAVAILABLE (no snapshots)")
            document.packageChanges.forEach { e ->
                val app = e.after ?: e.before
                appendLine("  [${e.classification}] ${e.type} | ${app?.appLabel ?: "label unavailable"} (${e.packageName}) | version ${e.before?.versionName ?: "unknown"}/${e.before?.versionCode ?: "unknown"} -> ${e.after?.versionName ?: "unknown"}/${e.after?.versionCode ?: "unknown"} | event time ${e.eventAtEpochMillis ?: "UNKNOWN"} | collected ${e.collectedAtEpochMillis}")
            }
            appendLine("FILE INTEGRITY (${fi.comparisonStatusLabel})")
            fi.baselineScan?.let { appendLine("  Baseline Scan: ${it.scanId} [${it.status.name}, completeScope=${it.isCompleteSelectedScope}, items=${it.itemCount}, hashed=${it.hashedCount}]") }
            fi.comparisonScan?.let { appendLine("  Comparison Scan: ${it.scanId} (${it.type.name}) [${it.status.name}, completeScope=${it.isCompleteSelectedScope}, items=${it.itemCount}, hashed=${it.hashedCount}]") }
            fi.cancelledOrFailedScanWarnings.forEach { appendLine("  Scan Warning: $it") }
            appendFileCategory("Added Files (Inferred - Not Confirmed)", fi.addedFiles)
            appendFileCategory("Removed Files (Inferred - Not Confirmed)", fi.removedFiles)
            appendFileCategory("Modified Files", fi.modifiedFiles)
            appendFileCategory("Likely Renamed / Moved Files (Inferred - Not Confirmed)", fi.likelyRenamedOrMovedFiles)
            appendFileCategory("Duplicate Files by SHA-256 (Inferred)", fi.duplicateFiles)
            appendFileCategory("Unavailable / Unreadable Files (Unavailable)", fi.unavailableFiles)
            appendLine()
            appendLine("MONITORING COVERAGE")
            appendLine("USB_STATE is experimental and may be unavailable on this Android/OEM build. MTP/PTP modes are not proof that files were copied.")
            mc.usbObservations.forEach { u ->
                appendLine("  USB [${u.classification}] ${u.connectionState} | source=${u.modeSource} | configured=${u.configured ?: "UNKNOWN"} | MTP mode=${u.mtpEnabled ?: "UNKNOWN"} | PTP mode=${u.ptpEnabled ?: "UNKNOWN"} | ADB=${u.adbEnabled ?: "UNKNOWN"} | mode capability=${u.modeCapability} | event time=${u.eventAtEpochMillis ?: "UNKNOWN"} | collected=${u.collectedAtEpochMillis}")
                u.details?.let { appendLine("    $it") }
            }
            mc.collectors.forEach { c ->
                appendLine("  - Collector ${c.collector.displayName()}: worked=${c.worked} status=${c.status?.name ?: "NO_SIGNAL"}")
            }
            mc.permissions.forEach { p ->
                appendLine("  - Permission ${p.capability.name}${p.targetName?.let { " ($it)" } ?: ""}: ${p.status.name}")
            }
            mc.scans.forEach { s ->
                appendLine("  - Scan ${s.scanId} (${s.type.name}): ${s.status.name}, completeScope=${s.isCompleteSelectedScope}, items=${s.itemCount}, hashed=${s.hashedCount}")
                s.targetOutcomes.forEach { target ->
                    appendLine("    * Target ${target.targetName}: enumeration=${target.status.name}, access=${target.accessCoverage.name}${target.details?.let { " ($it)" } ?: ""}")
                }
            }
            mc.gaps.forEach { g ->
                appendLine("  - Gap ${g.id} [${g.collector.name} / ${g.reason.name} / ${g.recoveryState.name}]: ${g.unobservableStatement}")
            }
            appendLine()
            appendLine("LIMITATIONS & UNOBSERVABLE ACTIVITY")
            lim.entries.forEach { entry ->
                appendLine("  - [${entry.category}] ${entry.title}: ${entry.description}")
            }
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
            "PDF UNICODE REPRESENTATION: Non-ASCII characters are shown as \\uXXXX code units.\n$text"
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
            val locationText = if (!item.secondaryLocation.isNullOrBlank()) {
                "${item.secondaryLocation} -> ${item.location}"
            } else {
                item.location
            }
            appendLine(
                "    * [${item.classification.name}] ${item.displayName} @ $locationText " +
                    "(modified=${item.modifiedAtEpochMillis ?: "n/a"}, scanned=${item.scannedAtEpochMillis ?: "n/a"})"
            )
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
                else -> append("\\u")
                    .append(ch.code.toString(16).uppercase(Locale.US).padStart(4, '0'))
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
