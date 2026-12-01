package com.alpha.repairaudit.data.local.mapper

import com.alpha.repairaudit.core.model.*
import com.alpha.repairaudit.data.local.entity.*
import org.json.JSONArray
import org.json.JSONObject

/** Android's platform org.json is used to avoid imposing an unapproved serialization plugin on the app. */
object EntityMappers {
    private fun JSONObject.putNullable(key: String, value: Any?): JSONObject = put(key, value ?: JSONObject.NULL)
    private fun JSONObject.stringOrNull(key: String): String? = if (!has(key) || isNull(key)) null else getString(key)
    private fun JSONObject.longOrNull(key: String): Long? = if (!has(key) || isNull(key)) null else getLong(key)
    private fun JSONObject.intOrNull(key: String): Int? = if (!has(key) || isNull(key)) null else getInt(key)
    private fun JSONObject.booleanOrNull(key: String): Boolean? = if (!has(key) || isNull(key)) null else getBoolean(key)
    private inline fun <reified T : Enum<T>> JSONObject.enum(key: String): T = enumValueOf(getString(key))
    private fun <T> JSONArray.values(block: JSONArray.(Int) -> T): List<T> = (0 until length()).map { block(this, it) }

    fun encodeWatchedApps(items: List<WatchedApp>): String = JSONArray().apply {
        items.forEach { put(JSONObject().put("packageName", it.packageName).putNullable("label", it.appLabelSnapshot)) }
    }.toString()
    fun decodeWatchedApps(json: String): List<WatchedApp> = JSONArray(json).values {
        getJSONObject(it).let { o -> WatchedApp(o.getString("packageName"), o.stringOrNull("label")) }
    }
    fun encodeTargets(items: List<ScanTarget>): String = JSONArray().apply {
        items.forEach { put(JSONObject().put("id", it.id).put("type", it.type.name).put("displayName", it.displayName).putNullable("uri", it.uri)) }
    }.toString()
    fun decodeTargets(json: String): List<ScanTarget> = JSONArray(json).values {
        getJSONObject(it).let { o -> ScanTarget(o.getString("id"), o.enum("type"), o.getString("displayName"), o.stringOrNull("uri")) }
    }
    fun encodeConfiguration(c: MonitoringConfiguration): String = JSONObject()
        .put("watchedApps", encodeWatchedApps(c.watchedApps)).put("scanTargets", encodeTargets(c.scanTargets))
        .putNullable("periodicScanIntervalMinutes", c.periodicScanIntervalMinutes)
        .put("standbyEnabledBeforeSession", c.standbyEnabledBeforeSession).toString()
    fun decodeConfiguration(json: String): MonitoringConfiguration = JSONObject(json).let { o ->
        MonitoringConfiguration(decodeWatchedApps(o.getString("watchedApps")), decodeTargets(o.getString("scanTargets")),
            o.longOrNull("periodicScanIntervalMinutes"), o.getBoolean("standbyEnabledBeforeSession"))
    }

    fun SessionEntity.toModel(): RepairSession = RepairSession(id, enumValueOf(status), createdAt, startedAt, endedAt,
        decodeConfiguration(configurationJson), deviceObservationId, initialPermissionSnapshotId, baselineScanId,
        finalScanId, reportId, failureReason, finalScanRequestedAt, partialBaselineAcceptedAt)
    fun RepairSession.toEntity() = SessionEntity(id, status.name, createdAtEpochMillis, startedAtEpochMillis,
        endedAtEpochMillis, encodeConfiguration(configuration), deviceObservationId, initialPermissionSnapshotId,
        baselineScanId, finalScanId, reportId, failureReason, finalScanRequestedAtEpochMillis, partialBaselineAcceptedAtEpochMillis)

