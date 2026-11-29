package com.alpha.repairaudit.security.pin

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets

/**
 * Abstraction for secure PIN verifier persistence and retry/lockout state storage (B5.2, B5.4).
 */
interface PinCredentialStore {
    fun observeHasPin(): Flow<Boolean>
    suspend fun hasPin(): Boolean
    suspend fun savePin(pinChars: CharArray)
    suspend fun verifyPin(candidatePinChars: CharArray): Boolean
    fun observeRetryState(): Flow<PinRetryState>
    suspend fun getRetryState(): PinRetryState
    suspend fun updateRetryState(retryState: PinRetryState)
    suspend fun clearAll()
}

private val Context.pinCredentialsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "repair_audit_pin_credentials"
)

/**
 * DataStore-backed implementation storing PBKDF2-HMAC-SHA256 salted verifiers wrapped with
 * [SecretProtector] (Android Keystore AES-GCM on device). Never writes the raw PIN or an
 * unsalted hash.
 */
class DataStorePinCredentialStore(
    private val dataStore: DataStore<Preferences>,
    private val pinHasher: Pbkdf2PinHasher = Pbkdf2PinHasher(),
    private val secretProtector: SecretProtector = AndroidKeystoreSecretProtector(),
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default
) : PinCredentialStore {

    constructor(context: Context) : this(
        dataStore = context.applicationContext.pinCredentialsDataStore
    )

    override fun observeHasPin(): Flow<Boolean> =
        dataStore.data.map { prefs -> !prefs[KEY_PROTECTED_VERIFIER].isNullOrBlank() }

    override suspend fun hasPin(): Boolean = observeHasPin().first()

    override suspend fun savePin(pinChars: CharArray) {
        val workingCopy = pinChars.copyOf()
        try {
            val encryptedBlob = withContext(computeDispatcher) {
                val record = pinHasher.createVerifier(workingCopy)
                val serialized = record.encode().toByteArray(StandardCharsets.UTF_8)
                try {
                    secretProtector.encrypt(serialized)
                } finally {
                    serialized.fill(0)
                }
            }
            dataStore.edit { prefs ->
                prefs[KEY_PROTECTED_VERIFIER] = encryptedBlob
                prefs[KEY_FAILED_ATTEMPTS] = 0
                prefs[KEY_CONSECUTIVE_LOCKOUTS] = 0
                prefs[KEY_BLOCKED_UNTIL] = 0L
                prefs[KEY_LAST_ATTEMPT_AT] = 0L
            }
        } finally {
            workingCopy.fill('\u0000')
            pinChars.fill('\u0000')
        }
    }

    override suspend fun verifyPin(candidatePinChars: CharArray): Boolean {
        val workingCopy = candidatePinChars.copyOf()
        try {
            val encodedBlob = dataStore.data.first()[KEY_PROTECTED_VERIFIER]
            if (encodedBlob.isNullOrBlank()) return false

            return withContext(computeDispatcher) {
                val decryptedBytes = secretProtector.decrypt(encodedBlob)
                val record = try {
                    PinVerifierRecord.decode(String(decryptedBytes, StandardCharsets.UTF_8))
                } finally {
                    decryptedBytes.fill(0)
                } ?: return@withContext false

                pinHasher.verify(workingCopy, record)
            }
        } finally {
            workingCopy.fill('\u0000')
            candidatePinChars.fill('\u0000')
        }
    }

    override fun observeRetryState(): Flow<PinRetryState> =
        dataStore.data.map { prefs -> prefs.toRetryState() }

    override suspend fun getRetryState(): PinRetryState =
        dataStore.data.first().toRetryState()

    override suspend fun updateRetryState(retryState: PinRetryState) {
        dataStore.edit { prefs ->
            prefs[KEY_FAILED_ATTEMPTS] = retryState.failedAttempts
            prefs[KEY_CONSECUTIVE_LOCKOUTS] = retryState.consecutiveLockouts
            prefs[KEY_BLOCKED_UNTIL] = retryState.blockedUntilEpochMillis
            prefs[KEY_LAST_ATTEMPT_AT] = retryState.lastAttemptEpochMillis
        }
    }

    override suspend fun clearAll() {
        dataStore.edit { it.clear() }
    }

    private fun Preferences.toRetryState(): PinRetryState = PinRetryState(
        failedAttempts = this[KEY_FAILED_ATTEMPTS] ?: 0,
        consecutiveLockouts = this[KEY_CONSECUTIVE_LOCKOUTS] ?: 0,
        blockedUntilEpochMillis = this[KEY_BLOCKED_UNTIL] ?: 0L,
        lastAttemptEpochMillis = this[KEY_LAST_ATTEMPT_AT] ?: 0L
    )

    private companion object {
        val KEY_PROTECTED_VERIFIER = stringPreferencesKey("protected_pin_verifier")
        val KEY_FAILED_ATTEMPTS = intPreferencesKey("pin_failed_attempts")
        val KEY_CONSECUTIVE_LOCKOUTS = intPreferencesKey("pin_consecutive_lockouts")
        val KEY_BLOCKED_UNTIL = longPreferencesKey("pin_blocked_until_epoch_ms")
        val KEY_LAST_ATTEMPT_AT = longPreferencesKey("pin_last_attempt_epoch_ms")
    }
}
