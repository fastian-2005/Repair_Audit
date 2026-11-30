package com.alpha.repairaudit.security.pin

/**
 * Result of validating a newly created owner PIN and its confirmation entry (B5.1).
 */
sealed interface PinValidationResult {
    data object Valid : PinValidationResult
    data class Invalid(
        val pinError: String? = null,
        val confirmError: String? = null
    ) : PinValidationResult
}

/**
 * Validates first-time / replacement owner PIN input for B5.1.
 */
object PinValidator {
    const val MIN_PIN_LENGTH = 4
    const val MAX_PIN_LENGTH = 8

    fun validate(pin: String, confirmPin: String): PinValidationResult {
        val pinError = validateSinglePin(pin)
        val confirmError = when {
            confirmPin.isEmpty() -> "Please confirm your PIN."
            pin != confirmPin -> "PINs do not match."
            else -> null
        }

        return if (pinError == null && confirmError == null) {
            PinValidationResult.Valid
        } else {
            PinValidationResult.Invalid(
                pinError = pinError,
                confirmError = confirmError
            )
        }
    }

    fun validateSinglePin(pin: String): String? {
        return when {
            pin.isEmpty() -> "Enter a $MIN_PIN_LENGTH–$MAX_PIN_LENGTH digit PIN."
            !pin.all { it in '0'..'9' } -> "PIN must contain numeric digits (0–9) only."
            pin.length < MIN_PIN_LENGTH -> "PIN must be at least $MIN_PIN_LENGTH digits."
            pin.length > MAX_PIN_LENGTH -> "PIN must be at most $MAX_PIN_LENGTH digits."
            pin.toSet().size == 1 -> "Choose a stronger PIN (avoid repeated digits like 0000)."
            isSimpleSequence(pin) -> "Choose a stronger PIN (avoid simple sequences like 1234)."
            else -> null
        }
    }

    private fun isSimpleSequence(pin: String): Boolean {
        if (pin.length < MIN_PIN_LENGTH) return false
        var ascending = true
        var descending = true
        for (i in 1 until pin.length) {
            val diff = pin[i] - pin[i - 1]
            if (diff != 1) ascending = false
            if (diff != -1) descending = false
        }
        return ascending || descending
    }
}

/**
 * Persisted retry protection counters and monotonic elapsed-realtime lockout deadlines (B5.4).
 *
 * Uses monotonic `elapsedRealtime` combined with persisted device boot count so changing the
 * system wall clock cannot shorten or bypass lockouts, and device reboots re-anchor any active
 * remaining lockout cleanly on the new boot's monotonic clock.
 */
data class PinRetryState(
    val failedAttempts: Int = 0,
    val consecutiveLockouts: Int = 0,
    val blockedUntilElapsedRealtimeMillis: Long = 0L,
    val lastAttemptElapsedRealtimeMillis: Long = 0L,
    val blockBootCount: Int = NO_BOOT_COUNT
) {
    companion object {
        const val NO_BOOT_COUNT = -1
    }
}

/**
 * Current cooldown / lockout status evaluated at a given monotonic timestamp.
 */
data class PinBlockStatus(
    val isBlocked: Boolean,
    val remainingMillis: Long,
    val isLockout: Boolean,
    val failedAttempts: Int,
    val attemptsRemainingBeforeLockout: Int
)

/**
 * Result of applying a failed PIN attempt to [PinRetryPolicy].
 */
data class PinFailureDecision(
    val nextState: PinRetryState,
    val appliedBlockMillis: Long,
    val isLockout: Boolean,
    val attemptsRemainingBeforeLockout: Int
)

/**
 * Configurable retry delay and temporary lockout policy for repeated incorrect PIN attempts (B5.4).
 */