    fun AppActivityEvent.toEntity() = AppActivityEventEntity(id, packageName, operatingMode.name, sessionId,
        eventAtEpochMillis, collectedAtEpochMillis, appActivityJson(this))
    fun AppActivityEventEntity.toModel(): AppActivityEvent = decodeAppActivity(payload)
    private fun appActivityJson(v: AppActivityEvent) = JSONObject().put("id", v.id).put("packageName", v.packageName)
        .putNullable("appLabelSnapshot", v.appLabelSnapshot).put("eventType", v.eventType.name)
        .putNullable("platformEventType", v.platformEventType).put("eventAt", v.eventAtEpochMillis)
        .put("collectedAt", v.collectedAtEpochMillis).put("source", v.source.name).put("operatingMode", v.operatingMode.name)
        .putNullable("sessionId", v.sessionId).put("belongs", v.belongsToRepairSession)
        .put("classification", v.classification.name).put("wasWatched", v.wasWatched).toString()
    private fun decodeAppActivity(json: String): AppActivityEvent = JSONObject(json).let { o -> AppActivityEvent(
        o.getString("id"), o.getString("packageName"), o.stringOrNull("appLabelSnapshot"), o.enum("eventType"),
        o.intOrNull("platformEventType"), o.getLong("eventAt"), o.getLong("collectedAt"), o.enum("source"),
        o.enum("operatingMode"), o.stringOrNull("sessionId"), o.getBoolean("belongs"), o.enum("classification"),
        o.getBoolean("wasWatched")) }

    fun DeviceObservation.toEntity() = DeviceObservationEntity(id, sessionId, observedAtEpochMillis, JSONObject()
        .put("id", id).put("sessionId", sessionId).putNullable("manufacturer", manufacturer)
        .putNullable("model", model).putNullable("androidVersion", androidVersion).putNullable("apiLevel", apiLevel)
        .putNullable("appVersion", appVersion).put("observedAt", observedAtEpochMillis).toString())
    fun DeviceObservationEntity.toModel() = JSONObject(payload).let { o -> DeviceObservation(id, sessionId,
        o.stringOrNull("manufacturer"), o.stringOrNull("model"), o.stringOrNull("androidVersion"),
        o.intOrNull("apiLevel"), o.stringOrNull("appVersion"), observedAt) }

    fun PermissionSnapshot.toEntity() = PermissionSnapshotEntity(id, sessionId, capturedAtEpochMillis, permissionJson(this))
    fun PermissionSnapshotEntity.toModel() = decodePermission(payload)
    private fun permissionJson(v: PermissionSnapshot) = JSONObject().put("id", v.id).putNullable("sessionId", v.sessionId)
        .put("capturedAt", v.capturedAtEpochMillis).put("results", JSONArray().apply { v.results.forEach { r ->
            put(JSONObject().put("capability", r.capability.name).put("status", r.status.name).put("checkedAt", r.checkedAtEpochMillis)
                .putNullable("targetId", r.targetId).putNullable("details", r.details).put("source", r.source.name))
        } }).toString()
    private fun decodePermission(json: String): PermissionSnapshot = JSONObject(json).let { o ->
        val list = JSONArray(o.getString("results")).values { i -> JSONArray(o.getString("results")).getJSONObject(i).let { r ->
            CapabilityResult(r.enum("capability"), r.enum("status"), r.getLong("checkedAt"), r.stringOrNull("targetId"),
                r.stringOrNull("details"), r.enum("source"))
        } }
        PermissionSnapshot(o.getString("id"), o.stringOrNull("sessionId"), o.getLong("capturedAt"), list)
    }

    fun MonitoringHealth.toEntity() = MonitoringHealthEntity(id, operatingMode.name, sessionId, checkedAtEpochMillis, healthJson(this))
    fun MonitoringHealthEntity.toModel() = decodeHealth(payload)
    private fun healthJson(v: MonitoringHealth) = JSONObject().put("id", v.id).put("mode", v.operatingMode.name)
        .putNullable("session", v.sessionId).put("collector", v.collector.name).put("status", v.status.name)
        .put("checked", v.checkedAtEpochMillis).putNullable("last", v.lastSuccessfulCollectionAtEpochMillis)
        .putNullable("details", v.details).toString()
    private fun decodeHealth(json: String) = JSONObject(json).let { o -> MonitoringHealth(o.getString("id"), o.enum("mode"),
        o.stringOrNull("session"), o.enum("collector"), o.enum("status"), o.getLong("checked"), o.longOrNull("last"), o.stringOrNull("details")) }

