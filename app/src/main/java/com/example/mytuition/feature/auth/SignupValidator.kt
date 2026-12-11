package com.example.mytuition.feature.auth

/**
 * Input validation for the sign-up / sign-in screens. Pure Kotlin, no Android
 * dependency, so it is unit-testable on the JVM.
 *
 * All messages are plain English rule descriptions (not user-facing copy):
 * the UI maps [PasswordValidation.unmetRules] to its own strings.
 */
object SignupValidator {

    // Standard pragmatic email pattern: local@domain.tld. It intentionally
    // does not try to implement the full RFC — that rejects valid addresses
    // and accepts absurd ones. PocketBase re-validates server-side anyway.
    private val EMAIL_REGEX =
        Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")

    private val UPPER_REGEX = Regex("[A-Z]")
    private val LOWER_REGEX = Regex("[a-z]")
    private val DIGIT_REGEX = Regex("[0-9]")
    private val SPECIAL_REGEX = Regex("[^A-Za-z0-9]")

    /** Minimum password length enforced by [validatePassword]. */
    const val MIN_PASSWORD_LENGTH: Int = 8

    /** True for a syntactically plausible email address (after trimming). */
    fun isValidEmail(email: String): Boolean =
        EMAIL_REGEX.matches(email.trim())

    /**
     * Checks [password] against the five rules: min 8 chars, an upper-case
     * letter, a lower-case letter, a digit, and a special character.
     * Returns every rule that is NOT met, so the UI can show a checklist.
     */
    fun validatePassword(password: String): PasswordValidation {
        val unmet = mutableListOf<String>()
        if (password.length < MIN_PASSWORD_LENGTH) {
            unmet += "At least $MIN_PASSWORD_LENGTH characters"
        }
        if (!UPPER_REGEX.containsMatchIn(password)) {
            unmet += "At least one uppercase letter"
        }
        if (!LOWER_REGEX.containsMatchIn(password)) {
            unmet += "At least one lowercase letter"
        }
        if (!DIGIT_REGEX.containsMatchIn(password)) {
            unmet += "At least one digit"
        }
        if (!SPECIAL_REGEX.containsMatchIn(password)) {
            unmet += "At least one special character"
        }
        return PasswordValidation(isValid = unmet.isEmpty(), unmetRules = unmet)
    }

    /**
     * Scores [password] 0..4 for the strength meter.
     * One point each for: length >= 8, mixed upper+lower case, a digit, a
     * special character. Length alone never earns more than its single point,
     * so a long all-lowercase password still scores low.
     */
    fun passwordStrength(password: String): PasswordStrength {
        var score = 0
        if (password.length >= MIN_PASSWORD_LENGTH) score++
        if (UPPER_REGEX.containsMatchIn(password) && LOWER_REGEX.containsMatchIn(password)) score++
        if (DIGIT_REGEX.containsMatchIn(password)) score++
        if (SPECIAL_REGEX.containsMatchIn(password)) score++
        val label = when (score) {
            0, 1 -> "Weak"
            2 -> "Fair"
            3 -> "Good"
            else -> "Strong"
        }
        return PasswordStrength(score = score, label = label)
    }

    /** A display name needs at least 2 non-blank characters. */
    fun isValidName(name: String): Boolean = name.trim().length >= 2

    /**
     * Phone is optional: null/blank passes. Otherwise it must be an Indian
     * 10-digit mobile starting 6–9, with an optional `+91` / `91` country
     * prefix and optional spaces/dashes. The stored value is the caller's
     * responsibility — this only validates the shape.
     */
    fun isValidPhone(phone: String?): Boolean {
        if (phone.isNullOrBlank()) return true
        var digits = phone.trim().replace(" ", "").replace("-", "")
        when {
            digits.startsWith("+91") && digits.length == 13 -> digits = digits.substring(3)
            digits.startsWith("91") && digits.length == 12 -> digits = digits.substring(2)
        }
        return Regex("^[6-9][0-9]{9}$").matches(digits)
    }
}

/** Result of [SignupValidator.validatePassword]. */
data class PasswordValidation(
    val isValid: Boolean,
    /** Human-readable descriptions of the rules not met; empty when valid. */
    val unmetRules: List<String> = emptyList()
)

/** Result of [SignupValidator.passwordStrength]: [score] is 0..4. */
data class PasswordStrength(
    val score: Int,
    val label: String
)
