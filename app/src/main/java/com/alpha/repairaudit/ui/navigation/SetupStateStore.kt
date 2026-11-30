package com.alpha.repairaudit.ui.navigation

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Persisted and runtime setup status used to determine the application's entry route
 * and authentication gate state.
 */
data class SetupStatus(
    val hasCompletedOnboarding: Boolean = false,
    val hasAcknowledgedLimitations: Boolean = false,
    val hasConfiguredAuth: Boolean = false,
    val isSessionUnlocked: Boolean = false,
    val backgroundLockTimeoutMillis: Long = 0L,
    val isStandbyPausedByOwner: Boolean = false
)

/**
 * Abstraction over UI onboarding and authentication gate state so ViewModels remain testable
 * without Android Context or a duplicate Room database.
 */
interface SetupStateStore {
    fun observeSetupStatus(): Flow<SetupStatus>
    suspend fun getSetupStatus(): SetupStatus
    suspend fun markLimitationsAcknowledged()
    suspend fun markOnboardingCompleted()
    suspend fun markAuthConfigured()
    suspend fun markAuthConfiguredLocked()
    suspend fun clearAuthConfiguration()
    suspend fun setBackgroundLockTimeoutMillis(timeoutMillis: Long)
    suspend fun setStandbyPausedByOwner(paused: Boolean)
    suspend fun unlockSession()
    suspend fun lockSession()
    suspend fun resetOnboarding()
}

private val Context.uiSetupDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "repair_audit_ui_setup"
)

/**
 * DataStore-backed implementation of [SetupStateStore].
 * Persists first-time onboarding and authentication configuration flags while keeping
 * the active unlock state strictly in memory for security.
 */
class DataStoreSetupStateStore(
    private val dataStore: DataStore<Preferences>
) : SetupStateStore {

    constructor(context: Context) : this(context.applicationContext.uiSetupDataStore)

    private val isSessionUnlocked = MutableStateFlow(false)

    override fun observeSetupStatus(): Flow<SetupStatus> {
        val persistedFlow = dataStore.data.map { prefs ->
            PersistedSetupFlags(
                hasCompletedOnboarding = prefs[KEY_ONBOARDING_COMPLETED] ?: false,
                hasAcknowledgedLimitations = prefs[KEY_LIMITATIONS_ACKNOWLEDGED] ?: false,
                hasConfiguredAuth = prefs[KEY_AUTH_CONFIGURED] ?: false,
                backgroundLockTimeoutMillis = (prefs[KEY_BACKGROUND_LOCK_TIMEOUT_MS] ?: 0L)
                    .coerceAtLeast(0L),
                isStandbyPausedByOwner = prefs[KEY_STANDBY_PAUSED_BY_OWNER] ?: false
            )
        }
        return combine(persistedFlow, isSessionUnlocked) { flags, unlocked ->
            SetupStatus(
                hasCompletedOnboarding = flags.hasCompletedOnboarding,
                hasAcknowledgedLimitations = flags.hasAcknowledgedLimitations,
                hasConfiguredAuth = flags.hasConfiguredAuth,
                isSessionUnlocked = unlocked,
                backgroundLockTimeoutMillis = flags.backgroundLockTimeoutMillis,
                isStandbyPausedByOwner = flags.isStandbyPausedByOwner
            )
        }
    }

    override suspend fun getSetupStatus(): SetupStatus = observeSetupStatus().first()

    override suspend fun markLimitationsAcknowledged() {
        dataStore.edit { prefs ->
            prefs[KEY_LIMITATIONS_ACKNOWLEDGED] = true
        }
    }

    override suspend fun markOnboardingCompleted() {
        dataStore.edit { prefs ->
            prefs[KEY_ONBOARDING_COMPLETED] = true
            prefs[KEY_LIMITATIONS_ACKNOWLEDGED] = true
        }
    }

    override suspend fun markAuthConfigured() {
        dataStore.edit { prefs ->
            prefs[KEY_AUTH_CONFIGURED] = true
        }
        isSessionUnlocked.value = true
    }

    override suspend fun markAuthConfiguredLocked() {
        dataStore.edit { prefs ->
            prefs[KEY_AUTH_CONFIGURED] = true
        }
        isSessionUnlocked.value = false
    }

    override suspend fun clearAuthConfiguration() {
        dataStore.edit { prefs ->
            prefs[KEY_AUTH_CONFIGURED] = false
        }
        isSessionUnlocked.value = false
    }

    override suspend fun setBackgroundLockTimeoutMillis(timeoutMillis: Long) {
        require(timeoutMillis >= 0L) { "timeoutMillis must be >= 0" }
        dataStore.edit { prefs ->
            prefs[KEY_BACKGROUND_LOCK_TIMEOUT_MS] = timeoutMillis
        }
    }

    override suspend fun setStandbyPausedByOwner(paused: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_STANDBY_PAUSED_BY_OWNER] = paused
        }
    }

    override suspend fun unlockSession() {
        isSessionUnlocked.value = true
    }

    override suspend fun lockSession() {
        isSessionUnlocked.value = false
    }

    override suspend fun resetOnboarding() {
        dataStore.edit { prefs ->
            prefs[KEY_ONBOARDING_COMPLETED] = false
            prefs[KEY_LIMITATIONS_ACKNOWLEDGED] = false
        }
        isSessionUnlocked.value = false
    }

    private data class PersistedSetupFlags(
        val hasCompletedOnboarding: Boolean,
        val hasAcknowledgedLimitations: Boolean,
        val hasConfiguredAuth: Boolean,
        val backgroundLockTimeoutMillis: Long,
        val isStandbyPausedByOwner: Boolean
    )

    private companion object {
        val KEY_ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val KEY_LIMITATIONS_ACKNOWLEDGED = booleanPreferencesKey("limitations_acknowledged")
        val KEY_AUTH_CONFIGURED = booleanPreferencesKey("auth_configured")
        val KEY_BACKGROUND_LOCK_TIMEOUT_MS = longPreferencesKey("background_lock_timeout_ms")
        val KEY_STANDBY_PAUSED_BY_OWNER = booleanPreferencesKey("standby_paused_by_owner")
    }
}
