package com.alpha.repairaudit.security.pin

import android.content.Context
import android.provider.Settings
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

    fun currentBootCount(): Int = PinRetryState.NO_BOOT_COUNT

    fun getKeySecurityInfo(): KeystoreSecurityInfo = KeystoreSecurityInfo(
        securityLevel = KeySecurityLevel.UNKNOWN,
        isHardwareBacked = false,
        keyAlias = null,
        keyExists = false,
        apiLevel = android.os.Build.VERSION.SDK_INT,
        assuranceSummary = "Test or custom PinCredentialStore.",
        lowerAssuranceDisclosure = "Hardware Keystore backing is not verified."
    )
}

private val Context.pinCredentialsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "repair_audit_pin_credentials"
)

internal object DeviceBootCounter {
    fun readBootCount(context: Context): Int {
        return try {
            Settings.Global.getInt(
                context.applicationContext.contentResolver,
                Settings.Global.BOOT_COUNT,
                PinRetryState.NO_BOOT_COUNT
            )
        } catch (_: Exception) {
            PinRetryState.NO_BOOT_COUNT
        }
    }
}

/**
 * DataStore-backed implementation storing PBKDF2-HMAC-SHA256 salted verifiers wrapped with
 * [SecretProtector] (Android Keystore AES-256-GCM on device; inspectable via [getKeySecurityInfo]).
 * Never writes the raw PIN or an unsalted hash.
 */
class DataStorePinCredentialStore(
    private val dataStore: DataStore<Preferences>,
    private val pinHasher: Pbkdf2PinHasher = Pbkdf2PinHasher(),
    private val secretProtector: SecretProtector = AndroidKeystoreSecretProtector(),
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val bootCountReader: () -> Int = { PinRetryState.NO_BOOT_COUNT }
) : PinCredentialStore {

    constructor(
        context: Context,
        secretProtector: SecretProtector = AndroidKeystoreSecretProtector()
    ) : this(
        dataStore = context.applicationContext.pinCredentialsDataStore,
        secretProtector = secretProtector,
        bootCountReader = { DeviceBootCounter.readBootCount(context.applicationContext) }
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
                prefs[KEY_BLOCKED_UNTIL_ELAPSED] = 0L
                prefs[KEY_LAST_ATTEMPT_ELAPSED] = 0L
                prefs[KEY_BLOCK_BOOT_COUNT] = PinRetryState.NO_BOOT_COUNT
                prefs.remove(LEGACY_KEY_BLOCKED_UNTIL_EPOCH)
                prefs.remove(LEGACY_KEY_LAST_ATTEMPT_EPOCH)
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
            prefs[KEY_BLOCKED_UNTIL_ELAPSED] = retryState.blockedUntilElapsedRealtimeMillis
            prefs[KEY_LAST_ATTEMPT_ELAPSED] = retryState.lastAttemptElapsedRealtimeMillis
            prefs[KEY_BLOCK_BOOT_COUNT] = retryState.blockBootCount
            prefs.remove(LEGACY_KEY_BLOCKED_UNTIL_EPOCH)
            prefs.remove(LEGACY_KEY_LAST_ATTEMPT_EPOCH)
        }
    }

    override suspend fun clearAll() {
        dataStore.edit { it.clear() }
    }

    override fun currentBootCount(): Int = bootCountReader()

    override fun getKeySecurityInfo(): KeystoreSecurityInfo = secretProtector.inspectKeySecurity()

    private fun Preferences.toRetryState(): PinRetryState = PinRetryState(
        failedAttempts = this[KEY_FAILED_ATTEMPTS] ?: 0,
        consecutiveLockouts = this[KEY_CONSECUTIVE_LOCKOUTS] ?: 0,
        blockedUntilElapsedRealtimeMillis = this[KEY_BLOCKED_UNTIL_ELAPSED] ?: 0L,
        lastAttemptElapsedRealtimeMillis = this[KEY_LAST_ATTEMPT_ELAPSED] ?: 0L,
        blockBootCount = this[KEY_BLOCK_BOOT_COUNT] ?: PinRetryState.NO_BOOT_COUNT
    )

    private companion object {
        val KEY_PROTECTED_VERIFIER = stringPreferencesKey("protected_pin_verifier")
        val KEY_FAILED_ATTEMPTS = intPreferencesKey("pin_failed_attempts")
        val KEY_CONSECUTIVE_LOCKOUTS = intPreferencesKey("pin_consecutive_lockouts")
        val KEY_BLOCKED_UNTIL_ELAPSED = longPreferencesKey("pin_blocked_until_elapsed_ms")
        val KEY_LAST_ATTEMPT_ELAPSED = longPreferencesKey("pin_last_attempt_elapsed_ms")
        val KEY_BLOCK_BOOT_COUNT = intPreferencesKey("pin_block_boot_count")

        // Legacy wall-clock keys removed on write; never read as monotonic deadlines.
        val LEGACY_KEY_BLOCKED_UNTIL_EPOCH = longPreferencesKey("pin_blocked_until_epoch_ms")
        val LEGACY_KEY_LAST_ATTEMPT_EPOCH = longPreferencesKey("pin_last_attempt_epoch_ms")
    }
}
