package com.example.mytuition.feature.auth

/**
 * Contract for the authentication / session system.
 *
 * The UI layer (ViewModels) codes against this interface only — never against
 * [PocketBaseAuthSessionRepository] directly — so the backend can be swapped
 * without touching screens.
 *
 * Rules for every implementation:
 * - Never throw from a `suspend` function: return `Result.failure` with a
 *   user-friendly message instead. Network, parsing and server errors are all
 *   converted to failures.
 * - A successful sign-in / sign-up / OTP verification persists the session
 *   (token + expiry + device id) before returning, so a later
 *   [getCurrentSession] sees it.
 * - [logout] clears local state only; [logoutEverywhere] additionally records
 *   a revocation marker. PocketBase JWTs are stateless, so neither call can
 *   invalidate a token already issued — see [PocketBaseAuthSessionRepository].
 */
interface AuthSessionRepository {

    /** Creates a PocketBase user without authenticating it before email OTP verification. */
    suspend fun signUp(request: SignupRequest): Result<Unit>

    /** Signs in with email/username (`identity`) + password. */
    suspend fun signIn(username: String, password: String): Result<AuthSessionData>

    /** Asks PocketBase to issue an OTP for [email]; returns its [OtpRequest.otpId]. */
    suspend fun requestOtp(email: String): Result<OtpRequest>

    /** Exchanges an OTP id + 6-digit code for a full session. */
    suspend fun verifyOtp(otpId: String, code: String): Result<AuthSessionData>

    /** Requests a fresh OTP for [email] (same endpoint as [requestOtp]). */
    suspend fun resendOtp(email: String): Result<OtpRequest>

    /**
     * Asks PocketBase to email a password-reset link.
     * Success does NOT prove the email exists — PocketBase answers the same
     * way either way, by design, to avoid account enumeration.
     */
    suspend fun requestPasswordReset(email: String): Result<Unit>

    /** Completes a password reset using the token from the reset email. */
    suspend fun confirmPasswordReset(
        token: String,
        password: String,
        passwordConfirm: String
    ): Result<Unit>

    /** Calls `auth-refresh` and persists the new token + expiry. */
    suspend fun refreshSession(): Result<AuthSessionData>

    /** The locally persisted session, or null when signed out / never signed in. */
    suspend fun getCurrentSession(): AuthSessionData?

    /** Clears the local session on this device only. */
    suspend fun logout()

    /**
     * Clears the local session AND records a revocation marker locally.
     * Honest limit: already-issued PocketBase JWTs stay valid until they
     * expire; true server-side revocation needs a backend hook.
     */
    suspend fun logoutEverywhere()

    /** Whether the user opted in to biometric unlock for this device. */
    suspend fun isBiometricEnabled(): Boolean

    /** Persists the biometric-unlock opt-in. Does not itself prompt biometrics. */
    suspend fun setBiometricEnabled(enabled: Boolean)

    /** Devices remembered locally (see [KnownSession]); empty when none stored. */
    suspend fun getKnownSessions(): List<KnownSession>

    /** Forgets one remembered device locally; does not revoke its token server-side. */
    suspend fun revokeKnownSession(deviceId: String)

    /**
     * Returns the current session, refreshing it first when it expires in
     * less than 5 minutes. Fails when there is no session or the refresh fails.
     */
    suspend fun ensureFreshSession(): Result<AuthSessionData>
}
