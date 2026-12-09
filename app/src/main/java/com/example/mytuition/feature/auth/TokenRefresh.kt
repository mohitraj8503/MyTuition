package com.example.mytuition.feature.auth

/**
 * Pure expiry math for JWT-backed sessions.
 *
 * Kept dependency-free so unit tests can exercise it without Android.
 * The repository is the only caller in production; the UI never needs this.
 */
object TokenRefresh {

    /** Default "refresh soon" window used by [AuthSessionRepository.ensureFreshSession]. */
    const val DEFAULT_THRESHOLD_MINUTES: Long = 5

    /**
     * True when [expiresAtMillis] is already past, or falls within
     * [thresholdMinutes] from now.
     *
     * An unknown expiry (`<= 0`) is treated as expiring soon: refreshing a
     * session we cannot prove is fresh is safer than trusting it, and a
     * refresh of a still-valid token is harmless.
     */
    fun isExpiringSoon(expiresAtMillis: Long, thresholdMinutes: Long = DEFAULT_THRESHOLD_MINUTES): Boolean {
        if (expiresAtMillis <= 0L) return true
        val thresholdMillis = thresholdMinutes * 60_000L
        return expiresAtMillis - System.currentTimeMillis() <= thresholdMillis
    }

    /** True when [expiresAtMillis] is already in the past (or unknown). */
    fun isExpired(expiresAtMillis: Long): Boolean {
        if (expiresAtMillis <= 0L) return true
        return expiresAtMillis <= System.currentTimeMillis()
    }

    /** Millis until expiry; negative when already expired, 0 when unknown. */
    fun millisUntilExpiry(expiresAtMillis: Long): Long {
        if (expiresAtMillis <= 0L) return 0L
        return expiresAtMillis - System.currentTimeMillis()
    }
}
