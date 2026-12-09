package com.example.mytuition.feature.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for [SignupValidator]. No Android framework is involved:
 * every function under test is plain Kotlin, so these run on the JVM with no
 * Robolectric and no emulator.
 */
class SignupValidatorTest {

    // ---- email ----

    @Test
    fun `valid email passes`() {
        assertTrue(SignupValidator.isValidEmail("akhil@example.com"))
        assertTrue(SignupValidator.isValidEmail("akhil.gulia+test@my-tuition.co.in"))
        assertTrue(SignupValidator.isValidEmail("a@b.co"))
    }

    @Test
    fun `email with surrounding spaces passes after trimming`() {
        assertTrue(SignupValidator.isValidEmail("  akhil@example.com  "))
    }

    @Test
    fun `invalid emails fail`() {
        assertFalse(SignupValidator.isValidEmail(""))
        assertFalse(SignupValidator.isValidEmail("plainaddress"))
        assertFalse(SignupValidator.isValidEmail("akhil@"))
        assertFalse(SignupValidator.isValidEmail("@example.com"))
        assertFalse(SignupValidator.isValidEmail("akhil@example"))
        assertFalse(SignupValidator.isValidEmail("akhil@example.c"))
        assertFalse(SignupValidator.isValidEmail("akhil@.com"))
        assertFalse(SignupValidator.isValidEmail("akhil ex@example.com"))
        assertFalse(SignupValidator.isValidEmail("akhil@example,com"))
    }

    // ---- password rules: one missing rule at a time ----

    @Test
    fun `fully valid password passes with no unmet rules`() {
        val result = SignupValidator.validatePassword("Abcdef1!")
        assertTrue(result.isValid)
        assertTrue(result.unmetRules.isEmpty())
    }

    @Test
    fun `too-short password reports only the length rule`() {
        val result = SignupValidator.validatePassword("Ab1!")
        assertFalse(result.isValid)
        assertEquals(listOf("At least 8 characters"), result.unmetRules)
    }

    @Test
    fun `password without uppercase reports only the uppercase rule`() {
        val result = SignupValidator.validatePassword("abcdef1!")
        assertFalse(result.isValid)
        assertEquals(listOf("At least one uppercase letter"), result.unmetRules)
    }

    @Test
    fun `password without lowercase reports only the lowercase rule`() {
        val result = SignupValidator.validatePassword("ABCDEF1!")
        assertFalse(result.isValid)
        assertEquals(listOf("At least one lowercase letter"), result.unmetRules)
    }

    @Test
    fun `password without digit reports only the digit rule`() {
        val result = SignupValidator.validatePassword("Abcdefg!")
        assertFalse(result.isValid)
        assertEquals(listOf("At least one digit"), result.unmetRules)
    }

    @Test
    fun `password without special character reports only the special rule`() {
        val result = SignupValidator.validatePassword("Abcdef12")
        assertFalse(result.isValid)
        assertEquals(listOf("At least one special character"), result.unmetRules)
    }

    @Test
    fun `empty password reports all five rules`() {
        val result = SignupValidator.validatePassword("")
        assertFalse(result.isValid)
        assertEquals(5, result.unmetRules.size)
        assertTrue(result.unmetRules.contains("At least 8 characters"))
        assertTrue(result.unmetRules.contains("At least one uppercase letter"))
        assertTrue(result.unmetRules.contains("At least one lowercase letter"))
        assertTrue(result.unmetRules.contains("At least one digit"))
        assertTrue(result.unmetRules.contains("At least one special character"))
    }

    @Test
    fun `password missing two rules reports exactly those two`() {
        val result = SignupValidator.validatePassword("abcdefg1")
        assertFalse(result.isValid)
        assertEquals(
            listOf("At least one uppercase letter", "At least one special character"),
            result.unmetRules
        )
    }

    @Test
    fun `minimum length boundary - 7 chars fails, 8 chars passes`() {
        assertFalse(SignupValidator.validatePassword("Abcde1!").isValid)
        assertTrue(SignupValidator.validatePassword("Abcdef1!").isValid)
    }

    // ---- strength score boundaries ----

    @Test
    fun `strength - empty password scores 0 Weak`() {
        val strength = SignupValidator.passwordStrength("")
        assertEquals(0, strength.score)
        assertEquals("Weak", strength.label)
    }

