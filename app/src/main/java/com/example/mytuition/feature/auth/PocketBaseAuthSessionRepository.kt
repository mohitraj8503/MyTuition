package com.example.mytuition.feature.auth

import android.os.Build
import com.example.mytuition.core.data.local.TokenManager
import com.example.mytuition.core.data.network.PbAuthResponse
import com.example.mytuition.core.data.network.PocketBaseApi
import com.example.mytuition.core.domain.model.UserRole
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import retrofit2.Response

/**
 * [AuthSessionRepository] backed by PocketBase.
 *
 * Session persistence is split in two, by design:
 * - [TokenManager] holds the raw JWT + identity (the existing app-wide store;
 *   [com.example.mytuition.core.data.network.AuthInterceptor] reads it).
 * - [SessionStore] holds session metadata: token expiry, biometric opt-in,
 *   device id, remembered devices, revocation marker.
 * Both are written on every successful auth and both are cleared on logout,
 * so the two stores can never disagree about "signed in or not".
 *
 * HONEST LIMIT — logout everywhere: PocketBase JWTs are stateless bearer
 * tokens. There is no server endpoint that invalidates an issued token, so
 * [logoutEverywhere] clears local state and records a `revokedAt` marker in
 * [SessionStore] (a later launch can refuse tokens issued before it), but a
 * token copied off the device stays valid until its `exp`. True server-side
 * revocation needs a backend change — e.g. a `pb_hooks` hook that keeps a
 * per-user "tokens valid after" timestamp and rejects older tokens, or a
 * short token TTL with refresh. Do not present logout-everywhere to the user
 * as instant remote sign-out until that hook exists.
 *
 * Other limits, all coded defensively rather than assumed:
 * - `POST collections/users/records` returns the created record but NO
 *   token, so [signUp] creates the user and then signs in with the same
 *   credentials to obtain a session.
 * - The create-user body sends only `email`, `password`, `passwordConfirm`
 *   and `name`: the task's verified-safe field set. `SignupRequest.role` /
 *   `phone` are validated by the UI but not sent (see [AuthSessionModels]).
 * - OTP shape: PocketBase `request-otp` returns `{ "otpId": "..." }`.
 *   If the server returns a different shape, [requestOtp] fails with a clear
 *   message instead of crashing on a missing key.
 * - Password-reset endpoints return 204 No Content; Retrofit's raw
 *   `ResponseBody` is used so an empty body is not a parse error.
 * - [refreshSession] goes through [com.example.mytuition.core.data.network.AuthInterceptor],
 *   which clears the local session and emits `SessionEvents.sessionExpired`
 *   on a 401 from any endpoint except `auth-with-password`. A failed refresh
 *   therefore already means "signed out" by the time the failure reaches the
 *   caller — the UI should navigate to login on refresh failure.
 *
 * This class never touches the existing login/demo behaviour: it does not
 * replace [com.example.mytuition.core.data.repository.PocketBaseAuthRepository]
 * and never fabricates a demo session.
 */