    fun MonitoringGap.toEntity() = MonitoringGapEntity(id, operatingMode.name, sessionId, detectedAtEpochMillis, gapJson(this))
    fun MonitoringGapEntity.toModel() = decodeGap(payload)
    private fun gapJson(v: MonitoringGap) = JSONObject().put("id", v.id).put("mode", v.operatingMode.name)
        .putNullable("session", v.sessionId).put("collector", v.collector.name).putNullable("start", v.startedAtEpochMillis)
        .putNullable("end", v.endedAtEpochMillis).put("detected", v.detectedAtEpochMillis).put("reason", v.reason.name)
        .put("source", v.source.name).put("recovery", v.recoveryState.name).put("interval", v.intervalKnowledge.name)
        .putNullable("details", v.details).toString()
    private fun decodeGap(json: String) = JSONObject(json).let { o -> MonitoringGap(o.getString("id"), o.enum("mode"),
        o.stringOrNull("session"), o.enum("collector"), o.longOrNull("start"), o.longOrNull("end"), o.getLong("detected"),
        o.enum("reason"), o.enum("source"), o.enum("recovery"), o.enum("interval"), o.stringOrNull("details")) }

    fun UsbConnectionObservation.toEntity() = UsbObservationEntity(id, operatingMode.name, sessionId, eventAtEpochMillis,
        collectedAtEpochMillis, usbJson(this))
    fun UsbObservationEntity.toModel() = decodeUsb(payload)
    private fun usbJson(v: UsbConnectionObservation) = JSONObject().put("id", v.id).putNullable("session", v.sessionId)
        .put("mode", v.operatingMode.name).put("belongs", v.belongsToRepairSession).put("connection", v.connectionState.name)
        .putNullable("power", v.usbPowerPresent).putNullable("configured", v.configured).putNullable("mtp", v.mtpEnabled)
        .putNullable("adb", v.adbEnabled).putNullable("ptp", v.ptpEnabled).put("modeSource", v.modeSource.name).put("source", v.source.name)
        .putNullable("event", v.eventAtEpochMillis).put("collected", v.collectedAtEpochMillis)
        .put("connectionCapability", v.connectionCapability.name).put("modeCapability", v.modeCapability.name)
        .put("classification", v.classification.name).putNullable("details", v.details).toString()
    private fun decodeUsb(json: String) = JSONObject(json).let { o -> UsbConnectionObservation(o.getString("id"),
        o.stringOrNull("session"), o.enum("mode"), o.getBoolean("belongs"), o.enum("connection"),
        if (o.has("power") && !o.isNull("power")) o.getBoolean("power") else null,
        if (o.has("configured") && !o.isNull("configured")) o.getBoolean("configured") else null,
        if (o.has("mtp") && !o.isNull("mtp")) o.getBoolean("mtp") else null,
        if (o.has("ptp") && !o.isNull("ptp")) o.getBoolean("ptp") else null,
        o.enum("modeSource"), o.enum("source"), o.longOrNull("event"), o.getLong("collected"),
        o.enum("connectionCapability"), o.enum("modeCapability"), o.enum("classification"), o.stringOrNull("details"), o.booleanOrNull("adb")) }

