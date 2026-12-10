package com.example.mytuition.feature.auth

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Tests for [OtpManager].
 *
 * The code validation / extraction helpers are pure companion functions, but
 * the cooldown lives on an instance that needs a [Context], so the whole
 * class runs under Robolectric. The SMS Retriever client itself is NOT
 * tested here: it needs Play Services and a real SMS, so it is covered by
 * manual testing on a device instead.
 *
 * `@Config(sdk = [35])` pins the emulated SDK: the app targets 36, and 35 is
 * the highest SDK this Robolectric version is guaranteed to support.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class OtpManagerTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    // ---- constants ----

    @Test
    fun `constants - OTP is 6 digits and the resend cooldown is 60 seconds`() {
        assertEquals(6, OtpManager.OTP_LENGTH)
        assertEquals(60, OtpManager.RESEND_COOLDOWN_SECONDS)
    }

    // ---- lockout policy (pure companion helpers) ----

    @Test
    fun `lockout policy - 5 failures lock out, fewer do not`() {
        assertFalse(OtpManager.shouldLockOut(0))
        assertFalse(OtpManager.shouldLockOut(4))
        assertTrue(OtpManager.shouldLockOut(5))
        assertTrue(OtpManager.shouldLockOut(6))
    }

    @Test
    fun `lockout policy - deadline is exactly 5 minutes after the failure`() {
        assertEquals(5, OtpManager.MAX_FAILED_ATTEMPTS)
        assertEquals(5L * 60L * 1000L, OtpManager.LOCKOUT_DURATION_MILLIS)
        assertEquals(1_000L + 5L * 60L * 1000L, OtpManager.lockoutUntilMillis(1_000L))
    }

    @Test
    fun `formatRemaining - M SS with zero-padded seconds`() {
        assertEquals("5:00", OtpManager.formatRemaining(300))
        assertEquals("1:05", OtpManager.formatRemaining(65))
        assertEquals("0:09", OtpManager.formatRemaining(9))
        assertEquals("0:00", OtpManager.formatRemaining(0))
        assertEquals("0:00", OtpManager.formatRemaining(-5))
    }

    // ---- code validation ----

    @Test
    fun `isValidCode - exactly 6 digits passes`() {
        assertTrue(OtpManager.isValidCode("123456"))
        assertTrue(OtpManager.isValidCode("000000"))
        assertTrue(OtpManager.isValidCode("039284"))
    }

    @Test
    fun `isValidCode - surrounding spaces are trimmed`() {
        assertTrue(OtpManager.isValidCode("  123456  "))
    }

    @Test
    fun `isValidCode - wrong length or non-digits fail`() {
        assertTrue(!OtpManager.isValidCode(""))
        assertTrue(!OtpManager.isValidCode("12345"))
        assertTrue(!OtpManager.isValidCode("1234567"))
        assertTrue(!OtpManager.isValidCode("12345a"))
        assertTrue(!OtpManager.isValidCode("abcdef"))
        assertTrue(!OtpManager.isValidCode("12 456"))
    }

    // ---- code extraction ----

    @Test
    fun `extractCode - finds the code inside a typical OTP message`() {
        assertEquals(
            "482913",
            OtpManager.extractCode("Your MyTuition verification code is 482913. It expires in 10 minutes.")
        )
    }

    @Test
    fun `extractCode - keeps leading zeros`() {
        assertEquals("039284", OtpManager.extractCode("OTP: 039284 <hash>"))
    }

    @Test
    fun `extractCode - returns null when there is no 6-digit code`() {
        assertNull(OtpManager.extractCode("Welcome to MyTuition!"))
        assertNull(OtpManager.extractCode("Your code is 12345, please retry."))
        assertNull(OtpManager.extractCode(""))
    }

    @Test
    fun `extractCode - returns the first code when a message has two`() {
        assertEquals("111111", OtpManager.extractCode("codes 111111 and 222222"))
    }

    @Test
    fun `extractCode - a 7-digit number is not a 6-digit code`() {
        assertNull(OtpManager.extractCode("Your reference is 1234567."))
    }

    // ---- cooldown state ----

    @Test
    fun `cooldown - initial state is 0 seconds remaining and no auto-read code`() = runTest {
        val manager = OtpManager(context, this)
        assertEquals(0, manager.secondsRemaining.value)
        assertNull(manager.autoReadCode.value)
        manager.cancel()
    }

    @Test
    fun `cooldown - startCooldown counts down once per second`() = runTest {
        val manager = OtpManager(context, this)
        manager.startCooldown(60)
        runCurrent()
        assertEquals(60, manager.secondsRemaining.value)
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(59, manager.secondsRemaining.value)
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(57, manager.secondsRemaining.value)
        manager.cancel()
    }

    @Test
    fun `cooldown - reaches 0 and stops at the end of the countdown`() = runTest {
        val manager = OtpManager(context, this)
        manager.startCooldown(2)
        runCurrent()
        assertEquals(2, manager.secondsRemaining.value)
        advanceTimeBy(2_500L)
        assertEquals(0, manager.secondsRemaining.value)
        manager.cancel()
    }

    @Test
    fun `cooldown - restarting while running resets the countdown`() = runTest {
        val manager = OtpManager(context, this)
        manager.startCooldown(10)
        runCurrent()
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(7, manager.secondsRemaining.value)
        manager.startCooldown(60)
        runCurrent()
        assertEquals(60, manager.secondsRemaining.value)
        manager.cancel()
    }

    @Test
    fun `cooldown - cancelCooldown resets the counter to 0`() = runTest {
        val manager = OtpManager(context, this)
        manager.startCooldown(60)
        runCurrent()
        assertEquals(60, manager.secondsRemaining.value)
        manager.cancelCooldown()
        assertEquals(0, manager.secondsRemaining.value)
        manager.cancel()
    }

    @Test
    fun `consumeAutoReadCode - clears the auto-read code`() = runTest {
        // The auto-read value can only be set by a real SMS broadcast, so
        // this test only proves consume is safe to call when nothing was read.
        val manager = OtpManager(context, this)
        manager.consumeAutoReadCode()
        assertNull(manager.autoReadCode.value)
        manager.cancel()
    }
}
