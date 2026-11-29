package com.alpha.repairaudit.monitoring.background

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore

val Context.repairAuditDataStore: DataStore<Preferences> by preferencesDataStore(name = "repair_audit_prefs")
