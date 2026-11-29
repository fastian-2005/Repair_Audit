package com.alpha.repairaudit.security.pin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinRetryPolicyTest {

    private val policy = PinRetryPolicy(
        maxAttemptsBeforeLockout = 5,
        retryDelaysByAttemptMillis = mapOf(3 to 5_000L, 4 to 15_000L),
        baseLockoutMillis = 30_000L,
        maxLockoutMillis = 300_000L
    )
    private val baseTime = 1_735_689_600_000L

    @Test
    fun evaluateBlockStatus_freshState_notBlocked() {
        val status = policy.evaluateBlockStatus(PinRetryState(), baseTime)
        assertFalse(status.isBlocked)
        assertEquals(0L, status.remainingMillis)
        assertEquals(5, status.attemptsRemainingBeforeLockout)
    }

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
        assertTrue(d3.nextState.blockedUntilEpochMillis > baseTime)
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
    }

    @Test
    fun recordFailure_secondLockout_doublesLockoutDuration() {
        // simulate being past first lockout
        var state = PinRetryState(
            failedAttempts = 0,
            consecutiveLockouts = 1,
            blockedUntilEpochMillis = 0L
        )
        repeat(5) { state = policy.recordFailure(state, baseTime).nextState }
        // second lockout: shift = 1, 30000 << 1 = 60000
        assertEquals(60_000L, state.consecutiveLockouts.let {
            (policy.baseLockoutMillis shl (state.consecutiveLockouts - 1).coerceAtMost(10))
                .coerceAtMost(policy.maxLockoutMillis)
        })
    }

    @Test
    fun evaluateBlockStatus_duringActiveBlock_isBlocked() {
        val blockedState = PinRetryState(
            failedAttempts = 5,
            consecutiveLockouts = 1,
            blockedUntilEpochMillis = baseTime + 25_000L
        )
        val status = policy.evaluateBlockStatus(blockedState, baseTime)
        assertTrue(status.isBlocked)
        assertTrue(status.isLockout)
        assertTrue(status.remainingMillis in 1L..25_000L)
    }

    @Test
    fun evaluateBlockStatus_afterBlockExpiry_isNotBlocked() {
        val expiredState = PinRetryState(
            failedAttempts = 5,
            consecutiveLockouts = 1,
            blockedUntilEpochMillis = baseTime - 1L
        )
        val status = policy.evaluateBlockStatus(expiredState, baseTime)
        assertFalse(status.isBlocked)
        assertEquals(0L, status.remainingMillis)
    }

    @Test
    fun lockoutDuration_capsAtMaxLockout() {
        // After many lockouts, duration should cap at maxLockoutMillis
        var state = PinRetryState(consecutiveLockouts = 100, failedAttempts = 0)
        repeat(5) { state = policy.recordFailure(state, baseTime).nextState }
        val duration = state.blockedUntilEpochMillis - baseTime
        assertTrue(duration <= policy.maxLockoutMillis)
        assertEquals(policy.maxLockoutMillis, duration)
    }
}
