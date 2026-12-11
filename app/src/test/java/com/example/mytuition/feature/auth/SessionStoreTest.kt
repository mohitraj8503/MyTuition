package com.example.mytuition.feature.auth

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Base64

/**
 * Tests for [SessionStore].
 *
 * [SessionStore.extractExpiryMillis] is a pure companion function, but it
 * uses `android.util.Base64` and `org.json.JSONObject`, which are Android
 * framework classes — on a plain JVM they are stubs that throw. The
 * DataStore-backed methods need a [Context] too. So the whole class runs
 * under Robolectric (see the note on `@Config` below).
 *
 * `@Config(sdk = [35])` pins the emulated SDK: the app targets 36, and 35 is
 * the highest SDK this Robolectric version is guaranteed to support.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SessionStoreTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() = runTest {
        // DataStore file is shared across tests in this class; reset it so
        // every test starts from a clean store.
        val store = SessionStore(context)
        store.clear()
        store.clearDeviceId()
        store.clearKnownSessions()
        store.clearRevokedAt()
    }

    /** Builds a minimal unsigned JWT whose payload is [payloadJson]. */
    private fun fakeJwt(payloadJson: String): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val header = encoder.encodeToString("""{"alg":"none","typ":"JWT"}""".toByteArray())
        val payload = encoder.encodeToString(payloadJson.toByteArray())
        return "$header.$payload.signature"
    }

    // ---- JWT expiry decoding ----

    @Test
    fun `extractExpiryMillis - returns exp in seconds converted to millis`() {
        val jwt = fakeJwt("""{"exp":1800000000,"sub":"user_1"}""")
        assertEquals(1_800_000_000_000L, SessionStore.extractExpiryMillis(jwt))
    }

    @Test
    fun `extractExpiryMillis - exp of 0 returns 0, not null`() {
        val jwt = fakeJwt("""{"exp":0}""")
        assertEquals(0L, SessionStore.extractExpiryMillis(jwt))
    }

    @Test
    fun `extractExpiryMillis - token without exp returns null`() {
        val jwt = fakeJwt("""{"sub":"user_1","name":"Akhil"}""")
        assertNull(SessionStore.extractExpiryMillis(jwt))
    }

    @Test
    fun `extractExpiryMillis - malformed tokens return null, never throw`() {
        assertNull(SessionStore.extractExpiryMillis(""))
        assertNull(SessionStore.extractExpiryMillis("not-a-jwt"))
        assertNull(SessionStore.extractExpiryMillis("only.two"))
        assertNull(SessionStore.extractExpiryMillis("header.not-base64!!!.sig"))
        // Payload that is valid Base64 but not JSON.
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val notJson = "h." + encoder.encodeToString("hello".toByteArray()) + ".s"
        assertNull(SessionStore.extractExpiryMillis(notJson))
        // exp present but not a number.
        assertNull(SessionStore.extractExpiryMillis(fakeJwt("""{"exp":"soon"}""")))
    }

    // ---- saveSession / expiry round-trip ----

    @Test
    fun `saveSession - explicit expiry is stored and read back`() = runTest {
        val store = SessionStore(context)
        store.saveSession("not-a-jwt", 1_700_000_000_000L)
        assertEquals(1_700_000_000_000L, store.getExpiryMillis())
    }

    @Test
    fun `saveSession - unusable expiry falls back to the JWT exp claim`() = runTest {
        val store = SessionStore(context)
        val jwt = fakeJwt("""{"exp":1800000000}""")
        store.saveSession(jwt, 0L)
        assertEquals(1_800_000_000_000L, store.getExpiryMillis())
    }

    @Test
    fun `saveSession - unusable expiry and undecodable token fall back to now plus 14 days`() = runTest {
        val store = SessionStore(context)
        val before = System.currentTimeMillis()
        store.saveSession("not-a-jwt", -1L)
        val after = System.currentTimeMillis()
        val expiry = store.getExpiryMillis()!!
        val ttl = SessionStore.DEFAULT_TOKEN_TTL_MILLIS
        assertTrue(expiry in before + ttl..after + ttl)
    }

    @Test
    fun `getExpiryMillis - returns null before anything is saved`() = runTest {
        assertNull(SessionStore(context).getExpiryMillis())
    }

    @Test
    fun `saveSession - stamps issued-at and last-refresh to about now`() = runTest {
        val store = SessionStore(context)
        val before = System.currentTimeMillis()
        store.saveSession("not-a-jwt", 1_700_000_000_000L)
        val after = System.currentTimeMillis()
        assertTrue(store.getIssuedAtMillis()!! in before..after)
        assertTrue(store.getLastRefreshMillis()!! in before..after)
    }

    // ---- biometric flag ----

    @Test
    fun `biometric flag - defaults to false and round-trips`() = runTest {
        val store = SessionStore(context)
        assertFalse(store.getBiometricEnabled())
        store.setBiometricEnabled(true)
        assertTrue(store.getBiometricEnabled())
        store.setBiometricEnabled(false)
        assertFalse(store.getBiometricEnabled())
    }

    // ---- device id ----

    @Test
    fun `device id - is stable across calls and non-blank`() = runTest {
        val store = SessionStore(context)
        val first = store.getOrCreateDeviceId()
        val second = store.getOrCreateDeviceId()
        assertTrue(first.isNotBlank())
        assertEquals(first, second)
    }

    // ---- known sessions ----

    @Test
    fun `known sessions - added sessions come back most-recent-first`() = runTest {
        val store = SessionStore(context)
        store.addKnownSession(KnownSession("dev-a", "Pixel 8", 1_000L, false))
        store.addKnownSession(KnownSession("dev-b", "Galaxy S24", 3_000L, true))
        store.addKnownSession(KnownSession("dev-c", "Old phone", 2_000L, false))
        val sessions = store.getKnownSessions()
        assertEquals(listOf("dev-b", "dev-c", "dev-a"), sessions.map { it.deviceId })
        assertTrue(sessions.first().isCurrent)
    }

    @Test
    fun `known sessions - adding the same device updates it instead of duplicating`() = runTest {
        val store = SessionStore(context)
        store.addKnownSession(KnownSession("dev-a", "Pixel 8", 1_000L, false))
        store.addKnownSession(KnownSession("dev-a", "Pixel 8 Pro", 5_000L, true))
        val sessions = store.getKnownSessions()
        assertEquals(1, sessions.size)
        assertEquals("Pixel 8 Pro", sessions[0].deviceLabel)
        assertEquals(5_000L, sessions[0].lastActiveMillis)
    }

    @Test
    fun `known sessions - label separators are sanitised on write`() = runTest {
        val store = SessionStore(context)
        store.addKnownSession(KnownSession("dev-a", "Weird|Label\nHere", 1_000L, false))
        val label = store.getKnownSessions().single().deviceLabel
        assertFalse(label.contains("|"))
        assertFalse(label.contains("\n"))
    }

    @Test
    fun `known sessions - revokeSession forgets only that device`() = runTest {
        val store = SessionStore(context)
        store.addKnownSession(KnownSession("dev-a", "Pixel 8", 1_000L, false))
        store.addKnownSession(KnownSession("dev-b", "Galaxy S24", 2_000L, true))
        store.revokeSession("dev-a")
        assertEquals(listOf("dev-b"), store.getKnownSessions().map { it.deviceId })
    }

    // ---- revocation marker ----

    @Test
    fun `revocation marker - round-trips and clears`() = runTest {
        val store = SessionStore(context)
        assertNull(store.getRevokedAt())
        store.setRevokedAt(1_700_000_000_000L)
        assertEquals(1_700_000_000_000L, store.getRevokedAt())
        store.clearRevokedAt()
        assertNull(store.getRevokedAt())
    }

    // ---- OTP lockout ----

    @Test
    fun `otp failures - recordOtpFailure counts up and resetOtpFailures clears`() = runTest {
        val store = SessionStore(context)
        assertEquals(0, store.getOtpFailedAttempts())
        assertEquals(1, store.recordOtpFailure())
        assertEquals(2, store.recordOtpFailure())
        assertEquals(2, store.getOtpFailedAttempts())
        store.resetOtpFailures()
        assertEquals(0, store.getOtpFailedAttempts())
    }

    @Test
    fun `otp lockout - persists and clears`() = runTest {
        val store = SessionStore(context)
        assertNull(store.getOtpLockoutUntilMillis())
        store.setOtpLockoutUntil(1_700_000_300_000L)
        assertEquals(1_700_000_300_000L, store.getOtpLockoutUntilMillis())
        store.clearOtpLockout()
        assertNull(store.getOtpLockoutUntilMillis())
    }

    @Test
    fun `otp lockout - clear() wipes failures and lockout`() = runTest {
        val store = SessionStore(context)
        store.recordOtpFailure()
        store.setOtpLockoutUntil(1_700_000_300_000L)
        store.clear()
        assertEquals(0, store.getOtpFailedAttempts())
        assertNull(store.getOtpLockoutUntilMillis())
    }

    // ---- clear ----

    @Test
    fun `clear - wipes session metadata but keeps the device id`() = runTest {
        val store = SessionStore(context)
        val deviceId = store.getOrCreateDeviceId()
        store.saveSession("not-a-jwt", 1_700_000_000_000L)
        store.setBiometricEnabled(true)
        store.setRevokedAt(1_700_000_000_000L)
        store.clear()
        assertNull(store.getExpiryMillis())
        assertFalse(store.getBiometricEnabled())
        assertNull(store.getRevokedAt())
        assertEquals(deviceId, store.getOrCreateDeviceId())
    }
}