    fun EvidenceRecord.toEntity() = EvidenceRecordEntity(id, sessionId, operatingMode.name, eventAtEpochMillis,
        collectedAtEpochMillis, sourceReference.type.name, sourceReference.id, evidenceJson(this))
    fun EvidenceRecordEntity.toModel() = decodeEvidence(payload)
    fun EvidenceRecord.referencesToEntities(): List<EvidenceReferenceEntity> = buildList {
        add(EvidenceReferenceEntity(id, "SOURCE", sourceReference.type.name, sourceReference.id))
        supportingReferences.forEach { add(EvidenceReferenceEntity(id, "SUPPORT", it.type.name, it.id)) }
    }
    fun ChainEntry.toEntity() = EvidenceChainEntity(
        sessionId, sequence, evidenceId, previousHash, recordHash, serializationVersion)
    fun EvidenceChainEntity.toModel() = ChainEntry(
        sessionId, sequence, evidenceId, previousHash, recordHash, serializationVersion)
    fun SignedHeadEntity.toModel() = SignedHead(
        sessionId, headSequence, headHash, entryCount, signatureBase64, keyAlias, algorithm,
        signedAtEpochMillis)
    fun BaselineReceipt.toEntity() = BaselineReceiptEntity(
        sessionId, baselineScanId, inventoryDigest, receiptHash, signatureBase64, keyAlias, issuedAtEpochMillis)
    fun BaselineReceiptEntity.toModel() = BaselineReceipt(
        sessionId, baselineScanId, inventoryDigest, receiptHash, signatureBase64, keyAlias, issuedAtEpochMillis)
    private fun refJson(ref: RecordReference) = JSONObject().put("type", ref.type.name).put("id", ref.id)
    private fun evidenceJson(v: EvidenceRecord) = JSONObject().put("id", v.id).putNullable("session", v.sessionId)
        .putNullable("event", v.eventAtEpochMillis).put("collected", v.collectedAtEpochMillis).put("source", v.source.name)
        .put("type", v.type.name).put("mode", v.operatingMode.name).put("belongs", v.belongsToRepairSession)
        .put("classification", v.classification.name).put("sourceRef", refJson(v.sourceReference))
        .put("support", JSONArray().apply { v.supportingReferences.forEach { put(refJson(it)) } })
        .put("details", JSONObject(v.details)).toString()
    private fun decodeRef(o: JSONObject) = RecordReference(o.enum("type"), o.getString("id"))
    private fun decodeEvidence(json: String) = JSONObject(json).let { o ->
        val support = o.getJSONArray("support").values { decodeRef(o.getJSONArray("support").getJSONObject(it)) }
        val detailsJson = o.getJSONObject("details")
        val details = detailsJson.keys().asSequence().associateWith { detailsJson.getString(it) }
        EvidenceRecord(o.getString("id"), o.stringOrNull("session"), o.longOrNull("event"), o.getLong("collected"),
            o.enum("source"), o.enum("type"), o.enum("mode"), o.getBoolean("belongs"), o.enum("classification"),
            decodeRef(o.getJSONObject("sourceRef")), support, details)
    }

    fun ScanRun.toEntity() = ScanRunEntity(id, sessionId, type.name, status.name, requestedAtEpochMillis,
        startedAtEpochMillis, endedAtEpochMillis, itemCount, hashedCount, scanJson(this))
    fun ScanRunEntity.toModel(legacySafTargetIds: Set<String> = emptySet()) =
        decodeScanRun(payload, legacySafTargetIds)
    private fun scanJson(v: ScanRun) = JSONObject().put("id", v.id).put("session", v.sessionId).put("type", v.type.name)
        .put("status", v.status.name).put("requested", v.requestedAtEpochMillis).putNullable("started", v.startedAtEpochMillis)
        .putNullable("ended", v.endedAtEpochMillis).put("targets", JSONArray(v.targetIds))
        .put("outcomes", JSONArray().apply { v.targetOutcomes.forEach { o -> put(JSONObject().put("target", o.targetId)
            .put("status", o.status.name).put("enumerated", o.enumeratedCount).put("hashed", o.hashedCount).putNullable("details", o.details)
            .put("accessCoverage", o.accessCoverage.name)) } })
        .put("items", v.itemCount).put("hashedCount", v.hashedCount).putNullable("details", v.details).toString()
    private fun decodeScanRun(json: String, legacySafTargetIds: Set<String>) = JSONObject(json).let { o ->
        val targetArray = o.getJSONArray("targets"); val targets = targetArray.values { targetArray.getString(it) }
        val outcomeArray = o.getJSONArray("outcomes"); val outcomes = outcomeArray.values { i -> outcomeArray.getJSONObject(i).let { r ->
            val outcomeStatus: TargetScanStatus = r.enum("status")
            val hasCoverageField = r.has("accessCoverage")
            val rawCoverage = r.stringOrNull("accessCoverage")?.trim()?.takeIf { it.isNotEmpty() }
            val accessCoverage = when {
                rawCoverage != null -> runCatching { enumValueOf<TargetAccessCoverage>(rawCoverage) }
                    .getOrDefault(TargetAccessCoverage.UNKNOWN)
                hasCoverageField -> TargetAccessCoverage.UNKNOWN
                outcomeStatus == TargetScanStatus.COMPLETE && r.getString("target") in legacySafTargetIds ->
                    TargetAccessCoverage.COMPLETE
                else -> TargetAccessCoverage.UNKNOWN
            }
            TargetScanOutcome(
                r.getString("target"),
                outcomeStatus,
                r.getInt("enumerated"),
                r.getInt("hashed"),
                r.stringOrNull("details"),
                accessCoverage
            )
        } }
        ScanRun(o.getString("id"), o.getString("session"), o.enum("type"), o.enum("status"), o.getLong("requested"),
            o.longOrNull("started"), o.longOrNull("ended"), targets, outcomes, o.getInt("items"), o.getInt("hashedCount"), o.stringOrNull("details"))
    }

