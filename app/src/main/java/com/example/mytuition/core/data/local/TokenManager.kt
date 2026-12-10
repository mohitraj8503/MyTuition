package com.example.mytuition.core.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The pre-migration plain-DataStore file. Kept only as the migration source. */
private val Context.legacyDataStore by preferencesDataStore(name = "mytuition_prefs")

/**
 * The single place the PocketBase auth token and identity live.
 *
 * The token is stored in [EncryptedSharedPreferences] (AES256-SIV keys,
 * AES256-GCM values, key in the Android Keystore) — never in plaintext.
 * On first initialisation after the migration, any values still sitting in
 * the old plain `mytuition_prefs` DataStore are copied into the encrypted
 * store (only keys that are still absent there) and the old store is then
 * cleared, so no plaintext token lingers on disk.
 *
 * Fail-closed by design: if the Android Keystore is unavailable,
 * [createEncryptedPreferences] throws and the app must surface that
 * failure. There is deliberately NO fallback to plaintext storage.
 *
 * Public API is unchanged from the pre-migration version: same function
 * names, signatures, and Flow semantics. Reads are served from an
 * in-memory snapshot ([MutableStateFlow]) that is initialised from the
 * encrypted prefs and updated on every write — only this class writes
 * these values, so the snapshot can never go stale.
 *
 * @param prefs The encrypted backing store. Defaults to the real
 *  [EncryptedSharedPreferences]; tests inject an in-memory
 *  [SharedPreferences] so no Keystore is needed on the JVM.
 * @param legacyStore The old plain DataStore to migrate from. Defaults to
 *  the real `mytuition_prefs` file; tests inject a seeded store.
 */
