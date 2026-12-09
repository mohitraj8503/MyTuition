package com.example.mytuition.feature.auth

import com.example.mytuition.core.domain.model.UserRole

/**
 * The authenticated session handed to the UI layer after a successful
 * sign-in, sign-up or OTP verification.
 *
 * This is deliberately separate from [com.example.mytuition.core.domain.model.UserSession]:
 * that model carries tuition-specific data (batches, institute, demo flags) while
 * this one carries only what the auth/session system itself needs — identity,
 * role, the raw PocketBase JWT and its expiry. The UI agent should treat
 * [token] as opaque and never log it.
 */
data class AuthSessionData(
    /** PocketBase users-record id. */
    val uid: String,
    val name: String,
    val email: String,
    val role: UserRole,
    /** Raw PocketBase auth JWT. Opaque to callers; persisted by the repository. */
    val token: String,
    /** Epoch millis at which [token] expires (decoded from the JWT `exp` claim). */
    val tokenExpiresAtMillis: Long,
    /** True only for the local demo fallback; real PocketBase sessions are false. */
    val isDemo: Boolean = false
)

/**
 * Everything the sign-up screen collects.
 *
 * NOTE: [role] and [phone] are accepted here so the UI can collect and
 * validate them, but the PocketBase `users` collection create call currently
 * only sends `email`, `password`, `passwordConfirm` and `name` (see
 * [PocketBaseAuthSessionRepository.signUp]). If the collection schema is
 * confirmed to accept `role`/`phone` as writable fields, add them to the
 * create body there — do not silently start sending unaccepted fields.
 */
data class SignupRequest(
    val name: String,
    val email: String,
    val password: String,
    val passwordConfirm: String,
    val phone: String? = null,
    val role: String = "STUDENT"
)

/**
 * Returned by [AuthSessionRepository.requestOtp] / `resendOtp`.
 *
 * [otpId] is the PocketBase OTP id that must be sent back together with the
 * 6-digit code to [AuthSessionRepository.verifyOtp]. It is not the code itself
 * and is safe to keep in memory only — never persist it to disk.
 */
data class OtpRequest(
    val otpId: String,
    val email: String
)

/**
 * One device the user has signed in on, as remembered locally.
 *
 * This list is maintained on-device only (see [SessionStore]): PocketBase
 * exposes no "list my sessions" endpoint, so these entries are a local
 * convenience for the "manage devices" screen, not a server-side truth.
 */
data class KnownSession(
    val deviceId: String,
    val deviceLabel: String,
    val lastActiveMillis: Long,
    val isCurrent: Boolean
)
