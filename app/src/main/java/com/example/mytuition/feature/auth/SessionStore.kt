package com.example.mytuition.feature.auth

import android.content.Context
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import java.util.UUID

// Own DataStore file, separate from the app's "mytuition_prefs" used by
// TokenManager. Keeping auth-session state in its own file means clearing it
// (logout) can never wipe unrelated app preferences, and vice versa.
private val Context.authSessionDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "auth_session_prefs"
)

/**
 * Local persistence for auth-session metadata: token expiry, biometric
 * opt-in, the stable device id, locally remembered devices, and the
 * logout-everywhere revocation marker.
 *
 * The raw JWT itself lives in [com.example.mytuition.core.data.local.TokenManager];
 * this store deliberately does NOT duplicate it — one copy of the token means
 * one place to clear on logout. [saveSession] therefore takes the token only
 * to derive an expiry fallback from its `exp` claim when the caller passes
 * no usable expiry.
 *
 * Known sessions are stored as one plain-text string, one session per line
 * (`deviceId|label|lastActiveMillis|isCurrent`), so no JSON dependency is
 * needed. The `|` separator is safe because device ids are UUIDs and labels
 * are sanitised on write (any `|`/`\n` in a label is replaced with a space).
 */
class SessionStore(context: Context) {

    private val dataStore: DataStore<Preferences> =
        context.applicationContext.authSessionDataStore

    companion object {
        private val EXPIRY_MILLIS_KEY = longPreferencesKey("token_expiry_millis")
        private val ISSUED_AT_MILLIS_KEY = longPreferencesKey("token_issued_at_millis")
        private val LAST_REFRESH_MILLIS_KEY = longPreferencesKey("last_refresh_millis")
        private val BIOMETRIC_ENABLED_KEY = booleanPreferencesKey("biometric_enabled")
        private val DEVICE_ID_KEY = stringPreferencesKey("device_id")
        private val KNOWN_SESSIONS_KEY = stringPreferencesKey("known_sessions")
        private val REVOKED_AT_MILLIS_KEY = longPreferencesKey("revoked_at_millis")
        private val OTP_FAILED_ATTEMPTS_KEY = intPreferencesKey("otp_failed_attempts")
        private val OTP_LOCKOUT_UNTIL_MILLIS_KEY = longPreferencesKey("otp_lockout_until_millis")

        /** PocketBase's default auth-token lifetime (14 days) as a fallback. */
        const val DEFAULT_TOKEN_TTL_MILLIS: Long = 14L * 24 * 60 * 60 * 1000

        /**
         * Decodes the `exp` (seconds since epoch) claim from a JWT and
         * returns it as epoch millis, or null when the token is not a
         * parseable JWT / has no `exp` claim.
         *
         * Never throws: a malformed token is a data problem, not a crash.
         * Uses URL-safe Base64 without padding, which is how JWTs encode
         * their segments.
         */
        fun extractExpiryMillis(jwt: String): Long? {
            return try {
                val parts = jwt.split(".")
                if (parts.size < 2) return null
                val payloadBytes = Base64.decode(parts[1], Base64.URL_SAFE)
                val payload = JSONObject(String(payloadBytes, Charsets.UTF_8))
                if (!payload.has("exp")) return null
                payload.getLong("exp") * 1000L
            } catch (_: Exception) {
                null
            }
        }
    }

    /**
     * Records a freshly issued/refreshed token's expiry.
     * When [expiresAtMillis] is not usable (<= 0), falls back to decoding
     * `exp` from [token], then to now + [DEFAULT_TOKEN_TTL_MILLIS].
     * Also stamps issued-at and last-refresh to now.
     */
    suspend fun saveSession(token: String, expiresAtMillis: Long) {
        val now = System.currentTimeMillis()
        val expiry = when {
            expiresAtMillis > 0L -> expiresAtMillis
            extractExpiryMillis(token) != null -> extractExpiryMillis(token)!!
            else -> now + DEFAULT_TOKEN_TTL_MILLIS
        }
        dataStore.edit { prefs ->
            prefs[EXPIRY_MILLIS_KEY] = expiry
            prefs[ISSUED_AT_MILLIS_KEY] = now
            prefs[LAST_REFRESH_MILLIS_KEY] = now
        }
    }