    fun FileScanItem.toEntity() = FileScanItemEntity(id, scanRunId, sessionId, targetId, documentUri, displayName, sha256,
        hashStatus.name, accessStatus.name, scannedAtEpochMillis, fileItemJson(this), relativePath)
    fun FileScanItemEntity.toModel() = decodeFileItem(payload)
    private fun fileItemJson(v: FileScanItem) = JSONObject().put("id", v.id).put("scan", v.scanRunId).put("session", v.sessionId)
        .put("target", v.targetId).putNullable("name", v.displayName).putNullable("uri", v.documentUri).putNullable("mime", v.mimeType)
        .putNullable("size", v.sizeBytes).putNullable("created", v.createdAtEpochMillis).putNullable("modified", v.modifiedAtEpochMillis)
        .putNullable("hash", v.sha256).put("hashStatus", v.hashStatus.name).put("access", v.accessStatus.name)
        .put("scanned", v.scannedAtEpochMillis).put("mode", v.operatingMode.name).put("belongs", v.belongsToRepairSession)
        .put("classification", v.classification.name).putNullable("details", v.details).putNullable("providerId", v.providerItemId)
        .putNullable("relativePath", v.relativePath).putNullable("isTrashed", v.isTrashed)
        .putNullable("location", v.location).toString()
    private fun decodeFileItem(json: String) = JSONObject(json).let { o -> FileScanItem(o.getString("id"), o.getString("scan"),
        o.getString("session"), o.getString("target"), o.stringOrNull("name"), o.stringOrNull("uri"), o.stringOrNull("mime"),
        o.longOrNull("size"), o.longOrNull("created"), o.longOrNull("modified"), o.stringOrNull("hash"), o.enum("hashStatus"),
        o.enum("access"), o.getLong("scanned"), o.enum("mode"), o.getBoolean("belongs"), o.enum("classification"),
        o.stringOrNull("details"), o.stringOrNull("providerId"), o.stringOrNull("relativePath"),
        o.booleanOrNull("isTrashed"), o.stringOrNull("location")) }

    fun FileChangeFinding.toEntity() = FileChangeFindingEntity(id, sessionId, baselineScanId, comparisonScanId, type.name,
        comparedAtEpochMillis, findingJson(this))
    fun FileChangeFinding.referencesToEntities() = baselineItemIds.map { FileChangeFindingItemEntity(id, "BASELINE", it) } +
        comparisonItemIds.map { FileChangeFindingItemEntity(id, "COMPARISON", it) }
    fun FileChangeFindingEntity.toModel() = decodeFinding(payload)
    private fun findingJson(v: FileChangeFinding) = JSONObject().put("id", v.id).put("session", v.sessionId)
        .put("type", v.type.name).put("baseline", v.baselineScanId).put("comparison", v.comparisonScanId)
        .put("baselineItems", JSONArray(v.baselineItemIds)).put("comparisonItems", JSONArray(v.comparisonItemIds))
        .put("classification", v.classification.name).put("explanation", v.explanation).put("compared", v.comparedAtEpochMillis)
        .put("supporting", JSONArray(v.supportingEvidenceIds)).putNullable("changeAt", v.changeAtEpochMillis).toString()
    private fun decodeFinding(json: String) = JSONObject(json).let { o ->
        fun strings(name: String): List<String> { val a = o.getJSONArray(name); return a.values { a.getString(it) } }
        FileChangeFinding(o.getString("id"), o.getString("session"), o.enum("type"), o.getString("baseline"),
            o.getString("comparison"), strings("baselineItems"), strings("comparisonItems"), o.enum("classification"),
            o.getString("explanation"), o.getLong("compared"), strings("supporting"), o.longOrNull("changeAt"))
    }

