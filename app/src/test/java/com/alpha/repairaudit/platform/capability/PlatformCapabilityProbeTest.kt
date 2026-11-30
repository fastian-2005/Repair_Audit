package com.alpha.repairaudit.platform.capability

import com.alpha.repairaudit.core.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PlatformCapabilityProbeTest {
    private val reader = FakeReader()
    private val targets = mutableMapOf<String, ScanTarget>()
    private val probe = PlatformCapabilityProbe(reader) { targets[it] }

    @Test fun usageAccessMapsGrantedAndDenied() = runBlocking<Unit> {
        reader.usageGranted = true
        assertResult(CapabilityId.USAGE_ACCESS, CapabilityStatus.GRANTED, "Usage Access is granted")
        reader.usageGranted = false
        assertResult(CapabilityId.USAGE_ACCESS, CapabilityStatus.DENIED, "Usage Access is not granted")
    }

    @Test fun notificationsMapEnabledAndDisabled() = runBlocking<Unit> {
        reader.notificationsAllowed = true
        assertResult(CapabilityId.POST_NOTIFICATIONS, CapabilityStatus.GRANTED, "Notifications are enabled for this app")
        reader.notificationsAllowed = false
        assertResult(CapabilityId.POST_NOTIFICATIONS, CapabilityStatus.DENIED, "Notifications are disabled for this app")
    }

    @Test fun batteryExemptionIsOptionalAndTruthfullyReported() = runBlocking<Unit> {
        reader.exempt = true
        assertResult(CapabilityId.BATTERY_OPTIMIZATION_EXEMPTION, CapabilityStatus.GRANTED,
            "App is exempt from battery optimization")
        reader.exempt = false
        assertResult(CapabilityId.BATTERY_OPTIMIZATION_EXEMPTION, CapabilityStatus.DENIED,
            "App is subject to battery optimization (exemption is optional)")
    }

    @Test fun foregroundServiceAndBothUsbCapabilitiesRemainUnavailable() = runBlocking<Unit> {
        listOf(
            CapabilityId.FOREGROUND_SERVICE_START to "No foreground service is implemented in V1; not evaluated",
            CapabilityId.USB_CONNECTION_OBSERVATION to "Not verified on a tested device; see the USB diagnostics",
            CapabilityId.EXPERIMENTAL_USB_MODE to "Experimental hidden USB_STATE broadcast; device-dependent and not verified"
        ).forEach { (capability, details) -> assertResult(capability, CapabilityStatus.UNAVAILABLE, details) }
    }

    @Test fun backgroundExecutionHandlesRestrictedUnrestrictedAndUnexposed() = runBlocking<Unit> {
        reader.restricted = true
        assertResult(CapabilityId.BACKGROUND_EXECUTION, CapabilityStatus.DENIED,
            "Background restriction is enabled for this app")
        reader.restricted = false
        assertResult(CapabilityId.BACKGROUND_EXECUTION, CapabilityStatus.GRANTED,
            "No background restriction flag is set; WorkManager execution remains best-effort")
        reader.restricted = null
        assertResult(CapabilityId.BACKGROUND_EXECUTION, CapabilityStatus.UNAVAILABLE,
            "Background-restriction state is not exposed before Android 9")
    }

    @Test fun safRequiresAnIdASavedTargetAndTheCorrectType() = runBlocking<Unit> {
        assertResult(CapabilityId.SAF_FOLDER_ACCESS, CapabilityStatus.UNAVAILABLE, "Target id is required")
        assertResult(CapabilityId.SAF_FOLDER_ACCESS, CapabilityStatus.UNAVAILABLE,
            "Target is not among the saved scan targets", "missing")
        targets["images"] = ScanTarget("images", ScanTargetType.MEDIASTORE_IMAGES, "Images")
        assertResult(CapabilityId.SAF_FOLDER_ACCESS, CapabilityStatus.UNAVAILABLE, "Target is not a SAF folder", "images")
        assertNull(reader.lastGrantUri)
    }

    @Test fun safUsesTheSavedUriAndReportsTheReadGrant() = runBlocking<Unit> {
        val uri = "content://example/tree/documents"
        targets["folder"] = ScanTarget("folder", ScanTargetType.SAF_FOLDER, "Folder", uri)
        reader.readGrants = setOf(uri)
        assertResult(CapabilityId.SAF_FOLDER_ACCESS, CapabilityStatus.GRANTED,
            "Persisted read grant present; folder reachability is verified by the scan", "folder")
        assertEquals(uri, reader.lastGrantUri)
        reader.readGrants = emptySet()
        assertResult(CapabilityId.SAF_FOLDER_ACCESS, CapabilityStatus.DENIED,
            "No persisted read grant for this folder", "folder")
    }

    @Test fun mediaRequiresAnIdASavedCollectionAndSupportedType() = runBlocking<Unit> {
        assertResult(CapabilityId.MEDIASTORE_ACCESS, CapabilityStatus.UNAVAILABLE, "Target id is required")
        assertResult(CapabilityId.MEDIASTORE_ACCESS, CapabilityStatus.UNAVAILABLE,
            "Target is not among the saved scan targets", "missing")
        targets["folder"] = ScanTarget("folder", ScanTargetType.SAF_FOLDER, "Folder", "content://example/tree/folder")
        assertResult(CapabilityId.MEDIASTORE_ACCESS, CapabilityStatus.UNAVAILABLE,
            "Target is not a MediaStore collection", "folder")
        targets["files"] = ScanTarget("files", ScanTargetType.MEDIASTORE_FILES, "Files")
        assertResult(CapabilityId.MEDIASTORE_ACCESS, CapabilityStatus.UNSUPPORTED,
            "MediaStore.Files is not supported in V1; use a SAF folder", "files")
        assertTrue(reader.mediaTypes.isEmpty())
    }

    @Test fun eachMediaCollectionMapsEveryAccessStatusAndExactDetails() = runBlocking<Unit> {
        val cases = listOf(
            Triple(MediaAccess.FULL, CapabilityStatus.GRANTED, "Full media access"),
            Triple(MediaAccess.PARTIAL, CapabilityStatus.LIMITED, "Partial (user-selected) media access"),
            Triple(MediaAccess.DENIED, CapabilityStatus.DENIED, "Media permission denied"),
            Triple(MediaAccess.NOT_DECLARED, CapabilityStatus.DENIED, "Media read permission is not declared in the manifest")
        )
        listOf(ScanTargetType.MEDIASTORE_IMAGES, ScanTargetType.MEDIASTORE_VIDEO, ScanTargetType.MEDIASTORE_AUDIO)
            .forEach { type ->
                targets["media"] = ScanTarget("media", type, "Media")
                cases.forEach { (access, status, details) ->
                    reader.media = access
                    assertResult(CapabilityId.MEDIASTORE_ACCESS, status, details, "media")
                    assertEquals(type, reader.mediaTypes.last())
                }
            }
    }

    @Test fun packageLabelLookupChangesAtAndroid11AndPreservesRequestMetadata() = runBlocking<Unit> {
        reader.sdkInt = 29
        assertResult(CapabilityId.PACKAGE_LABEL_LOOKUP, CapabilityStatus.GRANTED,
            "No package-visibility restriction before Android 11", "kept-target-id")
        reader.sdkInt = 30
        assertResult(CapabilityId.PACKAGE_LABEL_LOOKUP, CapabilityStatus.LIMITED,
            "Package visibility limits label lookup to visible packages", "kept-target-id")
    }

    @Test fun readerAndResolverFailuresAndCancellationPropagate() = runBlocking<Unit> {
        val readFailure = IllegalStateException("reader failed")
        reader.failure = readFailure
        assertSame(readFailure, expectFailure<IllegalStateException> {
            probe.inspect(CapabilityRequest(CapabilityId.USAGE_ACCESS), NOW)
        })
        val cancellation = CancellationException("cancelled")
        reader.failure = cancellation
        assertSame(cancellation, expectFailure<CancellationException> {
            probe.inspect(CapabilityRequest(CapabilityId.USAGE_ACCESS), NOW)
        })
        val resolutionFailure = IllegalArgumentException("resolver failed")
        val failingResolver = PlatformCapabilityProbe(FakeReader()) { throw resolutionFailure }
        assertSame(resolutionFailure, expectFailure<IllegalArgumentException> {
            failingResolver.inspect(CapabilityRequest(CapabilityId.SAF_FOLDER_ACCESS, "folder"), NOW)
        })
    }

    private suspend fun assertResult(
        capability: CapabilityId, status: CapabilityStatus, details: String, targetId: String? = null
    ) {
        val result = probe.inspect(CapabilityRequest(capability, targetId), NOW)
        assertEquals(capability, result.capability)
        assertEquals(status, result.status)
        assertEquals(details, result.details)
        assertEquals(targetId, result.targetId)
        assertEquals(NOW, result.checkedAtEpochMillis)
        assertEquals(EvidenceSource.CAPABILITY_CHECK, result.source)
    }

    private class FakeReader : PlatformStateReader {
        override var sdkInt = 34
        var usageGranted = false
        var notificationsAllowed = false
        var exempt = false
        var restricted: Boolean? = false
        var readGrants: Set<String> = emptySet()
        var lastGrantUri: String? = null
        var media = MediaAccess.NOT_DECLARED
        val mediaTypes = mutableListOf<ScanTargetType>()
        var failure: RuntimeException? = null
        override fun usageAccessGranted(): Boolean { failure?.let { throw it }; return usageGranted }
        override fun notificationsEnabled() = notificationsAllowed
        override fun batteryOptimizationIgnored() = exempt
        override fun backgroundRestricted() = restricted
        override fun hasPersistedReadGrant(uri: String): Boolean { lastGrantUri = uri; return uri in readGrants }
        override fun mediaAccess(type: ScanTargetType): MediaAccess { mediaTypes += type; return media }
    }

    private suspend inline fun <reified T : Throwable> expectFailure(block: suspend () -> Unit): T {
        try { block() } catch (failure: Throwable) {
            if (failure is T) return failure
            throw failure
        }
        throw AssertionError("Expected ${T::class.java.simpleName}")
    }

    companion object { private const val NOW = 1_000L }
}
