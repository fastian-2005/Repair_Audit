package com.alpha.repairaudit.data.local.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.alpha.repairaudit.core.model.OperatingMode
import com.alpha.repairaudit.core.model.OperatingModeState
import com.alpha.repairaudit.core.repository.OperatingModeRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Actual mode state and the separate standby preference live in DataStore, never duplicated in Room. */
class DataStoreOperatingModeRepository(private val dataStore: DataStore<Preferences>) : OperatingModeRepository {
    override fun observeModeState(): Flow<OperatingModeState> = dataStore.data.map { it.toModeState() }
    override suspend fun getModeState(): OperatingModeState = dataStore.data.first().toModeState()
    override fun observeStandbyEnabled(): Flow<Boolean> = dataStore.data.map { it[STANDBY_ENABLED] ?: false }
    override suspend fun isStandbyEnabled(): Boolean = dataStore.data.first()[STANDBY_ENABLED] ?: false
    override suspend fun setStandbyEnabled(enabled: Boolean) { dataStore.edit { it[STANDBY_ENABLED] = enabled } }
    override suspend fun updateOperatingMode(expectedMode: OperatingMode, expectedSessionId: String?,
        newMode: OperatingMode, newSessionId: String?, updatedAtEpochMillis: Long): Boolean {
        require(updatedAtEpochMillis >= 0)
        val desired = OperatingModeState(newMode, newSessionId, updatedAtEpochMillis)
        var changed = false
        dataStore.edit { prefs ->
            val current = prefs.toModeState()
            if (current.mode == expectedMode && current.sessionId == expectedSessionId) {
                prefs[MODE] = desired.mode.name
                prefs.remove(SESSION_ID)
                desired.sessionId?.let { prefs[SESSION_ID] = it }
                prefs[UPDATED_AT] = updatedAtEpochMillis
                changed = true
            }
        }
        return changed
    }
    private fun Preferences.toModeState(): OperatingModeState {
        val mode = enumValueOf<OperatingMode>(this[MODE] ?: OperatingMode.INACTIVE.name)
        val session = this[SESSION_ID]
        return OperatingModeState(mode, session, this[UPDATED_AT] ?: 0L)
    }
    companion object {
        private val MODE = stringPreferencesKey("operating_mode")
        private val SESSION_ID = stringPreferencesKey("operating_session_id")
        private val UPDATED_AT = longPreferencesKey("operating_mode_updated_at")
        private val STANDBY_ENABLED = booleanPreferencesKey("standby_enabled")
    }
}