class PinRetryPolicy(
    val maxAttemptsBeforeLockout: Int = DEFAULT_MAX_ATTEMPTS_BEFORE_LOCKOUT,
    val retryDelaysByAttemptMillis: Map<Int, Long> = DEFAULT_RETRY_DELAYS_MS,
    val baseLockoutMillis: Long = DEFAULT_BASE_LOCKOUT_MS,
    val maxLockoutMillis: Long = DEFAULT_MAX_LOCKOUT_MS
) {
    init {
        require(maxAttemptsBeforeLockout >= 1) { "maxAttemptsBeforeLockout must be >= 1" }
        require(baseLockoutMillis > 0L) { "baseLockoutMillis must be positive" }
        require(maxLockoutMillis >= baseLockoutMillis) { "maxLockoutMillis must be >= baseLockoutMillis" }
    }

    /**
     * Re-anchors an active block onto the current boot's monotonic clock if a device reboot
     * occurred (detected via [currentBootCount] change or [nowElapsedMillis] resetting below
     * [PinRetryState.lastAttemptElapsedRealtimeMillis]).
     */
    fun reconcileForReboot(
        state: PinRetryState,
        nowElapsedMillis: Long,
        currentBootCount: Int = PinRetryState.NO_BOOT_COUNT
    ): PinRetryState {
        if (state.blockedUntilElapsedRealtimeMillis <= 0L) {
            return state
        }
        val bootChanged = currentBootCount >= 0 &&
            state.blockBootCount >= 0 &&
            currentBootCount != state.blockBootCount
        val elapsedReset = nowElapsedMillis < state.lastAttemptElapsedRealtimeMillis
        if (!bootChanged && !elapsedReset) {
            return state
        }
        val remainingBeforeReboot =
            (state.blockedUntilElapsedRealtimeMillis - state.lastAttemptElapsedRealtimeMillis)
                .coerceIn(0L, maxLockoutMillis)
        return if (remainingBeforeReboot <= 0L) {
            state.copy(
                blockedUntilElapsedRealtimeMillis = 0L,
                lastAttemptElapsedRealtimeMillis = nowElapsedMillis,
                blockBootCount = currentBootCount
            )
        } else {
            state.copy(
                blockedUntilElapsedRealtimeMillis = nowElapsedMillis + remainingBeforeReboot,
                lastAttemptElapsedRealtimeMillis = nowElapsedMillis,
                blockBootCount = currentBootCount
            )
        }
    }

    fun evaluateBlockStatus(
        state: PinRetryState,
        nowElapsedMillis: Long,
        currentBootCount: Int = PinRetryState.NO_BOOT_COUNT
    ): PinBlockStatus {
        val effective = reconcileForReboot(state, nowElapsedMillis, currentBootCount)
        val rawRemaining = effective.blockedUntilElapsedRealtimeMillis - nowElapsedMillis
        val boundedRemaining = if (rawRemaining > 0L) {
            rawRemaining.coerceAtMost(maxLockoutMillis)
        } else {
            0L
        }
        val isBlocked = boundedRemaining > 0L
        val isLockout = isBlocked &&
            (effective.consecutiveLockouts > 0 || effective.failedAttempts >= maxAttemptsBeforeLockout)
        val remainingAttempts = (maxAttemptsBeforeLockout - effective.failedAttempts).coerceAtLeast(0)
        return PinBlockStatus(
            isBlocked = isBlocked,
            remainingMillis = boundedRemaining,
            isLockout = isLockout,
            failedAttempts = effective.failedAttempts,
            attemptsRemainingBeforeLockout = remainingAttempts
        )
    }

    fun recordFailure(
        current: PinRetryState,
        nowElapsedMillis: Long,
        currentBootCount: Int = PinRetryState.NO_BOOT_COUNT
    ): PinFailureDecision {
        val nextAttempts = current.failedAttempts + 1
        return if (nextAttempts >= maxAttemptsBeforeLockout) {
            val nextLockouts = current.consecutiveLockouts + 1
            val shift = (nextLockouts - 1).coerceAtMost(10)
            val lockoutDuration = (baseLockoutMillis shl shift).coerceAtMost(maxLockoutMillis)
            val nextState = PinRetryState(
                failedAttempts = nextAttempts,
                consecutiveLockouts = nextLockouts,
                blockedUntilElapsedRealtimeMillis = nowElapsedMillis + lockoutDuration,
                lastAttemptElapsedRealtimeMillis = nowElapsedMillis,
                blockBootCount = currentBootCount
            )
            PinFailureDecision(
                nextState = nextState,
                appliedBlockMillis = lockoutDuration,
                isLockout = true,
                attemptsRemainingBeforeLockout = 0
            )
        } else {
            val delayMillis = retryDelaysByAttemptMillis[nextAttempts] ?: 0L
            val blockedUntil = if (delayMillis > 0L) nowElapsedMillis + delayMillis else 0L
            val nextState = PinRetryState(
                failedAttempts = nextAttempts,
                consecutiveLockouts = current.consecutiveLockouts,
                blockedUntilElapsedRealtimeMillis = blockedUntil,
                lastAttemptElapsedRealtimeMillis = nowElapsedMillis,
                blockBootCount = currentBootCount
            )
            PinFailureDecision(
                nextState = nextState,
                appliedBlockMillis = delayMillis,
                isLockout = false,
                attemptsRemainingBeforeLockout = maxAttemptsBeforeLockout - nextAttempts
            )
        }
    }

    companion object {
        const val DEFAULT_MAX_ATTEMPTS_BEFORE_LOCKOUT = 5
        const val DEFAULT_BASE_LOCKOUT_MS = 30_000L
        const val DEFAULT_MAX_LOCKOUT_MS = 300_000L
        val DEFAULT_RETRY_DELAYS_MS: Map<Int, Long> = mapOf(
            3 to 5_000L,
            4 to 15_000L
        )
    }
}

/**
 * Outcome returned when creating a PIN via [PinAuthManager.createPin].
 */
sealed interface PinCreationResult {
    data object Success : PinCreationResult
    data class ValidationFailed(
        val pinError: String? = null,
        val confirmError: String? = null
    ) : PinCreationResult

    data class Error(val message: String) : PinCreationResult
}

/**
 * Outcome returned when verifying an entered PIN via [PinAuthManager.verifyPin].
 */
sealed interface PinVerificationOutcome {
    data object Success : PinVerificationOutcome

    data class InvalidPin(
        val failedAttempts: Int,
        val attemptsRemainingBeforeLockout: Int,
        val appliedBlockMillis: Long,
        val isLockout: Boolean,
        val message: String
    ) : PinVerificationOutcome

    data class Blocked(
        val remainingMillis: Long,
        val isLockout: Boolean,
        val failedAttempts: Int,
        val message: String
    ) : PinVerificationOutcome

    data object NotConfigured : PinVerificationOutcome

    data class StorageError(val message: String) : PinVerificationOutcome
}

/**
 * Outcome returned when replacing or clearing owner PIN credentials via [PinAuthManager] (B5.6).
 */
sealed interface PinResetResult {
    data object PinUpdated : PinResetResult
    data object CredentialsCleared : PinResetResult

    data class ValidationFailed(
        val currentPinError: String? = null,
        val newPinError: String? = null,
        val confirmPinError: String? = null
    ) : PinResetResult

    data class AuthFailed(
        val failedAttempts: Int,
        val attemptsRemainingBeforeLockout: Int,
        val appliedBlockMillis: Long,
        val isLockout: Boolean,
        val message: String
    ) : PinResetResult

    data class Blocked(
        val remainingMillis: Long,
        val isLockout: Boolean,
        val failedAttempts: Int,
        val message: String
    ) : PinResetResult

    data object NotConfigured : PinResetResult

    data class Error(val message: String) : PinResetResult
}
