package com.alpha.repairaudit.monitoring.scheduling

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.alpha.repairaudit.core.model.SessionStatus
import com.alpha.repairaudit.security.pin.PinRetryState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Persistent recovery & schedule checkpoint used to distinguish device reboots from ordinary
 * process restarts and to guarantee idempotent gap recording without duplicate entries.
 */
data class RecoveryCheckpoint(
    val lastObservedBootCount: Int = PinRetryState.NO_BOOT_COUNT,
    val lastRecoveredSessionId: String? = null,
    val lastRecoveredSessionStatus: String? = null,
    val lastRecoveredBootCount: Int = PinRetryState.NO_BOOT_COUNT,
    val lastStandbyBootCountRecovered: Int = PinRetryState.NO_BOOT_COUNT,
    val scheduledPeriodicSessionId: String? = null,
    val scheduledPeriodicIntervalMinutes: Long? = null
)

interface RecoveryCheckpointStore {
    fun observeCheckpoint(): Flow<RecoveryCheckpoint>
    suspend fun getCheckpoint(): RecoveryCheckpoint
    suspend fun recordObservedBootCount(bootCount: Int)
    suspend fun recordSessionRecovered(sessionId: String, status: SessionStatus, bootCount: Int)
    suspend fun clearSessionRecovery(sessionId: String)
    suspend fun recordStandbyBootRecovered(bootCount: Int)
    suspend fun setScheduledPeriodicScanMetadata(sessionId: String, intervalMinutes: Long)
    suspend fun clearScheduledPeriodicScanMetadata()
}

private val Context.recoveryCheckpointDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "repair_audit_recovery_checkpoint"
)

class DataStoreRecoveryCheckpointStore(
    private val dataStore: DataStore<Preferences>
) : RecoveryCheckpointStore {

    constructor(context: Context) : this(context.applicationContext.recoveryCheckpointDataStore)

    override fun observeCheckpoint(): Flow<RecoveryCheckpoint> =
        dataStore.data.map { it.toCheckpoint() }

    override suspend fun getCheckpoint(): RecoveryCheckpoint =
        dataStore.data.first().toCheckpoint()

    override suspend fun recordObservedBootCount(bootCount: Int) {
        if (bootCount < 0) return
        dataStore.edit { prefs ->
            prefs[KEY_LAST_OBSERVED_BOOT_COUNT] = bootCount
        }
    }

    override suspend fun recordSessionRecovered(
        sessionId: String,
        status: SessionStatus,
        bootCount: Int
    ) {
        dataStore.edit { prefs ->
            prefs[KEY_LAST_RECOVERED_SESSION_ID] = sessionId
            prefs[KEY_LAST_RECOVERED_SESSION_STATUS] = status.name
            prefs[KEY_LAST_RECOVERED_BOOT_COUNT] = bootCount
        }
    }

    override suspend fun clearSessionRecovery(sessionId: String) {
        dataStore.edit { prefs ->
            if (prefs[KEY_LAST_RECOVERED_SESSION_ID] == sessionId) {
                prefs.remove(KEY_LAST_RECOVERED_SESSION_ID)
                prefs.remove(KEY_LAST_RECOVERED_SESSION_STATUS)
                prefs.remove(KEY_LAST_RECOVERED_BOOT_COUNT)
            }
        }
    }

    override suspend fun recordStandbyBootRecovered(bootCount: Int) {
        dataStore.edit { prefs ->
            prefs[KEY_LAST_STANDBY_BOOT_COUNT_RECOVERED] = bootCount
        }
    }

    override suspend fun setScheduledPeriodicScanMetadata(
        sessionId: String,
        intervalMinutes: Long
    ) {
        dataStore.edit { prefs ->
            prefs[KEY_SCHEDULED_PERIODIC_SESSION_ID] = sessionId
            prefs[KEY_SCHEDULED_PERIODIC_INTERVAL_MINUTES] = intervalMinutes
        }
    }

    override suspend fun clearScheduledPeriodicScanMetadata() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_SCHEDULED_PERIODIC_SESSION_ID)
            prefs.remove(KEY_SCHEDULED_PERIODIC_INTERVAL_MINUTES)
        }
    }

    private fun Preferences.toCheckpoint(): RecoveryCheckpoint = RecoveryCheckpoint(
        lastObservedBootCount = this[KEY_LAST_OBSERVED_BOOT_COUNT] ?: PinRetryState.NO_BOOT_COUNT,
        lastRecoveredSessionId = this[KEY_LAST_RECOVERED_SESSION_ID],
        lastRecoveredSessionStatus = this[KEY_LAST_RECOVERED_SESSION_STATUS],
        lastRecoveredBootCount = this[KEY_LAST_RECOVERED_BOOT_COUNT] ?: PinRetryState.NO_BOOT_COUNT,
        lastStandbyBootCountRecovered = this[KEY_LAST_STANDBY_BOOT_COUNT_RECOVERED]
            ?: PinRetryState.NO_BOOT_COUNT,
        scheduledPeriodicSessionId = this[KEY_SCHEDULED_PERIODIC_SESSION_ID],
        scheduledPeriodicIntervalMinutes = this[KEY_SCHEDULED_PERIODIC_INTERVAL_MINUTES]
    )

    private companion object {
        val KEY_LAST_OBSERVED_BOOT_COUNT = intPreferencesKey("last_observed_boot_count")
        val KEY_LAST_RECOVERED_SESSION_ID = stringPreferencesKey("last_recovered_session_id")
        val KEY_LAST_RECOVERED_SESSION_STATUS = stringPreferencesKey("last_recovered_session_status")
        val KEY_LAST_RECOVERED_BOOT_COUNT = intPreferencesKey("last_recovered_boot_count")
        val KEY_LAST_STANDBY_BOOT_COUNT_RECOVERED = intPreferencesKey("last_standby_boot_count_recovered")
        val KEY_SCHEDULED_PERIODIC_SESSION_ID = stringPreferencesKey("scheduled_periodic_session_id")
        val KEY_SCHEDULED_PERIODIC_INTERVAL_MINUTES = longPreferencesKey("scheduled_periodic_interval_min")
    }
}
