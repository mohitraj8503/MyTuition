package com.example.mytuition.feature.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for [TokenRefresh]: expiry math with no Android dependency.
 *
 * Timing assertions use ranges, not exact equality, because "now" moves
 * between the arrange step and the call under test.
 */
class TokenRefreshTest {

    @Test
    fun `isExpiringSoon - expiry in the past is expiring soon`() {
        assertTrue(TokenRefresh.isExpiringSoon(System.currentTimeMillis() - 1_000L))
    }

    @Test
    fun `isExpiringSoon - expiry in 2 minutes is inside the default 5-minute window`() {
        assertTrue(TokenRefresh.isExpiringSoon(System.currentTimeMillis() + 2 * 60_000L))
    }

    @Test
    fun `isExpiringSoon - expiry in 1 hour is not expiring soon`() {
        assertFalse(TokenRefresh.isExpiringSoon(System.currentTimeMillis() + 60 * 60_000L))
    }

    @Test
    fun `isExpiringSoon - boundary just inside the window is true, just outside is false`() {
        assertTrue(TokenRefresh.isExpiringSoon(System.currentTimeMillis() + 4 * 60_000L + 50_000L))
        assertFalse(TokenRefresh.isExpiringSoon(System.currentTimeMillis() + 6 * 60_000L))
    }

    @Test
    fun `isExpiringSoon - unknown expiry is treated as expiring soon`() {
        assertTrue(TokenRefresh.isExpiringSoon(0L))
        assertTrue(TokenRefresh.isExpiringSoon(-5_000L))
    }

    @Test
    fun `isExpiringSoon - custom threshold is honoured`() {
        val inTenMinutes = System.currentTimeMillis() + 10 * 60_000L
        assertTrue(TokenRefresh.isExpiringSoon(inTenMinutes, thresholdMinutes = 15))
        assertFalse(TokenRefresh.isExpiringSoon(inTenMinutes, thresholdMinutes = 5))
    }

    @Test
    fun `isExpired - past expiry is expired, future expiry is not`() {
        assertTrue(TokenRefresh.isExpired(System.currentTimeMillis() - 1_000L))
        assertFalse(TokenRefresh.isExpired(System.currentTimeMillis() + 60_000L))
    }

    @Test
    fun `isExpired - unknown expiry counts as expired`() {
        assertTrue(TokenRefresh.isExpired(0L))
        assertTrue(TokenRefresh.isExpired(-1L))
    }

    @Test
    fun `millisUntilExpiry - unknown expiry returns 0`() {
        assertEquals(0L, TokenRefresh.millisUntilExpiry(0L))
        assertEquals(0L, TokenRefresh.millisUntilExpiry(-100L))
    }

    @Test
    fun `millisUntilExpiry - one hour away returns about one hour`() {
        val expiry = System.currentTimeMillis() + 3_600_000L
        val remaining = TokenRefresh.millisUntilExpiry(expiry)
        assertTrue("expected ~3,600,000 but was $remaining", remaining in 3_599_000L..3_600_000L)
    }

    @Test
    fun `millisUntilExpiry - past expiry returns a negative value`() {
        val expiry = System.currentTimeMillis() - 60_000L
        val remaining = TokenRefresh.millisUntilExpiry(expiry)
        assertTrue("expected negative but was $remaining", remaining < 0L)
        assertTrue("expected ~-60,000 but was $remaining", remaining in -61_000L..-59_000L)
    }
}
