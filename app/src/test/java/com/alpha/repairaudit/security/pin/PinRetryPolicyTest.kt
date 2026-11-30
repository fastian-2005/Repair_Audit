package com.alpha.repairaudit.security.pin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [PinRetryPolicy] using monotonic elapsed-realtime clock (B5.4 — Issue 4 fix).
 *
 * All "now" timestamps represent simulated monotonic elapsed-realtime milliseconds, NOT wall-clock
 * epoch. The key security guarantee is that lockout deadlines are stored and evaluated against
 * the same monotonic baseline — changing the system date/time cannot shorten them.
 */
class PinRetryPolicyTest {

    private val policy = PinRetryPolicy(
        maxAttemptsBeforeLockout = 5,
        retryDelaysByAttemptMillis = mapOf(3 to 5_000L, 4 to 15_000L),
        baseLockoutMillis = 30_000L,
        maxLockoutMillis = 300_000L
    )

    // Simulated monotonic uptime, e.g., 48 hours since last boot
    private val baseTime = 172_800_000L  // 48 h in milliseconds

    // ── Evaluate block status ──────────────────────────────────────────────

    @Test
    fun evaluateBlockStatus_freshState_notBlocked() {
        val status = policy.evaluateBlockStatus(PinRetryState(), baseTime)
        assertFalse(status.isBlocked)
        assertEquals(0L, status.remainingMillis)
        assertEquals(5, status.attemptsRemainingBeforeLockout)
    }

    @Test
    fun evaluateBlockStatus_duringActiveBlock_isBlocked() {
        val blockedState = PinRetryState(
            failedAttempts = 5,
            consecutiveLockouts = 1,
            blockedUntilElapsedRealtimeMillis = baseTime + 25_000L,
            lastAttemptElapsedRealtimeMillis = baseTime,
            blockBootCount = 42
        )
        val status = policy.evaluateBlockStatus(blockedState, baseTime, currentBootCount = 42)
        assertTrue(status.isBlocked)
        assertTrue(status.isLockout)
        assertTrue(status.remainingMillis in 1L..25_000L)
    }

    @Test
    fun evaluateBlockStatus_afterBlockExpiry_isNotBlocked() {
        val expiredState = PinRetryState(
            failedAttempts = 5,
            consecutiveLockouts = 1,
            blockedUntilElapsedRealtimeMillis = baseTime - 1L,
            lastAttemptElapsedRealtimeMillis = baseTime - 30_001L,
            blockBootCount = 42
        )
        val status = policy.evaluateBlockStatus(expiredState, baseTime, currentBootCount = 42)
        assertFalse(status.isBlocked)
        assertEquals(0L, status.remainingMillis)
    }

    // ── Record failure ─────────────────────────────────────────────────────

    @Test
    fun recordFailure_firstTwoAttempts_noDelay() {
        var state = PinRetryState()
        val d1 = policy.recordFailure(state, baseTime)
        assertEquals(1, d1.nextState.failedAttempts)
        assertEquals(0L, d1.appliedBlockMillis)
        assertFalse(d1.isLockout)
        assertEquals(4, d1.attemptsRemainingBeforeLockout)

        state = d1.nextState
        val d2 = policy.recordFailure(state, baseTime)
        assertEquals(2, d2.nextState.failedAttempts)
        assertEquals(0L, d2.appliedBlockMillis)
        assertFalse(d2.isLockout)
        assertEquals(3, d2.attemptsRemainingBeforeLockout)
    }

    @Test
    fun recordFailure_thirdAttempt_appliesRetryDelay() {
        var state = PinRetryState()
        repeat(2) { state = policy.recordFailure(state, baseTime).nextState }
        val d3 = policy.recordFailure(state, baseTime)
        assertEquals(3, d3.nextState.failedAttempts)
        assertEquals(5_000L, d3.appliedBlockMillis)
        assertFalse(d3.isLockout)
        assertEquals(2, d3.attemptsRemainingBeforeLockout)
        // Deadline is monotonic: baseTime + retryDelay
        assertTrue(d3.nextState.blockedUntilElapsedRealtimeMillis > baseTime)
        assertEquals(baseTime + 5_000L, d3.nextState.blockedUntilElapsedRealtimeMillis)
    }

