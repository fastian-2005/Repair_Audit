package com.alpha.repairaudit.data.local.mapper

import com.alpha.repairaudit.core.model.TargetAccessCoverage
import com.alpha.repairaudit.core.model.TargetScanOutcome
import com.alpha.repairaudit.core.model.TargetScanStatus
import com.alpha.repairaudit.core.model.ScanRun
import com.alpha.repairaudit.core.model.ScanStatus
import com.alpha.repairaudit.core.model.ScanType
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class ScanRunCompatibilityTest {
    @Test
    fun oldScanRunOutcomeWithoutCoverageDeserializesWithoutFalseCompleteUpgrade() {
        val oldJson = """
            {"id":"old-run","session":"session","type":"FINAL","status":"PARTIAL",
            "requested":100,"started":101,"ended":200,"targets":["target-images"],
            "outcomes":[{"target":"target-images","status":"PARTIAL","enumerated":10,"hashed":8,"details":"Interrupted"}],
            "items":10,"hashedCount":8,"details":"Partial"}
        """.trimIndent()

        val decoded = with(EntityMappers) { decodeScanRunForTest(oldJson) }
        assertEquals(TargetAccessCoverage.UNKNOWN, decoded.targetOutcomes.single().accessCoverage)
        assertEquals(false, decoded.isCompleteSelectedScope)
    }

    @Test
    fun nullCoverageDeserializesSemanticallyAndCompleteCoverageRoundTrips() {
        val nullJson = """
            {"id":"null-run","session":"session","type":"BASELINE","status":"COMPLETED",
            "requested":100,"started":101,"ended":200,"targets":["target-images"],
            "outcomes":[{"target":"target-images","status":"COMPLETE","enumerated":10,"hashed":10,"details":null,"accessCoverage":null}],
            "items":10,"hashedCount":10,"details":null}
        """.trimIndent()
        val nullDecoded = with(EntityMappers) { decodeScanRunForTest(nullJson) }
        assertEquals(TargetAccessCoverage.UNKNOWN, nullDecoded.targetOutcomes.single().accessCoverage)

        val run = ScanRun(
            id = "new-run",
            sessionId = "session",
            type = ScanType.BASELINE,
            status = ScanStatus.COMPLETED,
            requestedAtEpochMillis = 100,
            startedAtEpochMillis = 101,
            endedAtEpochMillis = 200,
            targetIds = listOf("target-images"),
            targetOutcomes = listOf(
                TargetScanOutcome(
                    "target-images",
                    TargetScanStatus.COMPLETE,
                    10,
                    10,
                    accessCoverage = TargetAccessCoverage.COMPLETE
                )
            ),
            itemCount = 10,
            hashedCount = 10
        )
        val roundTrip = with(EntityMappers) { decodeScanRunForTest(runScanRunJson(run)) }
        assertEquals(TargetAccessCoverage.COMPLETE, roundTrip.targetOutcomes.single().accessCoverage)
        assertEquals(true, roundTrip.isCompleteSelectedScope)
    }

    @Test
    fun partialCoverageRoundTripsAndCannotBecomeComplete() {
        val run = ScanRun(
            id = "partial-run",
            sessionId = "session",
            type = ScanType.FINAL,
            status = ScanStatus.COMPLETED,
            requestedAtEpochMillis = 100,
            startedAtEpochMillis = 101,
            endedAtEpochMillis = 200,
            targetIds = listOf("target-images"),
            targetOutcomes = listOf(
                TargetScanOutcome(
                    "target-images",
                    TargetScanStatus.COMPLETE,
                    10,
                    10,
                    "Enumeration succeeded for selected items only",
                    TargetAccessCoverage.PARTIAL
                )
            ),
            itemCount = 10,
            hashedCount = 10
        )
        val roundTrip = with(EntityMappers) { decodeScanRunForTest(runScanRunJson(run)) }
        assertEquals(TargetAccessCoverage.PARTIAL, roundTrip.targetOutcomes.single().accessCoverage)
        assertEquals(false, roundTrip.isCompleteSelectedScope)
    }

    @Test
    fun unavailableAndUnknownCoverageRoundTripWithoutPromotion() {
        listOf(TargetAccessCoverage.UNAVAILABLE, TargetAccessCoverage.UNKNOWN).forEachIndexed { index, coverage ->
            val run = ScanRun(
                id = "coverage-$index",
                sessionId = "session",
                type = ScanType.FINAL,
                status = ScanStatus.COMPLETED,
                requestedAtEpochMillis = 100,
                startedAtEpochMillis = 101,
                endedAtEpochMillis = 200,
                targetIds = listOf("target-images"),
                targetOutcomes = listOf(
                    TargetScanOutcome("target-images", TargetScanStatus.COMPLETE, 10, 10, accessCoverage = coverage)
                ),
                itemCount = 10,
                hashedCount = 10
            )
            val decoded = with(EntityMappers) { decodeScanRunForTest(runScanRunJson(run)) }
            assertEquals(coverage, decoded.targetOutcomes.single().accessCoverage)
            assertEquals(false, decoded.isCompleteSelectedScope)
        }
    }

    private fun EntityMappers.runScanRunJson(run: ScanRun): String {
        val method = EntityMappers::class.java.getDeclaredMethod(
            "scanJson",
            ScanRun::class.java
        )
        method.isAccessible = true
        return method.invoke(EntityMappers, run) as String
    }

    private fun EntityMappers.decodeScanRunForTest(json: String): ScanRun {
        val method = EntityMappers::class.java.getDeclaredMethod(
            "decodeScanRun",
            String::class.java,
            Set::class.java
        )
        method.isAccessible = true
        return method.invoke(EntityMappers, json, emptySet<String>()) as ScanRun
    }
}