class PocketBaseAuthSessionRepository(
    private val api: PocketBaseApi,
    private val tokenManager: TokenManager,
    private val sessionStore: SessionStore,
    /** Optional: when supplied, a successful OTP request starts its resend cooldown. */
    private val otpManager: OtpManager? = null
) : AuthSessionRepository {

    override suspend fun signUp(request: SignupRequest): Result<AuthSessionData> {
        // Fail fast on the client before any network call, with messages the
        // UI can show as-is. The server re-validates everything anyway.
        val name = request.name.trim()
        val email = request.email.trim()
        if (!SignupValidator.isValidName(name)) {
            return Result.failure(Exception("Please enter your full name."))
        }
        if (!SignupValidator.isValidEmail(email)) {
            return Result.failure(Exception("Please enter a valid email address."))
        }
        if (!SignupValidator.isValidPhone(request.phone)) {
            return Result.failure(Exception("Please enter a valid 10-digit mobile number."))
        }
        val passwordCheck = SignupValidator.validatePassword(request.password)
        if (!passwordCheck.isValid) {
            return Result.failure(
                Exception("Password must have ${passwordCheck.unmetRules.joinToString(", ").lowercase()}.")
            )
        }
        if (request.password != request.passwordConfirm) {
            return Result.failure(Exception("Passwords do not match."))
        }
        return runCatching {
            // 1. Create the user. Only the four fields the users collection
            // is known to accept; see the class docs for why role/phone
            // are not sent.
            val createBody: Map<String, Any?> = mapOf(
                "email" to email,
                "password" to request.password,
                "passwordConfirm" to request.passwordConfirm,
                "name" to name
            )
            val created = api.createUser(createBody)
            if (!created.isSuccessful) {
                throw Exception(createUserErrorMessage(created))
            }
            // 2. Create returns no token, so sign in to obtain the session.
            // If this fails the account still exists — say so explicitly
            // instead of reporting a generic sign-up failure.
            val signedIn = signIn(email, request.password).getOrElse { cause ->
                throw Exception(
                    "Account created, but sign-in failed (${cause.message}). " +
                        "Please sign in with your new password."
                )
            }
            signedIn
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { Result.failure(Exception(friendlyMessage(it))) }
        )
    }

    override suspend fun signIn(username: String, password: String): Result<AuthSessionData> {
        val identity = username.trim()
        if (identity.isEmpty() || password.isEmpty()) {
            return Result.failure(Exception("Please enter your email and password."))
        }
        return runCatching {
            val response = api.loginWithPassword(
                mapOf("identity" to identity, "password" to password)
            )
            if (!response.isSuccessful || response.body() == null) {
                throw Exception(authErrorMessage(response))
            }
            persistAuth(response.body()!!)
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { Result.failure(Exception(friendlyMessage(it))) }
        )
    }

    override suspend fun requestOtp(email: String): Result<OtpRequest> {
        val cleanEmail = email.trim()
        if (!SignupValidator.isValidEmail(cleanEmail)) {
            return Result.failure(Exception("Please enter a valid email address."))
        }
        return requestOtpInternal(cleanEmail)
    }

    override suspend fun verifyOtp(otpId: String, code: String): Result<AuthSessionData> {
        if (otpId.isBlank()) {
            return Result.failure(Exception("OTP session expired. Please request a new code."))
        }
        if (!OtpManager.isValidCode(code)) {
            return Result.failure(Exception("Please enter the 6-digit code."))
        }
        return runCatching {
            val response = api.authWithOtp(
                mapOf("otpId" to otpId.trim(), "code" to code.trim())
            )
            if (!response.isSuccessful || response.body() == null) {
                throw Exception(authErrorMessage(response))
            }
            persistAuth(response.body()!!)
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { Result.failure(Exception(friendlyMessage(it))) }
        )
    }

    override suspend fun resendOtp(email: String): Result<OtpRequest> {
        // PocketBase has no separate "resend" endpoint: requesting a new OTP
        // invalidates the previous one server-side, which is the resend.
        val cleanEmail = email.trim()
        if (!SignupValidator.isValidEmail(cleanEmail)) {
            return Result.failure(Exception("Please enter a valid email address."))
        }
        return requestOtpInternal(cleanEmail)
    }

    override suspend fun requestPasswordReset(email: String): Result<Unit> {
        val cleanEmail = email.trim()
        if (!SignupValidator.isValidEmail(cleanEmail)) {
            return Result.failure(Exception("Please enter a valid email address."))
        }
        return runCatching {
            val response = api.requestPasswordReset(mapOf("email" to cleanEmail))
            if (!response.isSuccessful) {
                throw Exception(errorBodyMessage(response, "Could not request a password reset."))
            }
            // 204 (or 200) means the request was accepted. It does NOT prove
            // the email is registered — PocketBase answers identically either
            // way, so the UI must say "if an account exists, check your inbox".
            Unit
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { Result.failure(Exception(friendlyMessage(it))) }
        )
    }

    override suspend fun confirmPasswordReset(
        token: String,
        password: String,
        passwordConfirm: String
    ): Result<Unit> {
        if (token.isBlank()) {
            return Result.failure(Exception("Reset link is invalid or expired. Please request a new one."))
        }
        val passwordCheck = SignupValidator.validatePassword(password)
        if (!passwordCheck.isValid) {
            return Result.failure(
                Exception("Password must have ${passwordCheck.unmetRules.joinToString(", ").lowercase()}.")
            )
        }
        if (password != passwordConfirm) {
            return Result.failure(Exception("Passwords do not match."))
        }
        return runCatching {
            val response = api.confirmPasswordReset(
                mapOf(
                    "token" to token.trim(),
                    "password" to password,
                    "passwordConfirm" to passwordConfirm
                )
            )
            if (!response.isSuccessful) {
                throw Exception(errorBodyMessage(response, "Password reset failed. The link may have expired."))
            }
            Unit
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { Result.failure(Exception(friendlyMessage(it))) }
        )
    }

    override suspend fun refreshSession(): Result<AuthSessionData> {
        return runCatching {
            val response = api.refreshAuth()
            if (!response.isSuccessful || response.body() == null) {
                throw Exception(authErrorMessage(response))
            }
            persistAuth(response.body()!!)
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { Result.failure(Exception(friendlyMessage(it))) }
        )
    }

    override suspend fun getCurrentSession(): AuthSessionData? {
        return try {
            val token = tokenManager.getTokenSync() ?: return null
            val userId = tokenManager.getUserIdSync() ?: return null
            val role = mapRole(tokenManager.getUserRoleSync())
            val name = tokenManager.getUserName().first() ?: ""
            // TokenManager stores the sign-in identity as "username" and no
            // email field; use it as the email only when it looks like one
            // rather than inventing a placeholder address.
            val username = tokenManager.getUsername().first() ?: ""
            val email = if (username.contains("@")) username else ""
            val expiry = sessionStore.getExpiryMillis()
                ?: SessionStore.extractExpiryMillis(token)
                ?: (System.currentTimeMillis() + SessionStore.DEFAULT_TOKEN_TTL_MILLIS)
            AuthSessionData(
                uid = userId,
                name = name,
                email = email,
                role = role,
                token = token,
                tokenExpiresAtMillis = expiry,
                isDemo = token.startsWith("demo_") || token.startsWith("offline_")
            )
        } catch (_: Exception) {
            // A corrupt DataStore read must read as "signed out", never crash.
            null
        }
    }

    override suspend fun logout() {
        // Order matters: clear the token first so no in-flight call can
        // re-read it, then clear the metadata. OneSignal logout is
        // best-effort — a push-registration failure must not block sign-out.
        tokenManager.clearSession()
        sessionStore.clear()
        try {
            com.example.mytuition.core.notifications.OneSignalHelper.logout()
        } catch (_: Exception) {
        }
    }

    override suspend fun logoutEverywhere() {
        tokenManager.clearSession()
        sessionStore.clear()
        // Record AFTER clear(), otherwise clear() would wipe the marker.
        // Also forget remembered devices so the device list cannot be used
        // to imply those sessions are still live.
        sessionStore.clearKnownSessions()
        sessionStore.setRevokedAt(System.currentTimeMillis())
        try {
            com.example.mytuition.core.notifications.OneSignalHelper.logout()
        } catch (_: Exception) {
        }
        // See class docs: already-issued JWTs remain valid until expiry.
        // This marker only lets a later launch distrust pre-revocation tokens.
    }

    override suspend fun isBiometricEnabled(): Boolean {
        return try {
            sessionStore.getBiometricEnabled()
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun setBiometricEnabled(enabled: Boolean) {
        sessionStore.setBiometricEnabled(enabled)
    }

    override suspend fun getKnownSessions(): List<KnownSession> {
        return try {
            sessionStore.getKnownSessions()
        } catch (_: Exception) {
            emptyList()
        }
    }

    override suspend fun revokeKnownSession(deviceId: String) {
        // Local-only: there is no PocketBase endpoint to revoke another
        // device's token. The entry is forgotten here; its token still
        // expires naturally. The UI copy must not promise remote sign-out.
        sessionStore.revokeSession(deviceId)
    }

    override suspend fun ensureFreshSession(): Result<AuthSessionData> {
        val current = getCurrentSession()
            ?: return Result.failure(Exception("No active session. Please sign in again."))
        if (TokenRefresh.isExpiringSoon(current.tokenExpiresAtMillis)) {
            return refreshSession()
        }
        return Result.success(current)
    }

    // ---- internal helpers ----

    /**
     * Shared request-OTP path for [requestOtp] and [resendOtp].
     * On success starts the resend cooldown (when an [OtpManager] was supplied).
     */
    private suspend fun requestOtpInternal(email: String): Result<OtpRequest> {
        return runCatching {
            val response = api.requestOtp(mapOf("email" to email))
            if (!response.isSuccessful || response.body() == null) {
                throw Exception(errorBodyMessage(response, "Could not send the OTP."))
            }
            // PocketBase returns { "otpId": "..." }; accept "otp_id" too,
            // and fail clearly if the server shape differs — never crash
            // on a missing key, and never invent an otpId.
            val otpId = response.body()!!["otpId"] ?: response.body()!!["otp_id"]
            if (otpId.isNullOrBlank()) {
                throw Exception("The server did not return an OTP id. Please try again.")
            }
            otpManager?.startCooldown()
            OtpRequest(otpId = otpId, email = email)
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { Result.failure(Exception(friendlyMessage(it))) }
        )
    }

    /**
     * Persists a successful auth response in both stores and records this
     * device as a known session. Returns the [AuthSessionData] the UI uses.
     */
    private suspend fun persistAuth(auth: PbAuthResponse): AuthSessionData {
        val record = auth.record
        val role = mapRole(record.role)
        val expiry = SessionStore.extractExpiryMillis(auth.token)
            ?: (System.currentTimeMillis() + SessionStore.DEFAULT_TOKEN_TTL_MILLIS)
        tokenManager.saveSession(
            token = auth.token,
            userId = record.id,
            role = record.role ?: "STUDENT",
            name = record.name ?: "Student",
            username = record.email ?: record.username ?: "",
            instituteId = record.institute ?: "inst_456"
        )
        sessionStore.saveSession(auth.token, expiry)
        // A fresh sign-in supersedes any earlier logout-everywhere marker.
        sessionStore.clearRevokedAt()
        val deviceId = sessionStore.getOrCreateDeviceId()
        sessionStore.addKnownSession(
            KnownSession(
                deviceId = deviceId,
                deviceLabel = Build.MODEL?.takeIf { it.isNotBlank() } ?: "This device",
                lastActiveMillis = System.currentTimeMillis(),
                isCurrent = true
            )
        )
        return AuthSessionData(
            uid = record.id,
            name = record.name ?: "Student",
            email = record.email ?: "",
            role = role,
            token = auth.token,
            tokenExpiresAtMillis = expiry,
            isDemo = false
        )
    }

    /**
     * Same role mapping as the existing [com.example.mytuition.core.data.repository.PocketBaseAuthRepository]:
     * unknown / missing roles default to STUDENT rather than failing auth.
     */
    private fun mapRole(role: String?): UserRole {
        return when (role?.uppercase()) {
            "TEACHER" -> UserRole.TEACHER
            "ADMIN" -> UserRole.ADMIN
            "PARENT" -> UserRole.PARENT
            else -> UserRole.STUDENT
        }
    }

    /** User-friendly message for a failed auth call (400/401 = bad credentials). */
    private fun authErrorMessage(response: Response<*>): String {
        if (response.code() == 400 || response.code() == 401) {
            return "Invalid email or password. Please try again."
        }
        return errorBodyMessage(response, "Authentication failed. Please try again.")
    }

    /** User-friendly message for a failed user-creation call. */
    private fun createUserErrorMessage(response: Response<*>): String {
        val serverMessage = readServerMessage(response)
        // PocketBase reports duplicate email as 400 with a field error;
        // surface it plainly instead of the raw JSON.
        if (response.code() == 400 && serverMessage != null &&
            serverMessage.contains("email", ignoreCase = true)
        ) {
            return "An account with this email already exists. Try signing in instead."
        }
        if (serverMessage != null) return serverMessage
        return "Could not create the account. Please try again."
    }

    /**
     * Extracts PocketBase's `{"message": "..."}` from an error body, or null.
     * The body can only be read once and may be empty — both are handled.
     */
    private fun readServerMessage(response: Response<*>): String? {
        return try {
            val raw = response.errorBody()?.string()?.trim().orEmpty()
            if (raw.isEmpty()) return null
            val message = JSONObject(raw).optString("message").trim()
            message.ifEmpty { null }
        } catch (_: Exception) {
            null
        }
    }

    private fun errorBodyMessage(response: Response<*>, fallback: String): String {
        return readServerMessage(response) ?: fallback
    }

    /**
     * Converts any thrown error into a message safe to show the user:
     * network failures become "check your connection", everything else keeps
     * its message (already user-friendly by construction above) with a
     * generic fallback. Technical details (stack traces, URLs) are never
     * surfaced.
     */
    private fun friendlyMessage(error: Throwable): String {
        val message = error.message?.trim().orEmpty()
        if (message.isNotEmpty()) return message
        return if (error is java.io.IOException) {
            "No internet connection. Please check your network and try again."
        } else {
            "Something went wrong. Please try again."
        }
    }
}