    @Test
    fun recordFailure_fourthAttempt_appliesLongerRetryDelay() {
        var state = PinRetryState()
        repeat(3) { state = policy.recordFailure(state, baseTime).nextState }
        val d4 = policy.recordFailure(state, baseTime)
        assertEquals(4, d4.nextState.failedAttempts)
        assertEquals(15_000L, d4.appliedBlockMillis)
        assertFalse(d4.isLockout)
        assertEquals(1, d4.attemptsRemainingBeforeLockout)
    }

    @Test
    fun recordFailure_fifthAttempt_triggersLockout() {
        var state = PinRetryState()
        repeat(4) { state = policy.recordFailure(state, baseTime).nextState }
        val d5 = policy.recordFailure(state, baseTime)
        assertEquals(5, d5.nextState.failedAttempts)
        assertEquals(30_000L, d5.appliedBlockMillis)
        assertTrue(d5.isLockout)
        assertEquals(0, d5.attemptsRemainingBeforeLockout)
        assertEquals(1, d5.nextState.consecutiveLockouts)
        assertEquals(baseTime + 30_000L, d5.nextState.blockedUntilElapsedRealtimeMillis)
    }

    @Test
    fun recordFailure_secondLockout_doublesLockoutDuration() {
        // Start after first lockout has already expired (consecutiveLockouts = 1)
        var state = PinRetryState(
            failedAttempts = 0,
            consecutiveLockouts = 1,
            blockedUntilElapsedRealtimeMillis = 0L,
            lastAttemptElapsedRealtimeMillis = baseTime - 60_000L
        )
        repeat(5) { state = policy.recordFailure(state, baseTime).nextState }
        // Second lockout: shift = 1 → 30000 shl 1 = 60000
        assertEquals(2, state.consecutiveLockouts)
        val expectedDuration = (policy.baseLockoutMillis shl 1).coerceAtMost(policy.maxLockoutMillis)
        assertEquals(expectedDuration, state.blockedUntilElapsedRealtimeMillis - baseTime)
    }

    @Test
    fun lockoutDuration_capsAtMaxLockout() {
        // After many lockouts, duration should cap at maxLockoutMillis
        var state = PinRetryState(
            consecutiveLockouts = 100,
            failedAttempts = 0,
            blockedUntilElapsedRealtimeMillis = 0L
        )
        repeat(5) { state = policy.recordFailure(state, baseTime).nextState }
        val duration = state.blockedUntilElapsedRealtimeMillis - baseTime
        assertTrue(duration <= policy.maxLockoutMillis)
        assertEquals(policy.maxLockoutMillis, duration)
    }

    // ── Issue 4 regression: monotonic lockout cannot be shortened by wall-clock changes ──

    @Test
    fun evaluateBlockStatus_wallClockShift_doesNotShortenLockout() {
        // Create a lockout at monotonic time T
        val lockoutStartElapsed = 500_000L
        val lockedState = PinRetryState(
            failedAttempts = 5,
            consecutiveLockouts = 1,
            blockedUntilElapsedRealtimeMillis = lockoutStartElapsed + 30_000L,
            lastAttemptElapsedRealtimeMillis = lockoutStartElapsed,
            blockBootCount = 10
        )
        // Even if wall clock is set years into the future, the MONOTONIC clock doesn't jump
        // Simulate that only 1 second has passed on monotonic clock
        val nowElapsed = lockoutStartElapsed + 1_000L
        val status = policy.evaluateBlockStatus(lockedState, nowElapsed, currentBootCount = 10)
        assertTrue("Lockout must still be active despite any wall-clock manipulation", status.isBlocked)
        assertEquals(29_000L, status.remainingMillis)
    }

