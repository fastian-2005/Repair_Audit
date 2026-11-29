package com.alpha.repairaudit.data.local.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import com.alpha.repairaudit.core.model.StandbyDefaults
import com.alpha.repairaudit.core.repository.StandbySettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

class DataStoreStandbySettingsRepository(private val dataStore: DataStore<Preferences>) : StandbySettingsRepository {
    override fun observeIntervalMinutes(): Flow<Long> =
        dataStore.data.map { it[INTERVAL_MINUTES] ?: StandbyDefaults.DEFAULT_INTERVAL_MINUTES }

    override suspend fun getIntervalMinutes(): Long = observeIntervalMinutes().first()

    override suspend fun setIntervalMinutes(minutes: Long) {
        require(minutes >= StandbyDefaults.MIN_INTERVAL_MINUTES)
        dataStore.edit { it[INTERVAL_MINUTES] = minutes }
    }

    private companion object {
        val INTERVAL_MINUTES = longPreferencesKey("standby_interval_minutes")
    }
}