    /** Epoch millis at which the current token expires, or null if unknown. */
    suspend fun getExpiryMillis(): Long? =
        dataStore.data.map { it[EXPIRY_MILLIS_KEY] }.first()

    /** Epoch millis the current token was issued at, or null if unknown. */
    suspend fun getIssuedAtMillis(): Long? =
        dataStore.data.map { it[ISSUED_AT_MILLIS_KEY] }.first()

    /** Epoch millis of the last successful refresh, or null if never refreshed. */
    suspend fun getLastRefreshMillis(): Long? =
        dataStore.data.map { it[LAST_REFRESH_MILLIS_KEY] }.first()

    /** Stamps last-refresh to now (used after a successful `auth-refresh`). */
    suspend fun setLastRefreshMillis(millis: Long = System.currentTimeMillis()) {
        dataStore.edit { prefs -> prefs[LAST_REFRESH_MILLIS_KEY] = millis }
    }

    /** Persists the biometric-unlock opt-in for this device. */
    suspend fun setBiometricEnabled(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[BIOMETRIC_ENABLED_KEY] = enabled }
    }

    /** Returns the biometric-unlock opt-in; false when never set. */
    suspend fun getBiometricEnabled(): Boolean =
        dataStore.data.map { it[BIOMETRIC_ENABLED_KEY] ?: false }.first()

    /**
     * Returns the stable device id, generating and storing a UUID on first
     * call. This id is what identifies "this device" in [KnownSession] and
     * in the revocation marker — it is a random UUID, not a hardware id,
     * so it carries no device fingerprinting risk and survives app reinstalls
     * only until DataStore is cleared (which is the desired behaviour).
     */
    suspend fun getOrCreateDeviceId(): String {
        val existing = dataStore.data.map { it[DEVICE_ID_KEY] }.first()
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString()
        dataStore.edit { prefs -> prefs[DEVICE_ID_KEY] = created }
        return created
    }

    /** Adds or updates one remembered device (matched by [KnownSession.deviceId]). */
    suspend fun addKnownSession(session: KnownSession) {
        val updated = getKnownSessions()
            .filterNot { it.deviceId == session.deviceId } + session
        saveKnownSessions(updated)
    }

    /** Alias for [addKnownSession]; kept for callers that read it as "save". */
    suspend fun saveKnownSession(session: KnownSession) = addKnownSession(session)

    /** Persists the whole remembered-device list, replacing the stored one. */
    suspend fun saveKnownSessions(sessions: List<KnownSession>) {
        val encoded = sessions.joinToString("\n") { session ->
            val safeLabel = session.deviceLabel
                .replace("|", " ").replace("\n", " ").replace("\r", " ").trim()
            listOf(
                session.deviceId,
                safeLabel.ifBlank { "This device" },
                session.lastActiveMillis.toString(),
                session.isCurrent.toString()
            ).joinToString("|")
        }
        dataStore.edit { prefs -> prefs[KNOWN_SESSIONS_KEY] = encoded }
    }

    /** All remembered devices, most recently active first; empty when none. */
    suspend fun getKnownSessions(): List<KnownSession> {
        val raw = dataStore.data.map { it[KNOWN_SESSIONS_KEY] }.first()
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lines()
            .mapNotNull { line ->
                val parts = line.split("|")
                if (parts.size != 4) return@mapNotNull null
                val lastActive = parts[2].toLongOrNull() ?: return@mapNotNull null
                KnownSession(
                    deviceId = parts[0],
                    deviceLabel = parts[1],
                    lastActiveMillis = lastActive,
                    isCurrent = parts[3].toBooleanStrictOrNull() ?: false
                )
            }
            .sortedByDescending { it.lastActiveMillis }
    }

    /** Forgets one remembered device. Does not revoke its token server-side. */
    suspend fun revokeSession(deviceId: String) {
        saveKnownSessions(getKnownSessions().filterNot { it.deviceId == deviceId })
    }

    /** Removes every remembered device. */
    suspend fun clearKnownSessions() {
        dataStore.edit { prefs -> prefs.remove(KNOWN_SESSIONS_KEY) }
    }

    /**
     * Records when "logout everywhere" was requested. Local-only marker:
     * on next launch the app can compare it against the token's issued-at
     * and treat tokens issued before it as revoked. PocketBase itself does
     * not honour this — see the repository's logoutEverywhere docs.
     */
    suspend fun setRevokedAt(millis: Long = System.currentTimeMillis()) {
        dataStore.edit { prefs -> prefs[REVOKED_AT_MILLIS_KEY] = millis }
    }

    /** Epoch millis of the last logout-everywhere, or null if never requested. */
    suspend fun getRevokedAt(): Long? =
        dataStore.data.map { it[REVOKED_AT_MILLIS_KEY] }.first()

    /** Clears the revocation marker (used when a fresh sign-in supersedes it). */
    suspend fun clearRevokedAt() {
        dataStore.edit { prefs -> prefs.remove(REVOKED_AT_MILLIS_KEY) }
    }

    /**
     * OTP brute-force protection (driven by [OtpVerificationViewModel]).
     *
     * The counter and the lockout deadline live here so they survive an app
     * restart: killing the app must not reset a lockout. The counter resets
     * on a successful verification or when a fresh OTP is requested; the
     * lockout is cleared when it expires or on success / fresh request.
     * This is client-side rate limiting only — the server must enforce its
     * own limits too (see README §6).
     */
    suspend fun getOtpFailedAttempts(): Int =
        dataStore.data.map { it[OTP_FAILED_ATTEMPTS_KEY] ?: 0 }.first()

    /** Increments the failed-OTP counter and returns the new count. */
    suspend fun recordOtpFailure(): Int {
        val next = getOtpFailedAttempts() + 1
        dataStore.edit { prefs -> prefs[OTP_FAILED_ATTEMPTS_KEY] = next }
        return next
    }

    /** Resets the failed-OTP counter to zero (success or fresh OTP request). */
    suspend fun resetOtpFailures() {
        dataStore.edit { prefs -> prefs[OTP_FAILED_ATTEMPTS_KEY] = 0 }
    }

    /** Epoch millis until which OTP verification is locked out, or null when never locked. */
    suspend fun getOtpLockoutUntilMillis(): Long? =
        dataStore.data.map { it[OTP_LOCKOUT_UNTIL_MILLIS_KEY] }.first()

    /** Records a lockout until [millis] (epoch millis). */
    suspend fun setOtpLockoutUntil(millis: Long) {
        dataStore.edit { prefs -> prefs[OTP_LOCKOUT_UNTIL_MILLIS_KEY] = millis }
    }

    /** Clears the lockout (expired, or reset by a success / fresh OTP request). */
    suspend fun clearOtpLockout() {
        dataStore.edit { prefs -> prefs.remove(OTP_LOCKOUT_UNTIL_MILLIS_KEY) }
    }

    /**
     * Clears all session metadata (expiry, refresh stamps, biometric flag,
     * known devices, revocation marker) — but NOT the device id, which is
     * stable per install and must survive logout so the next sign-in is
     * still recognised as the same device. Call [clearDeviceId] explicitly
     * only when the device identity itself must be forgotten.
     */
    suspend fun clear() {
        dataStore.edit { prefs ->
            prefs.remove(EXPIRY_MILLIS_KEY)
            prefs.remove(ISSUED_AT_MILLIS_KEY)
            prefs.remove(LAST_REFRESH_MILLIS_KEY)
            prefs.remove(BIOMETRIC_ENABLED_KEY)
            prefs.remove(KNOWN_SESSIONS_KEY)
            prefs.remove(REVOKED_AT_MILLIS_KEY)
            prefs.remove(OTP_FAILED_ATTEMPTS_KEY)
            prefs.remove(OTP_LOCKOUT_UNTIL_MILLIS_KEY)
        }
    }

    /** Forgets the stable device id. Rarely needed; see [clear]. */
    suspend fun clearDeviceId() {
        dataStore.edit { prefs -> prefs.remove(DEVICE_ID_KEY) }
    }
}
