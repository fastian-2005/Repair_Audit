package com.alpha.repairaudit.security.pin

import android.os.SystemClock
import com.alpha.repairaudit.ui.navigation.SetupStateStore
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Configurable background grace timeout before requiring owner re-authentication (B5.5).
 */
enum class AppLockTimeout(
    val timeoutMillis: Long,
    val label: String
) {
    IMMEDIATE(0L, "Immediately when leaving app"),
    THIRTY_SECONDS(30_000L, "After 30 seconds in background"),
    ONE_MINUTE(60_000L, "After 1 minute in background"),
    FIVE_MINUTES(300_000L, "After 5 minutes in background");

    companion object {
        fun fromMillis(millis: Long): AppLockTimeout =
            entries.firstOrNull { it.timeoutMillis == millis } ?: IMMEDIATE
    }
}

/**
 * Reason the UI session transitioned into the locked state.
 */
enum class AuthLockReason {
    APP_START_OR_RESTART,
    RETURNED_FROM_BACKGROUND,
    SCREEN_OFF,
    RECONCILED_EXISTING_PIN
}

/**
 * Coordinates the app-lock lifecycle across cold starts, app/device restarts, background/foreground
 * transitions, and screen-off events (B5.5).
 *
 * UI lock state in [SetupStateStore] is strictly isolated from background monitoring state
 * ([OperatingModeRepository], WorkManager standby, and Room session/evidence repositories).
 */
class AuthLifecycleManager(
    private val setupStateStore: SetupStateStore,
    private val pinAuthManager: PinAuthManager,
    private val monotonicClockMillis: () -> Long = { SystemClock.elapsedRealtime() },
    private val maxSystemFlowSuppressionMillis: Long = DEFAULT_SYSTEM_FLOW_SUPPRESSION_MS
) {
    private val mutex = Mutex()
    private var backgroundedAtMillis: Long? = null
    private var externalSystemFlowStartedAtMillis: Long? = null

    private val _lockEvents = MutableSharedFlow<AuthLockReason>(extraBufferCapacity = 4)
    val lockEvents: SharedFlow<AuthLockReason> = _lockEvents.asSharedFlow()

    /**
     * Reconciles persisted PIN presence with [SetupStateStore] at process/activity startup.
     * Because unlock state is held strictly in memory, app restarts and device reboots
     * always require authentication whenever a PIN verifier exists.
     */
    suspend fun reconcileOnAppStart(): AuthLockReason? = mutex.withLock {
        val status = setupStateStore.getSetupStatus()
        val hasPin = pinAuthManager.hasPin()

        if (hasPin && !status.hasConfiguredAuth) {
            setupStateStore.markAuthConfiguredLocked()
            _lockEvents.tryEmit(AuthLockReason.RECONCILED_EXISTING_PIN)
            return@withLock AuthLockReason.RECONCILED_EXISTING_PIN
        }

        if (status.hasConfiguredAuth && !status.isSessionUnlocked) {
            return@withLock AuthLockReason.APP_START_OR_RESTART
        }

        null
    }

    /**
     * Marks that the UI is intentionally launching an Android system picker or settings screen
     * (such as SAF folder selection or Usage Access settings) so a brief return does not
     * immediately trigger auto-lock before [maxSystemFlowSuppressionMillis] elapses.
     */
    fun onExternalSystemFlowLaunched() {
        externalSystemFlowStartedAtMillis = monotonicClockMillis()
    }

    /**
     * Called when the app leaves the foreground (`ON_STOP`).
     * Configuration changes (such as screen rotation) never lock the active session.
     */
    suspend fun onAppBackgrounded(isConfigurationChange: Boolean = false) = mutex.withLock {
        if (isConfigurationChange) return@withLock

        val now = monotonicClockMillis()
        backgroundedAtMillis = now

        val status = setupStateStore.getSetupStatus()
        if (!status.hasConfiguredAuth || !status.isSessionUnlocked) return@withLock

        val systemFlowStarted = externalSystemFlowStartedAtMillis
        val isWithinSystemFlowWindow = systemFlowStarted != null &&
            (now - systemFlowStarted).coerceAtLeast(0L) <= maxSystemFlowSuppressionMillis

        if (!isWithinSystemFlowWindow && status.backgroundLockTimeoutMillis == 0L) {
            setupStateStore.lockSession()
            _lockEvents.tryEmit(AuthLockReason.RETURNED_FROM_BACKGROUND)
        }
    }

    /**
     * Called when the app returns to the foreground (`ON_START`).
     * Returns `true` if authentication is currently required to access protected screens.
     */
    suspend fun onAppForegrounded(): Boolean = mutex.withLock {
        val backgroundAt = backgroundedAtMillis
        backgroundedAtMillis = null

        val systemFlowStarted = externalSystemFlowStartedAtMillis
        externalSystemFlowStartedAtMillis = null

        val status = setupStateStore.getSetupStatus()
        val hasPin = pinAuthManager.hasPin()

        if (hasPin && !status.hasConfiguredAuth) {
            setupStateStore.markAuthConfiguredLocked()
            _lockEvents.tryEmit(AuthLockReason.RECONCILED_EXISTING_PIN)
            return@withLock true
        }

        if (!status.hasConfiguredAuth) {
            return@withLock false
        }

        if (!status.isSessionUnlocked) {
            return@withLock true
        }

        if (backgroundAt != null) {
            val now = monotonicClockMillis()
            val systemFlowElapsed = if (systemFlowStarted != null) {
                now - systemFlowStarted
            } else {
                Long.MAX_VALUE
            }
            if (systemFlowStarted != null &&
                systemFlowElapsed >= 0L &&
                systemFlowElapsed <= maxSystemFlowSuppressionMillis
            ) {
                return@withLock false
            }

            val backgroundElapsed = now - backgroundAt
            if (backgroundElapsed < 0L || backgroundElapsed >= status.backgroundLockTimeoutMillis) {
                setupStateStore.lockSession()
                _lockEvents.tryEmit(AuthLockReason.RETURNED_FROM_BACKGROUND)
                return@withLock true
            }
        }

        false
    }

    /**
     * Locks immediately when the device screen turns off while an authenticated session is active.
     * Returns `true` if owner authentication is required.
     */
    suspend fun onScreenTurnedOff(): Boolean = mutex.withLock {
        externalSystemFlowStartedAtMillis = null
        val status = setupStateStore.getSetupStatus()
        if (status.hasConfiguredAuth && status.isSessionUnlocked) {
            setupStateStore.lockSession()
            _lockEvents.tryEmit(AuthLockReason.SCREEN_OFF)
            return@withLock true
        }
        status.hasConfiguredAuth
    }

    suspend fun setBackgroundLockTimeout(timeout: AppLockTimeout) {
        setupStateStore.setBackgroundLockTimeoutMillis(timeout.timeoutMillis)
    }

    companion object {
        const val DEFAULT_SYSTEM_FLOW_SUPPRESSION_MS = 120_000L
    }
}