    @Test
    fun reconcileForReboot_sameBootCount_noChange() {
        val state = PinRetryState(
            failedAttempts = 5,
            consecutiveLockouts = 1,
            blockedUntilElapsedRealtimeMillis = baseTime + 30_000L,
            lastAttemptElapsedRealtimeMillis = baseTime,
            blockBootCount = 7
        )
        val reconciled = policy.reconcileForReboot(state, nowElapsedMillis = baseTime + 1_000L, currentBootCount = 7)
        // No reboot detected → state unchanged
        assertEquals(state, reconciled)
    }

    @Test
    fun reconcileForReboot_bootCountChanged_reanchorsRemainingLockout() {
        // Before reboot: lockout started at elapsed 100_000, deadline at 130_000
        val stateBeforeReboot = PinRetryState(
            failedAttempts = 5,
            consecutiveLockouts = 1,
            blockedUntilElapsedRealtimeMillis = 130_000L,
            lastAttemptElapsedRealtimeMillis = 100_000L,
            blockBootCount = 5
        )
        // After reboot: new boot count is 6, monotonic clock reset to 2_000
        val nowAfterReboot = 2_000L
        val reconciled = policy.reconcileForReboot(stateBeforeReboot, nowElapsedMillis = nowAfterReboot, currentBootCount = 6)

        // Remaining before reboot = 130_000 - 100_000 = 30_000
        // Re-anchored deadline = nowAfterReboot + 30_000 = 32_000
        assertEquals(32_000L, reconciled.blockedUntilElapsedRealtimeMillis)
        assertEquals(nowAfterReboot, reconciled.lastAttemptElapsedRealtimeMillis)
        assertEquals(6, reconciled.blockBootCount)
    }

    @Test
    fun reconcileForReboot_elapsedReset_reanchorsRemainingLockout() {
        // Elapsed reset detected (now < lastAttemptElapsed) even if boot count is unknown
        val stateBeforeReboot = PinRetryState(
            failedAttempts = 5,
            consecutiveLockouts = 1,
            blockedUntilElapsedRealtimeMillis = 50_000L,
            lastAttemptElapsedRealtimeMillis = 40_000L,
            blockBootCount = PinRetryState.NO_BOOT_COUNT
        )
        val nowAfterReboot = 1_000L  // clearly less than lastAttempt
        val reconciled = policy.reconcileForReboot(stateBeforeReboot, nowElapsedMillis = nowAfterReboot, currentBootCount = PinRetryState.NO_BOOT_COUNT)
        // remaining = 50_000 - 40_000 = 10_000, re-anchored to 1_000 + 10_000 = 11_000
        assertEquals(11_000L, reconciled.blockedUntilElapsedRealtimeMillis)
        assertEquals(nowAfterReboot, reconciled.lastAttemptElapsedRealtimeMillis)
    }

    @Test
    fun reconcileForReboot_lockoutExpiredBeforeReboot_clearsDeadline() {
        // Lockout had already expired before reboot (remaining = 0)
        val stateExpired = PinRetryState(
            failedAttempts = 5,
            consecutiveLockouts = 1,
            blockedUntilElapsedRealtimeMillis = 30_000L, // deadline was 30s after attempt at 40s
            lastAttemptElapsedRealtimeMillis = 40_000L,  // deadline < lastAttempt → already expired
            blockBootCount = 3
        )
        val nowAfterReboot = 500L
        val reconciled = policy.reconcileForReboot(stateExpired, nowElapsedMillis = nowAfterReboot, currentBootCount = 4)
        // remaining = max(0, 30_000 - 40_000) = 0 → clear deadline
        assertEquals(0L, reconciled.blockedUntilElapsedRealtimeMillis)
    }
}