    fun ReportSummary.toEntity() = ReportSummaryEntity(id, sessionId, generatedAtEpochMillis, coverage.name, reportJson(this))
    fun ReportSummaryEntity.toModel() = decodeReport(payload)
    private fun reportJson(v: ReportSummary) = JSONObject().put("id", v.id).put("session", v.sessionId).put("generated", v.generatedAtEpochMillis)
        .put("config", encodeConfiguration(v.monitoredScope)).putNullable("baseline", v.baselineScanId).putNullable("final", v.finalScanId)
        .put("coverage", v.coverage.name).put("activity", v.appActivityCount).put("changes", v.fileChangeCount)
        .put("gaps", v.monitoringGapCount).put("counts", JSONObject().apply { v.evidenceCounts.forEach { (k, n) -> put(k.name, n) } })
        .put("limitations", JSONArray(v.limitations)).put("verification", v.verificationStatus.name).toString()
    private fun decodeReport(json: String) = JSONObject(json).let { o ->
        val c = o.getJSONObject("counts"); val counts = c.keys().asSequence().associate { enumValueOf<EvidenceClassification>(it) to c.getInt(it) }
        val l = o.getJSONArray("limitations"); ReportSummary(o.getString("id"), o.getString("session"), o.getLong("generated"),
            decodeConfiguration(o.getString("config")), o.stringOrNull("baseline"), o.stringOrNull("final"), o.enum("coverage"),
            o.getInt("activity"), o.getInt("changes"), o.getInt("gaps"), counts, l.values { l.getString(it) }, o.enum("verification"))
    }
    fun ReportExportMetadata.toEntity() = ReportExportEntity(id, reportId, sessionId, exportedAtEpochMillis, exportJson(this))
    fun ReportExportEntity.toModel() = JSONObject(payload).let { o -> ReportExportMetadata(id, reportId, sessionId, exportedAt,
        enumValueOf(o.getString("format")), if (o.isNull("destination")) null else o.getString("destination"),
        if (o.isNull("sha256")) null else o.getString("sha256"), enumValueOf(o.getString("verification")),
        if (o.isNull("verifiedAt")) null else o.getLong("verifiedAt")) }
    private fun exportJson(v: ReportExportMetadata) = JSONObject().put("format", v.format.name)
        .putNullable("destination", v.destinationUri).putNullable("sha256", v.sha256)
        .put("verification", v.verificationStatus.name).putNullable("verifiedAt", v.verifiedAtEpochMillis).toString()

    fun RecordScope.toScopeKey(): String = when (this) {
        RecordScope.Standby -> "STANDBY"
        is RecordScope.Session -> "SESSION:$sessionId"
    }

    fun CollectorCheckpoint.toEntity() = CollectorCheckpointEntity(
        collector.name, scope.toScopeKey(), (scope as? RecordScope.Session)?.sessionId,
        queriedUpToEpochMillis, updatedAtEpochMillis)

    fun CollectorCheckpointEntity.toModel(): CollectorCheckpoint {
        val scope = when {
            scopeKey == "STANDBY" -> RecordScope.Standby
            scopeKey.startsWith("SESSION:") -> RecordScope.Session(scopeKey.removePrefix("SESSION:"))
            else -> throw IllegalArgumentException("Unknown checkpoint scope $scopeKey")
        }
        require(sessionId == (scope as? RecordScope.Session)?.sessionId) {
            "Checkpoint scope and session ownership do not match"
        }
        return CollectorCheckpoint(enumValueOf(collector), scope, queriedUpTo, updatedAt)
    }

    fun StandbyRun.toEntity() = StandbyRunEntity(id, scheduledAtEpochMillis, startedAtEpochMillis,
        endedAtEpochMillis, outcome.name, windowFromEpochMillis, windowToEpochMillis,
        eventsCollected, delayMillis, peakMemoryBytes, cpuTimeMillis, details)

    fun StandbyRunEntity.toModel() = StandbyRun(id, scheduledAt, startedAt, endedAt,
        enumValueOf(outcome), windowFrom, windowTo, eventsCollected, delayMillis,
        peakMemoryBytes, cpuTimeMillis, details)
}
