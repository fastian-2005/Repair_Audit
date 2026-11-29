package com.alpha.repairaudit.ui.navigation

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DataStoreSetupStateStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun markOnboardingCompleted_persistsAcrossStoreInstancesToPreventSetupRepetition(): Unit = runBlocking {
        val prefsFile = tempFolder.newFile("setup_test.preferences_pb")

        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore1 = PreferenceDataStoreFactory.create(scope = scope1) { prefsFile }
        val store1 = DataStoreSetupStateStore(dataStore1)

        val initial = store1.getSetupStatus()
        assertFalse(initial.hasCompletedOnboarding)
        assertFalse(initial.hasAcknowledgedLimitations)
        assertFalse(initial.hasConfiguredAuth)
        assertEquals(
            RepairAuditRoute.Welcome.route,
            NavigationViewModel.resolveStartDestination(initial)
        )

        store1.markOnboardingCompleted()
        store1.markAuthConfigured()
        val afterSetup = store1.getSetupStatus()
        assertTrue(afterSetup.hasCompletedOnboarding)
        assertTrue(afterSetup.hasAcknowledgedLimitations)
        assertTrue(afterSetup.hasConfiguredAuth)
        assertTrue(afterSetup.isSessionUnlocked)
        scope1.coroutineContext.job.cancelAndJoin()

        // Simulate cold restart with a fresh DataStoreSetupStateStore instance reading same file
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore2 = PreferenceDataStoreFactory.create(scope = scope2) { prefsFile }
        val store2 = DataStoreSetupStateStore(dataStore2)

        val relaunched = store2.getSetupStatus()
        assertTrue(relaunched.hasCompletedOnboarding)
        assertTrue(relaunched.hasAcknowledgedLimitations)
        assertTrue(relaunched.hasConfiguredAuth)
        assertFalse(relaunched.isSessionUnlocked)
        assertEquals(
            "authentication?mode=UNLOCK",
            NavigationViewModel.resolveStartDestination(relaunched)
        )

        store2.resetOnboarding()
        val afterReset = store2.getSetupStatus()
        assertFalse(afterReset.hasCompletedOnboarding)
        assertFalse(afterReset.hasAcknowledgedLimitations)
        assertFalse(afterReset.isSessionUnlocked)
        scope2.coroutineContext.job.cancelAndJoin()
    }

    @Test
    fun authConfigTimeoutAndClear_persistAcrossRestartInstances(): Unit = runBlocking {
        val prefsFile = tempFolder.newFile("setup_auth_lifecycle.preferences_pb")

        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore1 = PreferenceDataStoreFactory.create(scope = scope1) { prefsFile }
        val store1 = DataStoreSetupStateStore(dataStore1)

        store1.markOnboardingCompleted()
        store1.markAuthConfiguredLocked()
        store1.setBackgroundLockTimeoutMillis(60_000L)

        val status1 = store1.getSetupStatus()
        assertTrue(status1.hasConfiguredAuth)
        assertFalse(status1.isSessionUnlocked)
        assertEquals(60_000L, status1.backgroundLockTimeoutMillis)

        store1.unlockSession()
        assertTrue(store1.getSetupStatus().isSessionUnlocked)
        scope1.coroutineContext.job.cancelAndJoin()

        // Simulate app / device restart: unlock state must never survive process restart
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore2 = PreferenceDataStoreFactory.create(scope = scope2) { prefsFile }
        val store2 = DataStoreSetupStateStore(dataStore2)

        val restarted = store2.getSetupStatus()
        assertTrue(restarted.hasConfiguredAuth)
        assertFalse(restarted.isSessionUnlocked)
        assertEquals(60_000L, restarted.backgroundLockTimeoutMillis)

        store2.clearAuthConfiguration()
        val cleared = store2.getSetupStatus()
        assertFalse(cleared.hasConfiguredAuth)
        assertFalse(cleared.isSessionUnlocked)
        scope2.coroutineContext.job.cancelAndJoin()
    }
}