    @Test
    fun `strength - length alone scores 1 Weak`() {
        // A long all-lowercase password earns only its length point.
        assertEquals(1, SignupValidator.passwordStrength("abcdefgh").score)
        assertEquals("Weak", SignupValidator.passwordStrength("abcdefgh").label)
        assertEquals(1, SignupValidator.passwordStrength("abcdefghijklmnop").score)
    }

    @Test
    fun `strength - all-uppercase length password scores 1, mixed case is needed`() {
        assertEquals(1, SignupValidator.passwordStrength("ABCDEFGH").score)
    }

    @Test
    fun `strength - length plus mixed case scores 2 Fair`() {
        val strength = SignupValidator.passwordStrength("Abcdefgh")
        assertEquals(2, strength.score)
        assertEquals("Fair", strength.label)
    }

    @Test
    fun `strength - length plus mixed case plus digit scores 3 Good`() {
        val strength = SignupValidator.passwordStrength("Abcdefg1")
        assertEquals(3, strength.score)
        assertEquals("Good", strength.label)
    }

    @Test
    fun `strength - all four points scores 4 Strong`() {
        val strength = SignupValidator.passwordStrength("Abcdef1!")
        assertEquals(4, strength.score)
        assertEquals("Strong", strength.label)
    }

    @Test
    fun `strength - short password can still score 3 Good without the length point`() {
        // "Ab1!": mixed case + digit + special = 3, length point not earned.
        val strength = SignupValidator.passwordStrength("Ab1!")
        assertEquals(3, strength.score)
        assertEquals("Good", strength.label)
    }

    @Test
    fun `strength - digits only scores 2 Fair`() {
        assertEquals(2, SignupValidator.passwordStrength("12345678").score)
    }

    // ---- name ----

    @Test
    fun `valid names pass`() {
        assertTrue(SignupValidator.isValidName("Ak"))
        assertTrue(SignupValidator.isValidName("Akhilesh Gulia"))
    }

    @Test
    fun `name shorter than 2 characters fails`() {
        assertFalse(SignupValidator.isValidName(""))
        assertFalse(SignupValidator.isValidName(" "))
        assertFalse(SignupValidator.isValidName("A"))
        // A single letter padded with spaces is still a single letter.
        assertFalse(SignupValidator.isValidName(" A "))
    }

    // ---- phone (optional; Indian 10-digit mobile, 6-9 start) ----

    @Test
    fun `blank phone passes because phone is optional`() {
        assertTrue(SignupValidator.isValidPhone(null))
        assertTrue(SignupValidator.isValidPhone(""))
        assertTrue(SignupValidator.isValidPhone("   "))
    }

    @Test
    fun `valid 10-digit mobile passes`() {
        assertTrue(SignupValidator.isValidPhone("9876543210"))
        assertTrue(SignupValidator.isValidPhone("6123456789"))
        assertTrue(SignupValidator.isValidPhone("9000000000"))
    }

    @Test
    fun `plus-91 and bare 91 prefixes pass`() {
        assertTrue(SignupValidator.isValidPhone("+919876543210"))
        assertTrue(SignupValidator.isValidPhone("919876543210"))
    }

    @Test
    fun `spaces and dashes inside the number pass`() {
        assertTrue(SignupValidator.isValidPhone("98765 43210"))
        assertTrue(SignupValidator.isValidPhone("98765-43210"))
        assertTrue(SignupValidator.isValidPhone("+91 98765 43210"))
    }

    @Test
    fun `invalid phones fail`() {
        // Starts with 5 (Indian mobiles start 6-9).
        assertFalse(SignupValidator.isValidPhone("5876543210"))
        // Too short / too long.
        assertFalse(SignupValidator.isValidPhone("987654321"))
        assertFalse(SignupValidator.isValidPhone("98765432101"))
        // Prefix with a short number is still short.
        assertFalse(SignupValidator.isValidPhone("+91987654321"))
        // Letters are not digits.
        assertFalse(SignupValidator.isValidPhone("abcdefghij"))
        // A non-Indian country code does not validate.
        assertFalse(SignupValidator.isValidPhone("+19876543210"))
    }
}
