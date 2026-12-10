package com.example.mytuition.feature.auth

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import com.example.mytuition.core.data.local.TokenManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

/**
 * Tests for [TokenManager]'s encrypted storage and one-time migration.
 *
 * The real [EncryptedSharedPreferences] creation (Android Keystore) is
 * deliberately NOT exercised here — it cannot run on the JVM and
 * Robolectric's Keystore shadow does not prove anything about a real
 * device. Instead these tests inject an in-memory [SharedPreferences]
 * (Robolectric's shadow) plus a real legacy DataStore, which exercises
 * everything except the Keystore call itself: the copy-if-absent
 * migration, the marker, the legacy clear, and the StateFlow-backed
 * getters/setters.
 *
 * What this does NOT prove (verify on a real device): that
 * `createEncryptedPreferences` succeeds on the target device, and that a
 * pre-migration install actually migrates its on-disk token.
 *
 * `@Config(sdk = [35])` pins the emulated SDK: the app targets 36, and 35 is
 * the highest SDK this Robolectric version is guaranteed to support.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class TokenManagerTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun newLegacyStore(): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            scope = CoroutineScope(Dispatchers.IO),
            produceFile = { File(context.cacheDir, "test-legacy-${UUID.randomUUID()}.preferences_pb") }
        )

    private fun newPrefs(): SharedPreferences =
        context.getSharedPreferences("test-encrypted-${UUID.randomUUID()}", Context.MODE_PRIVATE)

    private suspend fun seedLegacy(
        store: DataStore<Preferences>,
        token: String,
        userId: String = "user_1"
    ) {
        store.edit { prefs ->
            prefs[stringPreferencesKey("pocketbase_token")] = token
            prefs[stringPreferencesKey("pocketbase_user_id")] = userId
            prefs[stringPreferencesKey("pocketbase_user_role")] = "STUDENT"
            prefs[stringPreferencesKey("pocketbase_user_name")] = "Akhil"
            prefs[stringPreferencesKey("pocketbase_username")] = "akhil@example.com"
            prefs[stringPreferencesKey("pocketbase_institute_id")] = "inst_456"
            prefs[booleanPreferencesKey("onboarding_completed")] = true
        }
    }

    @Test
    fun `migration copies legacy values and clears the legacy store`() = runTest {
        val legacy = newLegacyStore()
        seedLegacy(legacy, token = "old-token")
        val manager = TokenManager(context, prefs = newPrefs(), legacyStore = legacy)
        manager.awaitMigration()

        assertEquals("old-token", manager.getTokenSync())
        assertEquals("user_1", manager.getUserIdSync())
        assertEquals("STUDENT", manager.getUserRoleSync())
        assertEquals("Akhil", manager.getUserName().first())
        assertEquals("akhil@example.com", manager.getUsername().first())
        assertEquals("inst_456", manager.getInstituteId().first())
        assertTrue(manager.isOnboardingCompletedSync())
        // The plaintext legacy file must not keep a copy of the token.
        assertTrue(legacy.data.first().asMap().isEmpty())
    }

    @Test
    fun `migration does not overwrite values already in encrypted prefs`() = runTest {
        val legacy = newLegacyStore()
        seedLegacy(legacy, token = "old-token")
        val prefs = newPrefs()
        prefs.edit().putString("pocketbase_token", "new-token").commit()
        val manager = TokenManager(context, prefs = prefs, legacyStore = legacy)
        manager.awaitMigration()

        assertEquals("new-token", manager.getTokenSync())
    }

    @Test
    fun `migration runs once - a later legacy value is not copied`() = runTest {
        val prefs = newPrefs()
        val firstLegacy = newLegacyStore()
        val first = TokenManager(context, prefs = prefs, legacyStore = firstLegacy)
        first.awaitMigration()

        // A token appears in a legacy store AFTER migration already ran.
        val secondLegacy = newLegacyStore()
        seedLegacy(secondLegacy, token = "late-token")
        val second = TokenManager(context, prefs = prefs, legacyStore = secondLegacy)
        second.awaitMigration()

        assertNull(second.getTokenSync())
    }

    @Test
    fun `fresh install with empty stores works`() = runTest {
        val manager = TokenManager(context, prefs = newPrefs(), legacyStore = newLegacyStore())
        manager.awaitMigration()

        assertNull(manager.getTokenSync())
        assertNull(manager.getUserIdSync())
        assertFalse(manager.isOnboardingCompletedSync())
        assertTrue(manager.getNotificationsEnabledSync())
    }

    @Test
    fun `saveSession persists and flows emit the new values`() = runTest {
        val manager = TokenManager(context, prefs = newPrefs(), legacyStore = newLegacyStore())
        manager.awaitMigration()

        manager.saveSession(
            token = "tok-123",
            userId = "user_9",
            role = "TEACHER",
            name = "Meera",
            username = "meera@example.com",
            instituteId = "inst_1"
        )

        assertEquals("tok-123", manager.getTokenSync())
        assertEquals("tok-123", manager.getToken().first())
        assertEquals("user_9", manager.getUserIdSync())
        assertEquals("TEACHER", manager.getUserRoleSync())
        assertEquals("Meera", manager.getUserName().first())
        assertEquals("inst_1", manager.getInstituteId().first())
    }

    @Test
    fun `clearSession removes session keys but keeps flags`() = runTest {
        val manager = TokenManager(context, prefs = newPrefs(), legacyStore = newLegacyStore())
        manager.awaitMigration()
        manager.saveSession(
            token = "tok-123",
            userId = "user_9",
            role = "TEACHER",
            name = "Meera",
            username = "meera@example.com"
        )
        manager.setOnboardingCompleted(true)
        manager.setNotificationsEnabled(false)

        manager.clearSession()

        assertNull(manager.getTokenSync())
        assertNull(manager.getUserIdSync())
        assertNull(manager.getUserRoleSync())
        assertTrue(manager.isOnboardingCompletedSync())
        assertFalse(manager.getNotificationsEnabledSync())
    }

    @Test
    fun `flags round-trip through flows`() = runTest {
        val manager = TokenManager(context, prefs = newPrefs(), legacyStore = newLegacyStore())
        manager.awaitMigration()

        assertFalse(manager.isOnboardingCompleted().first())
        assertTrue(manager.getNotificationsEnabled().first())

        manager.setOnboardingCompleted(true)
        manager.setNotificationsEnabled(false)

        assertTrue(manager.isOnboardingCompleted().first())
        assertFalse(manager.getNotificationsEnabled().first())
    }
}
