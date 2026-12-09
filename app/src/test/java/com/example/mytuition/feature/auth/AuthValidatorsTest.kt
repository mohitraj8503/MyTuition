package com.example.mytuition.feature.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for [AuthValidators], the UI-side validator used by the
 * signup / reset screens (strength meter, inline field errors).
 *
 * Note the deliberate split in this codebase: [SignupValidator] is the
 * repository-side validator (5 rules, strength 0..4 with one point for
 * mixed case), while [AuthValidators] is the UI-side one (score counts
 * upper and lower separately, capped at 4). Both agree on what a valid
 * password is; only the intermediate scores differ.
 */
class AuthValidatorsTest {

    @Test
    fun `isValidEmail - accepts normal addresses, rejects malformed ones`() {
        assertTrue(AuthValidators.isValidEmail("akhil@example.com"))
        assertTrue(AuthValidators.isValidEmail("  akhil@example.com "))
        assertFalse(AuthValidators.isValidEmail("plainaddress"))
        assertFalse(AuthValidators.isValidEmail("akhil@example"))
        assertFalse(AuthValidators.isValidEmail(""))
    }

    @Test
    fun `isValidPassword - requires all five conditions`() {
        assertTrue(AuthValidators.isValidPassword("Abcdef1!"))
        assertFalse(AuthValidators.isValidPassword("Abcdef12"))
        assertFalse(AuthValidators.isValidPassword("abcdef1!"))
        assertFalse(AuthValidators.isValidPassword("ABCDEF1!"))
        assertFalse(AuthValidators.isValidPassword("Abcdefg!"))
        assertFalse(AuthValidators.isValidPassword("Ab1!"))
    }

    @Test
    fun `passwordScore - counts five categories and caps at 4`() {
        assertEquals(0, AuthValidators.passwordScore(""))
        assertEquals(2, AuthValidators.passwordScore("abcdefgh"))
        assertEquals(3, AuthValidators.passwordScore("Abcdefgh"))
        assertEquals(4, AuthValidators.passwordScore("Abcdefg1"))
        // All five categories, capped at 4.
        assertEquals(4, AuthValidators.passwordScore("Abcdef1!"))
    }

    @Test
    fun `passwordStrengthLabel - maps scores to labels`() {
        assertEquals("Weak", AuthValidators.passwordStrengthLabel(0))
        assertEquals("Weak", AuthValidators.passwordStrengthLabel(1))
        assertEquals("Fair", AuthValidators.passwordStrengthLabel(2))
        assertEquals("Good", AuthValidators.passwordStrengthLabel(3))
        assertEquals("Strong", AuthValidators.passwordStrengthLabel(4))
    }

    @Test
    fun `nameError - null when valid, message when too short`() {
        assertNull(AuthValidators.nameError("Akhil"))
        assertEquals("Please enter your full name", AuthValidators.nameError("A"))
        assertEquals("Please enter your full name", AuthValidators.nameError("  "))
    }

    @Test
    fun `emailError - blank and invalid get different messages`() {
        assertEquals("Please enter your email", AuthValidators.emailError(""))
        assertEquals("Please enter a valid email address", AuthValidators.emailError("bad"))
        assertNull(AuthValidators.emailError("akhil@example.com"))
    }

    @Test
    fun `passwordError and confirmPasswordError - mismatch is reported`() {
        assertNull(AuthValidators.passwordError("Abcdef1!"))
        assertTrue(AuthValidators.passwordError("weak")!!.isNotBlank())
        assertNull(AuthValidators.confirmPasswordError("Abcdef1!", "Abcdef1!"))
        assertEquals("Passwords do not match", AuthValidators.confirmPasswordError("Abcdef1!", "Abcdef2!"))
        assertEquals("Please confirm your password", AuthValidators.confirmPasswordError("Abcdef1!", ""))
    }

    @Test
    fun `phoneError - blank and valid 10-digit numbers pass`() {
        assertNull(AuthValidators.phoneError(null))
        assertNull(AuthValidators.phoneError(""))
        assertNull(AuthValidators.phoneError("9876543210"))
        assertTrue(AuthValidators.phoneError("12345")!!.isNotBlank())
        assertTrue(AuthValidators.phoneError("5876543210")!!.isNotBlank())
    }

    @Test
    fun `phoneError - plus-91 prefix is rejected here even though SignupValidator accepts it`() {
        // Known inconsistency (see README): this UI-side check strips to
        // digits only, so "+91 9876543210" becomes 12 digits and fails,
        // while SignupValidator.isValidPhone accepts the +91 prefix. The
        // screen's validateAll() uses this check, so a +91 number is
        // blocked on the signup screen even though the repository would
        // accept it — users must enter the bare 10-digit number for now.
        // Test documents the current behaviour; fix by aligning this
        // check with SignupValidator.
        assertTrue(AuthValidators.phoneError("+919876543210")!!.isNotBlank())
    }
}