class TokenManager(
    context: Context,
    private val prefs: SharedPreferences = createEncryptedPreferences(context.applicationContext),
    legacyStore: DataStore<Preferences>? = null
) {

    companion object {
        /** Encrypted store file name. */
        private const val ENCRYPTED_PREFS_FILE = "mytuition_prefs_encrypted"

        /** Marker written once the one-time migration has run (or was skipped). */
        private const val MIGRATION_COMPLETED_KEY = "migration_completed"

        private const val TOKEN_KEY_NAME = "pocketbase_token"
        private const val USER_ID_KEY_NAME = "pocketbase_user_id"
        private const val USER_ROLE_KEY_NAME = "pocketbase_user_role"
        private const val USER_NAME_KEY_NAME = "pocketbase_user_name"
        private const val USERNAME_KEY_NAME = "pocketbase_username"
        private const val INSTITUTE_ID_KEY_NAME = "pocketbase_institute_id"
        private const val ONBOARDING_COMPLETED_KEY_NAME = "onboarding_completed"
        private const val NOTIFICATIONS_ENABLED_KEY_NAME = "notifications_enabled"

        // Legacy DataStore keys — same names as the encrypted keys, so a
        // value can be copied across without renaming.
        private val TOKEN_KEY = stringPreferencesKey(TOKEN_KEY_NAME)
        private val USER_ID_KEY = stringPreferencesKey(USER_ID_KEY_NAME)
        private val USER_ROLE_KEY = stringPreferencesKey(USER_ROLE_KEY_NAME)
        private val USER_NAME_KEY = stringPreferencesKey(USER_NAME_KEY_NAME)
        private val USERNAME_KEY = stringPreferencesKey(USERNAME_KEY_NAME)
        private val INSTITUTE_ID_KEY = stringPreferencesKey(INSTITUTE_ID_KEY_NAME)
        private val ONBOARDING_COMPLETED_KEY = booleanPreferencesKey(ONBOARDING_COMPLETED_KEY_NAME)
        private val NOTIFICATIONS_ENABLED_KEY = booleanPreferencesKey(NOTIFICATIONS_ENABLED_KEY_NAME)

        /**
         * Builds the encrypted backing store. Throws [IllegalStateException]
         * (wrapping the Keystore error) when the Android Keystore is
         * unavailable — callers must surface that failure; there is no
         * plaintext fallback.
         */
        fun createEncryptedPreferences(context: Context): SharedPreferences {
            return try {
                val masterKey = MasterKey.Builder(context)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    context,
                    ENCRYPTED_PREFS_FILE,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            } catch (e: Exception) {
                throw IllegalStateException(
                    "Encrypted token storage is unavailable (Android Keystore error). " +
                        "MyTuition will not fall back to plaintext storage.",
                    e
                )
            }
        }
    }

    private val appContext: Context = context.applicationContext
    private val legacyDataStore: DataStore<Preferences> =
        legacyStore ?: appContext.legacyDataStore

    /** Serialises migration against writes so a write can never be clobbered. */
    private val writeMutex = Mutex()

    /** In-memory mirror of the encrypted prefs; the single source for Flows. */
    private val state = MutableStateFlow(readSnapshot())

    // Keep these transformations at property scope. Defining map lambdas in
    // getUserName() and getUsername() creates synthetic class names that only
    // differ by case; those collide on case-insensitive filesystems (Windows).
    private val displayNameFlow: Flow<String?> = state.map { snapshot -> snapshot.name }
    private val loginIdentifierFlow: Flow<String?> = state.map { snapshot -> snapshot.username }

    /** One-time migration, started on construction; see [awaitMigration]. */
    private val migrationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val migrationJob = migrationScope.launch { migrateIfNeeded() }

    /** Suspends until the one-time migration has finished (tests / callers that need determinism). */
    suspend fun awaitMigration() {
        migrationJob.join()
    }

    /** Reads every field from the encrypted prefs into one snapshot. */
    private fun readSnapshot(): Snapshot = Snapshot(
        token = prefs.getString(TOKEN_KEY_NAME, null),
        userId = prefs.getString(USER_ID_KEY_NAME, null),
        role = prefs.getString(USER_ROLE_KEY_NAME, null),
        name = prefs.getString(USER_NAME_KEY_NAME, null),
        username = prefs.getString(USERNAME_KEY_NAME, null),
        instituteId = prefs.getString(INSTITUTE_ID_KEY_NAME, null),
        onboardingCompleted = prefs.getBoolean(ONBOARDING_COMPLETED_KEY_NAME, false),
        notificationsEnabled = prefs.getBoolean(NOTIFICATIONS_ENABLED_KEY_NAME, true)
    )

    /**
     * One-time migration from the old plain DataStore. Runs once: if the
     * marker is already set, or the legacy store is empty, nothing is
     * copied. Values already present in the encrypted store are never
     * overwritten by stale legacy values (copy-if-absent per key). The
     * legacy store is cleared afterwards so no plaintext token remains.
     *
     * A corrupt/unreadable legacy file must not crash startup or leave a
     * plaintext token behind: the legacy file is dropped and migration is
     * marked done, so the user simply signs in again.
     */
    private suspend fun migrateIfNeeded() {
        writeMutex.withLock {
            if (prefs.getBoolean(MIGRATION_COMPLETED_KEY, false)) return
            try {
                val old = legacyDataStore.data.first()
                val editor = prefs.edit()
                if (!prefs.contains(TOKEN_KEY_NAME)) {
                    old[TOKEN_KEY]?.let { editor.putString(TOKEN_KEY_NAME, it) }
                }
                if (!prefs.contains(USER_ID_KEY_NAME)) {
                    old[USER_ID_KEY]?.let { editor.putString(USER_ID_KEY_NAME, it) }
                }
                if (!prefs.contains(USER_ROLE_KEY_NAME)) {
                    old[USER_ROLE_KEY]?.let { editor.putString(USER_ROLE_KEY_NAME, it) }
                }
                if (!prefs.contains(USER_NAME_KEY_NAME)) {
                    old[USER_NAME_KEY]?.let { editor.putString(USER_NAME_KEY_NAME, it) }
                }
                if (!prefs.contains(USERNAME_KEY_NAME)) {
                    old[USERNAME_KEY]?.let { editor.putString(USERNAME_KEY_NAME, it) }
                }
                if (!prefs.contains(INSTITUTE_ID_KEY_NAME)) {
                    old[INSTITUTE_ID_KEY]?.let { editor.putString(INSTITUTE_ID_KEY_NAME, it) }
                }
                if (!prefs.contains(ONBOARDING_COMPLETED_KEY_NAME)) {
                    old[ONBOARDING_COMPLETED_KEY]?.let { editor.putBoolean(ONBOARDING_COMPLETED_KEY_NAME, it) }
                }
                if (!prefs.contains(NOTIFICATIONS_ENABLED_KEY_NAME)) {
                    old[NOTIFICATIONS_ENABLED_KEY]?.let { editor.putBoolean(NOTIFICATIONS_ENABLED_KEY_NAME, it) }
                }
                editor.putBoolean(MIGRATION_COMPLETED_KEY, true)
                editor.apply()
                legacyDataStore.edit { it.clear() }
            } catch (_: Exception) {
                runCatching { legacyDataStore.edit { it.clear() } }
                prefs.edit().putBoolean(MIGRATION_COMPLETED_KEY, true).apply()
            }
            state.value = readSnapshot()
        }
    }

    /** Marks migration as done on every write, so a later write can never be undone by a stale migration. */
    private fun markMigrated(editor: SharedPreferences.Editor) {
        editor.putBoolean(MIGRATION_COMPLETED_KEY, true)
    }

    suspend fun saveSession(
        token: String,
        userId: String,
        role: String,
        name: String,
        username: String,
        instituteId: String = "inst_456"
    ) {
        writeMutex.withLock {
            val editor = prefs.edit()
            editor.putString(TOKEN_KEY_NAME, token)
            editor.putString(USER_ID_KEY_NAME, userId)
            editor.putString(USER_ROLE_KEY_NAME, role)
            editor.putString(USER_NAME_KEY_NAME, name)
            editor.putString(USERNAME_KEY_NAME, username)
            editor.putString(INSTITUTE_ID_KEY_NAME, instituteId)
            markMigrated(editor)
            editor.apply()
            state.value = readSnapshot()
        }
    }

    fun getToken(): Flow<String?> = state.map { it.token }
    suspend fun getTokenSync(): String? = state.value.token

    fun getUserId(): Flow<String?> = state.map { it.userId }
    suspend fun getUserIdSync(): String? = state.value.userId

    fun getUserRole(): Flow<String?> = state.map { it.role }
    suspend fun getUserRoleSync(): String? = state.value.role

    fun getUserName(): Flow<String?> = displayNameFlow
    fun getUsername(): Flow<String?> = loginIdentifierFlow
    fun getInstituteId(): Flow<String?> = state.map { it.instituteId }

    fun isOnboardingCompleted(): Flow<Boolean> = state.map { it.onboardingCompleted }
    suspend fun isOnboardingCompletedSync(): Boolean = state.value.onboardingCompleted
    suspend fun setOnboardingCompleted(completed: Boolean) {
        writeMutex.withLock {
            val editor = prefs.edit()
            editor.putBoolean(ONBOARDING_COMPLETED_KEY_NAME, completed)
            markMigrated(editor)
            editor.apply()
            state.value = readSnapshot()
        }
    }

    fun getNotificationsEnabled(): Flow<Boolean> = state.map { it.notificationsEnabled }
    suspend fun getNotificationsEnabledSync(): Boolean = state.value.notificationsEnabled
    suspend fun setNotificationsEnabled(enabled: Boolean) {
        writeMutex.withLock {
            val editor = prefs.edit()
            editor.putBoolean(NOTIFICATIONS_ENABLED_KEY_NAME, enabled)
            markMigrated(editor)
            editor.apply()
            state.value = readSnapshot()
        }
    }

    suspend fun clearSession() {
        writeMutex.withLock {
            val editor = prefs.edit()
            editor.remove(TOKEN_KEY_NAME)
            editor.remove(USER_ID_KEY_NAME)
            editor.remove(USER_ROLE_KEY_NAME)
            editor.remove(USER_NAME_KEY_NAME)
            editor.remove(USERNAME_KEY_NAME)
            editor.remove(INSTITUTE_ID_KEY_NAME)
            markMigrated(editor)
            editor.apply()
            state.value = readSnapshot()
        }
    }

    /** In-memory mirror of everything the encrypted prefs hold. */
    private data class Snapshot(
        val token: String?,
        val userId: String?,
        val role: String?,
        val name: String?,
        val username: String?,
        val instituteId: String?,
        val onboardingCompleted: Boolean,
        val notificationsEnabled: Boolean
    )
}
