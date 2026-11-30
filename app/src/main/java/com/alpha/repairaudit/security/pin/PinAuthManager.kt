package com.alpha.repairaudit.security.pin

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Coordinates PIN creation, PBKDF2 verification, and serialized monotonic retry/lockout
 * enforcement for B5.1-B5.4.
 *
 * The [clock] lambda provides the current "now" timestamp in the same domain as the values
 * stored in [PinRetryState]. In production (AppContainer) this should be
 * `SystemClock.elapsedRealtime()` for monotonic behaviour; the default of
 * `System.currentTimeMillis()` preserves backwards-compatibility with existing pure-JVM unit
 * tests that do not have access to Robolectric or mocked Android clocks.
 */
class PinAuthManager(
    private val credentialStore: PinCredentialStore,
    private val retryPolicy: PinRetryPolicy = PinRetryPolicy(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val bootCountProvider: () -> Int = { credentialStore.currentBootCount() }
) {
    private val authMutex = Mutex()

    fun observeHasPin(): Flow<Boolean> = credentialStore.observeHasPin()

    fun observeRetryState(): Flow<PinRetryState> = credentialStore.observeRetryState()

    suspend fun hasPin(): Boolean = credentialStore.hasPin()

    fun getKeySecurityInfo(): KeystoreSecurityInfo = credentialStore.getKeySecurityInfo()

    suspend fun getCurrentBlockStatus(): PinBlockStatus = authMutex.withLock {
        val now = clock()
        val bootCount = bootCountProvider()
        val state = reconcileStateIfRebooted(credentialStore.getRetryState(), now, bootCount)
        retryPolicy.evaluateBlockStatus(state, now, bootCount)
    }

    /**
     * Validates [pin] and [confirmPin] and stores a salted PBKDF2 verifier.
     */
    suspend fun createPin(pin: String, confirmPin: String): PinCreationResult {
        when (val validation = PinValidator.validate(pin, confirmPin)) {
            is PinValidationResult.Invalid -> {
                return PinCreationResult.ValidationFailed(
                    pinError = validation.pinError,
                    confirmError = validation.confirmError
                )
            }
            PinValidationResult.Valid -> Unit
        }

        return authMutex.withLock {
            val chars = pin.toCharArray()
            try {
                credentialStore.savePin(chars)
                PinCreationResult.Success
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                PinCreationResult.Error(
                    "Unable to store owner PIN securely: ${ex.localizedMessage ?: ex::class.java.simpleName}"
                )
            } finally {
                chars.fill('\u0000')
            }
        }
    }

    /**
     * Verifies [pin] against the stored salted PBKDF2 verifier while enforcing retry delays and
     * temporary lockouts under [authMutex] using the monotonic elapsed-realtime clock.
     */
    suspend fun verifyPin(pin: String): PinVerificationOutcome = authMutex.withLock {
        verifyPinLocked(pin, clock(), bootCountProvider())
    }

    /**
     * Safely rotates the owner PIN after verifying [currentPin] under retry/lockout protection (B5.6).
     * Never modifies repair sessions, scan inventories, or evidence records.
     */
    suspend fun changePin(
        currentPin: String,
        newPin: String,
        confirmNewPin: String
    ): PinResetResult = authMutex.withLock {
        val now = clock()
        val bootCount = bootCountProvider()
        try {
            if (!credentialStore.hasPin()) {
                return@withLock PinResetResult.NotConfigured
            }

            val currentRetryState = reconcileStateIfRebooted(credentialStore.getRetryState(), now, bootCount)
            val blockStatus = retryPolicy.evaluateBlockStatus(currentRetryState, now, bootCount)
            if (blockStatus.isBlocked) {
                return@withLock PinResetResult.Blocked(
                    remainingMillis = blockStatus.remainingMillis,
                    isLockout = blockStatus.isLockout,
                    failedAttempts = blockStatus.failedAttempts,
                    message = formatBlockedMessage(
                        remainingMillis = blockStatus.remainingMillis,
                        isLockout = blockStatus.isLockout
                    )
                )
            }

            if (currentPin.isEmpty()) {
                return@withLock PinResetResult.ValidationFailed(
                    currentPinError = "Enter your current PIN."
                )
            }

            when (val validation = PinValidator.validate(newPin, confirmNewPin)) {
                is PinValidationResult.Invalid -> {
                    return@withLock PinResetResult.ValidationFailed(
                        newPinError = validation.pinError,
                        confirmPinError = validation.confirmError
                    )
                }
                PinValidationResult.Valid -> Unit
            }

            when (val verification = verifyPinLocked(currentPin, now, bootCount)) {
                PinVerificationOutcome.Success -> {
                    val newChars = newPin.toCharArray()
                    try {
                        credentialStore.savePin(newChars)
                        PinResetResult.PinUpdated
                    } finally {
                        newChars.fill('\u0000')
                    }
                }
                is PinVerificationOutcome.InvalidPin -> PinResetResult.AuthFailed(
                    failedAttempts = verification.failedAttempts,
                    attemptsRemainingBeforeLockout = verification.attemptsRemainingBeforeLockout,
                    appliedBlockMillis = verification.appliedBlockMillis,
                    isLockout = verification.isLockout,
                    message = verification.message
                )
                is PinVerificationOutcome.Blocked -> PinResetResult.Blocked(
                    remainingMillis = verification.remainingMillis,
                    isLockout = verification.isLockout,
                    failedAttempts = verification.failedAttempts,
                    message = verification.message
                )
                PinVerificationOutcome.NotConfigured -> PinResetResult.NotConfigured
                is PinVerificationOutcome.StorageError -> PinResetResult.Error(verification.message)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            PinResetResult.Error(
                "Unable to update owner PIN: ${ex.localizedMessage ?: ex::class.java.simpleName}"
            )
        }
    }

    /**
     * Safely clears stored PIN credentials after verifying [currentPin] under retry/lockout
     * protection (B5.6). Leaves all session records, scans, and evidence untouched.
     */
    suspend fun resetAndClearCredentials(currentPin: String): PinResetResult = authMutex.withLock {
        val now = clock()
        val bootCount = bootCountProvider()
        try {
            if (!credentialStore.hasPin()) {
                return@withLock PinResetResult.NotConfigured
            }

            val currentRetryState = reconcileStateIfRebooted(credentialStore.getRetryState(), now, bootCount)
            val blockStatus = retryPolicy.evaluateBlockStatus(currentRetryState, now, bootCount)
            if (blockStatus.isBlocked) {
                return@withLock PinResetResult.Blocked(
                    remainingMillis = blockStatus.remainingMillis,
                    isLockout = blockStatus.isLockout,
                    failedAttempts = blockStatus.failedAttempts,
                    message = formatBlockedMessage(
                        remainingMillis = blockStatus.remainingMillis,
                        isLockout = blockStatus.isLockout
                    )
                )
            }

            if (currentPin.isEmpty()) {
                return@withLock PinResetResult.ValidationFailed(
                    currentPinError = "Enter your current PIN to reset PIN protection."
                )
            }

            when (val verification = verifyPinLocked(currentPin, now, bootCount)) {
                PinVerificationOutcome.Success -> {
                    credentialStore.clearAll()
                    PinResetResult.CredentialsCleared
                }
                is PinVerificationOutcome.InvalidPin -> PinResetResult.AuthFailed(
                    failedAttempts = verification.failedAttempts,
                    attemptsRemainingBeforeLockout = verification.attemptsRemainingBeforeLockout,
                    appliedBlockMillis = verification.appliedBlockMillis,
                    isLockout = verification.isLockout,
                    message = verification.message
                )
                is PinVerificationOutcome.Blocked -> PinResetResult.Blocked(
                    remainingMillis = verification.remainingMillis,
                    isLockout = verification.isLockout,
                    failedAttempts = verification.failedAttempts,
                    message = verification.message
                )
                PinVerificationOutcome.NotConfigured -> PinResetResult.NotConfigured
                is PinVerificationOutcome.StorageError -> PinResetResult.Error(verification.message)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            PinResetResult.Error(
                "Unable to reset owner PIN: ${ex.localizedMessage ?: ex::class.java.simpleName}"
            )
        }
    }

    private suspend fun reconcileStateIfRebooted(
        rawState: PinRetryState,
        nowElapsed: Long,
        bootCount: Int
    ): PinRetryState {
        val reconciled = retryPolicy.reconcileForReboot(rawState, nowElapsed, bootCount)
        if (reconciled != rawState) {
            credentialStore.updateRetryState(reconciled)
        }
        return reconciled
    }

    private suspend fun verifyPinLocked(
        pin: String,
        nowElapsed: Long,
        bootCount: Int
    ): PinVerificationOutcome {
        try {
            if (!credentialStore.hasPin()) {
                return PinVerificationOutcome.NotConfigured
            }

            val currentRetryState = reconcileStateIfRebooted(credentialStore.getRetryState(), nowElapsed, bootCount)
            val blockStatus = retryPolicy.evaluateBlockStatus(currentRetryState, nowElapsed, bootCount)
            if (blockStatus.isBlocked) {
                // Advance monotonic checkpoint within the same boot on explicit attempt while blocked
                // so a subsequent reboot does not unnecessarily expand already-elapsed wait time.
                if (nowElapsed > currentRetryState.lastAttemptElapsedRealtimeMillis &&
                    (bootCount < 0 || currentRetryState.blockBootCount < 0 || bootCount == currentRetryState.blockBootCount)
                ) {
                    credentialStore.updateRetryState(
                        currentRetryState.copy(lastAttemptElapsedRealtimeMillis = nowElapsed)
                    )
                }
                return PinVerificationOutcome.Blocked(
                    remainingMillis = blockStatus.remainingMillis,
                    isLockout = blockStatus.isLockout,
                    failedAttempts = blockStatus.failedAttempts,
                    message = formatBlockedMessage(
                        remainingMillis = blockStatus.remainingMillis,
                        isLockout = blockStatus.isLockout
                    )
                )
            }

            if (pin.isEmpty() || !pin.all { it in '0'..'9' }) {
                val decision = retryPolicy.recordFailure(currentRetryState, nowElapsed, bootCount)
                credentialStore.updateRetryState(decision.nextState)
                return buildInvalidOutcome(decision)
            }

            val chars = pin.toCharArray()
            val matched = try {
                credentialStore.verifyPin(chars)
            } finally {
                chars.fill('\u0000')
            }

            return if (matched) {
                if (currentRetryState != PinRetryState()) {
                    credentialStore.updateRetryState(PinRetryState())
                }
                PinVerificationOutcome.Success
            } else {
                val decision = retryPolicy.recordFailure(currentRetryState, nowElapsed, bootCount)
                credentialStore.updateRetryState(decision.nextState)
                buildInvalidOutcome(decision)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            return PinVerificationOutcome.StorageError(
                "Unable to verify owner PIN: ${ex.localizedMessage ?: ex::class.java.simpleName}"
            )
        }
    }

    private fun buildInvalidOutcome(decision: PinFailureDecision): PinVerificationOutcome.InvalidPin {
        val msg = when {
            decision.isLockout -> {
                val seconds = ceilSeconds(decision.appliedBlockMillis)
                "Too many incorrect PIN attempts. Access is temporarily locked for ${seconds}s."
            }
            decision.appliedBlockMillis > 0L -> {
                val seconds = ceilSeconds(decision.appliedBlockMillis)
                "Incorrect PIN. Wait ${seconds}s before retrying (${decision.attemptsRemainingBeforeLockout} attempt(s) left before lockout)."
            }
            else -> {
                "Incorrect PIN. ${decision.attemptsRemainingBeforeLockout} attempt(s) remaining before temporary lockout."
            }
        }
        return PinVerificationOutcome.InvalidPin(
            failedAttempts = decision.nextState.failedAttempts,
            attemptsRemainingBeforeLockout = decision.attemptsRemainingBeforeLockout,
            appliedBlockMillis = decision.appliedBlockMillis,
            isLockout = decision.isLockout,
            message = msg
        )
    }

    companion object {
        fun ceilSeconds(millis: Long): Long {
            if (millis <= 0L) return 0L
            return (millis + 999L) / 1000L
        }

        fun formatBlockedMessage(remainingMillis: Long, isLockout: Boolean): String {
            val seconds = ceilSeconds(remainingMillis)
            return if (isLockout) {
                "Too many incorrect attempts. Locked out for ${seconds}s."
            } else {
                "Retry delay active. Wait ${seconds}s before trying again."
            }
        }
    }
}
