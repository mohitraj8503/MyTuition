package com.example.mytuition.feature.auth

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.example.mytuition.core.data.local.TokenManager
import com.example.mytuition.core.data.network.*
import com.example.mytuition.core.domain.model.UserRole
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Response
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.UUID

/**
 * Tests for [PocketBaseAuthSessionRepository] with a fake [PocketBaseApi]:
 * no server and no network. The repository's real collaborators are used
 * where they are cheap and deterministic — a real [TokenManager] backed by
 * an in-memory SharedPreferences plus a legacy DataStore as its migration
 * source, and a real [SessionStore] under Robolectric — so persistence
 * behaviour (session saved on sign-in, cleared on logout, revocation
 * marker on logout-everywhere) is genuinely exercised. The encrypted-prefs
 * creation itself (Android Keystore) is NOT exercised here — see
 * [TokenManagerTest] for what the migration path does and does not cover.
 *
 * NOT tested here, honestly: anything that needs a live PocketBase server
 * (real OTP delivery, real password-reset emails), the SMS Retriever client
 * (Play Services), and the system biometric prompt (hardware).
 *
 * `@Config(sdk = [35])` pins the emulated SDK: the app targets 36, and 35 is
 * the highest SDK this Robolectric version is guaranteed to support.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PocketBaseAuthSessionRepositoryTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    // ---- fake API ----

    private class FakePocketBaseApi : PocketBaseApi {
        var loginResult: Response<PbAuthResponse> = error(401, "Invalid credentials")
        var loginError: Throwable? = null
        var createUserResult: Response<PbUserRecord> =
            Response.success(PbUserRecord(id = "user_1", email = "akhil@example.com", name = "Akhil"))
        var refreshResult: Response<PbAuthResponse> = error(401, "Invalid credentials")
        var requestOtpResult: Response<Map<String, String>> =
            Response.success(mapOf("otpId" to "otp_123"))
        var authWithOtpResult: Response<PbAuthResponse> = error(401, "Invalid code")
        var requestPasswordResetResult: Response<ResponseBody> =
            Response.success("".toResponseBody())
        var confirmPasswordResetResult: Response<ResponseBody> =
            Response.success("".toResponseBody())

        var loginCalls = 0
        var createUserCalls = 0
        var refreshCalls = 0
        var requestOtpCalls = 0
        var authWithOtpCalls = 0
        var requestPasswordResetCalls = 0
        var confirmPasswordResetCalls = 0
        var lastCreateBody: Map<String, Any?>? = null
        var lastLoginBody: Map<String, String>? = null
        var lastOtpBody: Map<String, String>? = null
        var lastAuthWithOtpBody: Map<String, String>? = null

        override suspend fun loginWithPassword(body: Map<String, String>): Response<PbAuthResponse> {
            loginCalls++
            lastLoginBody = body
            loginError?.let { throw it }
            return loginResult
        }

        override suspend fun createUser(body: Map<String, Any?>): Response<PbUserRecord> {
            createUserCalls++
            lastCreateBody = body
            return createUserResult
        }

        override suspend fun refreshAuth(): Response<PbAuthResponse> {
            refreshCalls++
            return refreshResult
        }

        override suspend fun requestOtp(body: Map<String, String>): Response<Map<String, String>> {
            requestOtpCalls++
            lastOtpBody = body
            return requestOtpResult
        }

        override suspend fun authWithOtp(body: Map<String, String>): Response<PbAuthResponse> {
            authWithOtpCalls++
            lastAuthWithOtpBody = body
            return authWithOtpResult
        }

        override suspend fun requestPasswordReset(body: Map<String, String>): Response<ResponseBody> {
            requestPasswordResetCalls++
            return requestPasswordResetResult
        }

        override suspend fun confirmPasswordReset(body: Map<String, String>): Response<ResponseBody> {
            confirmPasswordResetCalls++
            return confirmPasswordResetResult
        }

        // Everything below is not used by the auth-session repository.
        override suspend fun requestVerification(body: Map<String, String>) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun getUserRecord(id: String) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun updateUserRecord(id: String, body: Map<String, Any?>) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun registerStudent(body: PbRegisterStudentRequest) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun getStudentCredentials(studentId: String) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun resetPassword(studentId: String, body: PbResetPasswordRequest) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun markAttendance(body: PbMarkAttendanceRequest) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun createHomework(body: PbCreateHomeworkRequest) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun markFeePaid(body: PbMarkFeePaidRequest) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun markFeePending(body: PbMarkFeePendingRequest) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun getHomeworkList(filter: String?, expand: String?, sort: String?) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun getHomeworkDetail(id: String, expand: String?) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun getHomeworkSubmissions(filter: String?, expand: String?, sort: String?) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun updateHomeworkSubmission(id: String, body: Map<String, Any?>) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun getBatches(filter: String?, expand: String?, sort: String?) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun getSubjects(filter: String?, sort: String?) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun getFees(filter: String?, expand: String?, sort: String?) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun getUsers(filter: String?, sort: String?) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun getAnnouncements(filter: String?, sort: String?) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun createBatch(body: PbCreateBatchRequest) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun createAnnouncement(body: Map<String, Any?>) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun updateClassSession(id: String, body: Map<String, Any?>) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun getResources(filter: String?, sort: String?, perPage: Int) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun getAttendance(filter: String?, sort: String?, perPage: Int) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun createHomeworkSubmission(body: Map<String, Any?>) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun getUser(id: String, expand: String?) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun updateUser(id: String, body: Map<String, Any?>) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun getClassSession(id: String, expand: String?) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun getClassSessions(filter: String?, expand: String?, sort: String?, perPage: Int) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun getStudentHomeData(date: String) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun getTeacherHomeData(date: String) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun getTeacherEarnings(month: String, year: String) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun checkShortname(name: String) =
            throw UnsupportedOperationException("unused in this test")

        override suspend fun remindPendingHomework(body: PbRemindPendingHomeworkRequest) =
            throw UnsupportedOperationException("unused in this test")
    }

    // ---- helpers ----

    private fun <T> error(code: Int, message: String): Response<T> =
        Response.error(code, """{"message":"$message"}""".toResponseBody("application/json".toMediaType()))

    /** Minimal unsigned JWT whose payload carries only an `exp` claim. */
    private fun fakeJwt(expSeconds: Long): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val header = encoder.encodeToString("""{"alg":"none"}""".toByteArray())
        val payload = encoder.encodeToString("""{"exp":$expSeconds}""".toByteArray())
        return "$header.$payload.signature"
    }

    private fun authResponse(role: String?, expSeconds: Long, id: String = "user_1"): PbAuthResponse {
        val record = PbUserRecord(
            id = id,
            email = "akhil@example.com",
            username = "akhil@example.com",
            name = "Akhil",
            role = role
        )
        return PbAuthResponse(token = fakeJwt(expSeconds), record = record)
    }

    private fun validSignupRequest() = SignupRequest(
        name = "Akhil Gulia",
        email = "akhil@example.com",
        password = "Abcdef1!",
        passwordConfirm = "Abcdef1!",
        phone = "9876543210",
        role = "STUDENT"
    )

    private class Harness(val api: FakePocketBaseApi, val repo: PocketBaseAuthSessionRepository, val sessionStore: SessionStore)

    /**
     * Fresh repository per test: a new TokenManager file each time, and the
     * shared SessionStore cleared, so tests cannot see each other's sessions.
     * The TokenManager is backed by a fresh in-memory SharedPreferences (no
     * Keystore on the JVM) with the legacy DataStore as its migration
     * source; migration is awaited so every test starts deterministic.
     */
    private suspend fun newHarness(): Harness {
        val tokenDataStore = PreferenceDataStoreFactory.create(
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO),
            produceFile = { File(context.cacheDir, "test-token-${UUID.randomUUID()}.preferences_pb") }
        )
        val tokenManager = TokenManager(
            context,
            prefs = context.getSharedPreferences("test-token-${UUID.randomUUID()}", Context.MODE_PRIVATE),
            legacyStore = tokenDataStore
        )
        tokenManager.awaitMigration()
        val sessionStore = SessionStore(context)
        tokenManager.clearSession()
        sessionStore.clear()
        sessionStore.clearKnownSessions()
        sessionStore.clearRevokedAt()
        val api = FakePocketBaseApi()
        return Harness(api, PocketBaseAuthSessionRepository(api, tokenManager, sessionStore), sessionStore)
    }

    // ---- signUp: client-side validation (no network call) ----

    @Test
    fun `signUp - blank name fails without a network call`() = runTest {
        val h = newHarness()
        val result = h.repo.signUp(validSignupRequest().copy(name = " "))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("full name"))
        assertEquals(0, h.api.createUserCalls)
    }

    @Test
    fun `signUp - invalid email fails without a network call`() = runTest {
        val h = newHarness()
        val result = h.repo.signUp(validSignupRequest().copy(email = "not-an-email"))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("valid email"))
        assertEquals(0, h.api.createUserCalls)
    }

    @Test
    fun `signUp - weak password fails without a network call`() = runTest {
        val h = newHarness()
        val result = h.repo.signUp(validSignupRequest().copy(password = "abc", passwordConfirm = "abc"))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("at least 8 characters"))
        assertEquals(0, h.api.createUserCalls)
    }

    @Test
    fun `signUp - mismatched passwords fail without a network call`() = runTest {
        val h = newHarness()
        val result = h.repo.signUp(validSignupRequest().copy(passwordConfirm = "Abcdef2!"))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("do not match"))
        assertEquals(0, h.api.createUserCalls)
    }

    @Test
    fun `signUp - invalid phone fails without a network call`() = runTest {
        val h = newHarness()
        val result = h.repo.signUp(validSignupRequest().copy(phone = "12345"))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("mobile number"))
        assertEquals(0, h.api.createUserCalls)
    }

    // ---- signUp: server interaction ----

    @Test
    fun `signUp - success creates the user, signs in, and sends only the four known-safe fields`() = runTest {
        val h = newHarness()
        val expSeconds = System.currentTimeMillis() / 1000 + 14 * 24 * 3600
        h.api.loginResult = Response.success(authResponse("STUDENT", expSeconds))
        val result = h.repo.signUp(validSignupRequest())
        assertTrue(result.isSuccess)
        val session = result.getOrNull()!!
        assertEquals("user_1", session.uid)
        assertEquals("Akhil", session.name)
        assertEquals("akhil@example.com", session.email)
        assertEquals(UserRole.STUDENT, session.role)
        assertEquals(expSeconds * 1000L, session.tokenExpiresAtMillis)
        assertFalse(session.isDemo)
        // Role and phone are collected by the UI but NOT sent to PocketBase.
        assertEquals(setOf("email", "password", "passwordConfirm", "name"), h.api.lastCreateBody!!.keys)
        assertEquals("akhil@example.com", h.api.lastLoginBody!!["identity"])
        // The session is persisted: getCurrentSession sees it.
        assertEquals("user_1", h.repo.getCurrentSession()!!.uid)
        // This device is recorded as a known session.
        assertEquals(1, h.repo.getKnownSessions().size)
        assertTrue(h.repo.getKnownSessions().single().isCurrent)
    }

    @Test
    fun `signUp - duplicate email surfaces the friendly already-exists message`() = runTest {
        val h = newHarness()
        h.api.createUserResult = error(400, "Failed to create record: email already exists")
        val result = h.repo.signUp(validSignupRequest())
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("already exists"))
        assertEquals(0, h.api.loginCalls)
    }

    @Test
    fun `signUp - account created but sign-in failed says so explicitly`() = runTest {
        val h = newHarness()
        h.api.loginResult = error(401, "Invalid credentials")
        val result = h.repo.signUp(validSignupRequest())
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("Account created, but sign-in failed"))
    }

    // ---- signIn ----

    @Test
    fun `signIn - wrong credentials map 401 to the friendly message`() = runTest {
        val h = newHarness()
        val result = h.repo.signIn("akhil@example.com", "wrong-password")
        assertTrue(result.isFailure)
        assertEquals("Invalid email or password. Please try again.", result.exceptionOrNull()!!.message)
        assertNull(h.repo.getCurrentSession())
    }

    @Test
    fun `signIn - blank identity fails without a network call`() = runTest {
        val h = newHarness()
        val result = h.repo.signIn("   ", "Abcdef1!")
        assertTrue(result.isFailure)
        assertEquals(0, h.api.loginCalls)
    }

    @Test
    fun `signIn - network failure without a message becomes the no-internet message`() = runTest {
        val h = newHarness()
        h.api.loginError = IOException()
        val result = h.repo.signIn("akhil@example.com", "Abcdef1!")
        assertTrue(result.isFailure)
        assertEquals("No internet connection. Please check your network and try again.", result.exceptionOrNull()!!.message)
    }

    @Test
    fun `signIn - TEACHER role maps to TEACHER`() = runTest {
        val h = newHarness()
        h.api.loginResult = Response.success(authResponse("TEACHER", System.currentTimeMillis() / 1000 + 3600))
        val session = h.repo.signIn("akhil@example.com", "Abcdef1!").getOrNull()!!
        assertEquals(UserRole.TEACHER, session.role)
    }

    @Test
    fun `signIn - unknown and missing roles default to STUDENT`() = runTest {
        val h = newHarness()
        h.api.loginResult = Response.success(authResponse("SUPERUSER", System.currentTimeMillis() / 1000 + 3600))
        assertEquals(UserRole.STUDENT, h.repo.signIn("akhil@example.com", "Abcdef1!").getOrNull()!!.role)
        h.api.loginResult = Response.success(authResponse(null, System.currentTimeMillis() / 1000 + 3600))
        assertEquals(UserRole.STUDENT, h.repo.signIn("akhil@example.com", "Abcdef1!").getOrNull()!!.role)
    }

    // ---- OTP ----

    @Test
    fun `requestOtp - success returns the otpId and email`() = runTest {
        val h = newHarness()
        val result = h.repo.requestOtp("akhil@example.com")
        assertTrue(result.isSuccess)
        assertEquals("otp_123", result.getOrNull()!!.otpId)
        assertEquals("akhil@example.com", result.getOrNull()!!.email)
        assertEquals("akhil@example.com", h.api.lastOtpBody!!["email"])
    }

    @Test
    fun `requestOtp - accepts the snake_case otp_id key too`() = runTest {
        val h = newHarness()
        h.api.requestOtpResult = Response.success(mapOf("otp_id" to "otp_999"))
        assertEquals("otp_999", h.repo.requestOtp("akhil@example.com").getOrNull()!!.otpId)
    }

    @Test
    fun `requestOtp - missing otpId in the response fails clearly`() = runTest {
        val h = newHarness()
        h.api.requestOtpResult = Response.success(emptyMap())
        val result = h.repo.requestOtp("akhil@example.com")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("did not return an OTP id"))
    }

    @Test
    fun `requestOtp - invalid email fails without a network call`() = runTest {
        val h = newHarness()
        val result = h.repo.requestOtp("not-an-email")
        assertTrue(result.isFailure)
        assertEquals(0, h.api.requestOtpCalls)
    }

    @Test
    fun `resendOtp - requests a fresh OTP for the same email`() = runTest {
        val h = newHarness()
        val result = h.repo.resendOtp("akhil@example.com")
        assertTrue(result.isSuccess)
        assertEquals("otp_123", result.getOrNull()!!.otpId)
        assertEquals(1, h.api.requestOtpCalls)
    }

    @Test
    fun `verifyOtp - blank otpId fails without a network call`() = runTest {
        val h = newHarness()
        val result = h.repo.verifyOtp("  ", "123456")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("OTP session expired"))
        assertEquals(0, h.api.authWithOtpCalls)
    }

    @Test
    fun `verifyOtp - short code fails without a network call`() = runTest {
        val h = newHarness()
        val result = h.repo.verifyOtp("otp_123", "123")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("6-digit code"))
        assertEquals(0, h.api.authWithOtpCalls)
    }

    @Test
    fun `verifyOtp - success returns a session and sends otpId plus code`() = runTest {
        val h = newHarness()
        h.api.authWithOtpResult = Response.success(authResponse("PARENT", System.currentTimeMillis() / 1000 + 3600))
        val session = h.repo.verifyOtp("otp_123", "482913").getOrNull()!!
        assertEquals(UserRole.PARENT, session.role)
        assertEquals("otp_123", h.api.lastAuthWithOtpBody!!["otpId"])
        assertEquals("482913", h.api.lastAuthWithOtpBody!!["code"])
    }

    // ---- password reset ----

    @Test
    fun `requestPasswordReset - success returns Unit`() = runTest {
        val h = newHarness()
        assertTrue(h.repo.requestPasswordReset("akhil@example.com").isSuccess)
        assertEquals(1, h.api.requestPasswordResetCalls)
    }

    @Test
    fun `requestPasswordReset - server message is surfaced on failure`() = runTest {
        val h = newHarness()
        h.api.requestPasswordResetResult = error(400, "Rate limited, try later")
        val result = h.repo.requestPasswordReset("akhil@example.com")
        assertTrue(result.isFailure)
        assertEquals("Rate limited, try later", result.exceptionOrNull()!!.message)
    }

    @Test
    fun `confirmPasswordReset - blank token fails without a network call`() = runTest {
        val h = newHarness()
        val result = h.repo.confirmPasswordReset("", "Abcdef1!", "Abcdef1!")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("invalid or expired"))
        assertEquals(0, h.api.confirmPasswordResetCalls)
    }

    @Test
    fun `confirmPasswordReset - mismatched passwords fail without a network call`() = runTest {
        val h = newHarness()
        val result = h.repo.confirmPasswordReset("tok", "Abcdef1!", "Abcdef2!")
        assertTrue(result.isFailure)
        assertEquals(0, h.api.confirmPasswordResetCalls)
    }

    @Test
    fun `confirmPasswordReset - success returns Unit`() = runTest {
        val h = newHarness()
        assertTrue(h.repo.confirmPasswordReset("tok", "Abcdef1!", "Abcdef1!").isSuccess)
        assertEquals(1, h.api.confirmPasswordResetCalls)
    }

    // ---- refresh / ensureFreshSession ----

    @Test
    fun `refreshSession - success persists the new token and expiry`() = runTest {
        val h = newHarness()
        val newExp = System.currentTimeMillis() / 1000 + 14 * 24 * 3600
        h.api.refreshResult = Response.success(authResponse("STUDENT", newExp))
        val session = h.repo.refreshSession().getOrNull()!!
        assertEquals(newExp * 1000L, session.tokenExpiresAtMillis)
        assertEquals(session.token, h.repo.getCurrentSession()!!.token)
    }

    @Test
    fun `refreshSession - 401 fails with the friendly message`() = runTest {
        val h = newHarness()
        val result = h.repo.refreshSession()
        assertTrue(result.isFailure)
        assertEquals("Invalid email or password. Please try again.", result.exceptionOrNull()!!.message)
    }

    @Test
    fun `ensureFreshSession - no session fails`() = runTest {
        val h = newHarness()
        val result = h.repo.ensureFreshSession()
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("No active session"))
    }

    @Test
    fun `ensureFreshSession - fresh session is returned without a refresh call`() = runTest {
        val h = newHarness()
        h.api.loginResult = Response.success(authResponse("STUDENT", System.currentTimeMillis() / 1000 + 3600))
        val signedIn = h.repo.signIn("akhil@example.com", "Abcdef1!").getOrNull()!!
        val ensured = h.repo.ensureFreshSession().getOrNull()!!
        assertEquals(signedIn.token, ensured.token)
        assertEquals(0, h.api.refreshCalls)
    }

    @Test
    fun `ensureFreshSession - session expiring in 2 minutes triggers a refresh`() = runTest {
        val h = newHarness()
        h.api.loginResult = Response.success(authResponse("STUDENT", System.currentTimeMillis() / 1000 + 120))
        h.repo.signIn("akhil@example.com", "Abcdef1!")
        val newExp = System.currentTimeMillis() / 1000 + 14 * 24 * 3600
        h.api.refreshResult = Response.success(authResponse("STUDENT", newExp))
        val ensured = h.repo.ensureFreshSession().getOrNull()!!
        assertEquals(1, h.api.refreshCalls)
        assertEquals(newExp * 1000L, ensured.tokenExpiresAtMillis)
    }

    // ---- logout ----

    @Test
    fun `logout - clears the persisted session`() = runTest {
        val h = newHarness()
        h.api.loginResult = Response.success(authResponse("STUDENT", System.currentTimeMillis() / 1000 + 3600))
        h.repo.signIn("akhil@example.com", "Abcdef1!")
        assertNotNull(h.repo.getCurrentSession())
        h.repo.logout()
        assertNull(h.repo.getCurrentSession())
        assertTrue(h.repo.getKnownSessions().isEmpty())
    }

    @Test
    fun `logoutEverywhere - clears the session and records a revocation marker`() = runTest {
        val h = newHarness()
        h.api.loginResult = Response.success(authResponse("STUDENT", System.currentTimeMillis() / 1000 + 3600))
        h.repo.signIn("akhil@example.com", "Abcdef1!")
        val before = System.currentTimeMillis()
        h.repo.logoutEverywhere()
        val after = System.currentTimeMillis()
        assertNull(h.repo.getCurrentSession())
        val revokedAt = h.sessionStore.getRevokedAt()
        assertNotNull(revokedAt)
        assertTrue(revokedAt!! in before..after)
    }

    @Test
    fun `biometric flag - round-trips through the repository`() = runTest {
        val h = newHarness()
        assertFalse(h.repo.isBiometricEnabled())
        h.repo.setBiometricEnabled(true)
        assertTrue(h.repo.isBiometricEnabled())
    }
}
