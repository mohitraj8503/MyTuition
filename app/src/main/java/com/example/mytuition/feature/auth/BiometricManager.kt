package com.example.mytuition.feature.auth

import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import android.os.Build
import android.os.CancellationSignal

/**
 * Biometric unlock using ONLY the framework
 * `android.hardware.biometrics.BiometricPrompt` (API 28+). No new dependency.
 *
 * NOTE on the class name: this class is intentionally also called
 * `BiometricManager`, so every framework type is referenced by its fully
 * qualified name (`android.hardware.biometrics.BiometricManager`, etc.) to
 * avoid resolving to this class itself.
 *
 * Behaviour notes:
 * - Below API 28 everything reports not-available; the UI must hide the
 *   biometric option there (minSdk is 24, so this path is real).
 * - API 30+ uses `setAllowedAuthenticators(BIOMETRIC_STRONG or
 *   DEVICE_CREDENTIAL)` so a device PIN/pattern can fall back in the same
 *   prompt. API 28–29 has no `canAuthenticate(int)` / allowed-authenticators
 *   API, so it uses the no-arg `canAuthenticate()` and a negative button.
 * - A successful prompt only proves "the device owner is present". It does
 *   NOT decrypt or release any credential — the repository still re-uses the
 *   stored PocketBase token; biometric auth is a local gate before that.
 */
class BiometricManager {

    companion object {
        /**
         * True only when the device can actually perform strong biometric
         * (or device-credential) auth right now. False below API 28, when
         * no biometric is enrolled, or when hardware is unavailable — all of
         * which the UI should treat the same way: hide biometric unlock.
         */
        fun isAvailable(context: Context): Boolean {
            // The framework BiometricManager was added in API 29 (Q).
            // API 28 has BiometricPrompt but no manager availability API.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
            return try {
                val manager = context.getSystemService(
                    android.hardware.biometrics.BiometricManager::class.java
                ) ?: return false
                val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    manager.canAuthenticate(
                        android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
                            or android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
                    )
                } else {
                    @Suppress("DEPRECATION")
                    manager.canAuthenticate()
                }
                result == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS
            } catch (e: Exception) {
                // Defensive: some devices throw from canAuthenticate() instead
                // of returning an error code. Never crash the auth screen.
                // Deliberately not logged (no auth-adjacent logging).
                false
            }
        }
    }

    /**
     * Shows the system biometric prompt.
     *
     * @param activity the foreground activity the prompt attaches to.
     * @param title prompt title, e.g. "Unlock MyTuition".
     * @param subtitle prompt subtitle, e.g. "Use your fingerprint to sign in".
     * @param onSuccess called once, on the main thread, when auth succeeds.
     * @param onError called with a human-readable message for hard errors
     *   (including user cancellation and lockout) — the UI should fall back
     *   to password entry, not retry in a loop.
     * @param onFailed called when a biometric was read but not recognised;
     *   the system lets the user try again, so this is informational only.
     */
    fun authenticate(
        activity: Activity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onError: (message: String) -> Unit,
        onFailed: () -> Unit
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            onError("Biometric authentication is not available on this device.")
            return
        }
        val cancellationSignal = CancellationSignal()
        val callback =
            object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(
                    result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult
                ) {
                    super.onAuthenticationSucceeded(result)
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    onError(errString.toString())
                }

                override fun onAuthenticationFailed() {
                    super.onAuthenticationFailed()
                    onFailed()
                }
            }
        val prompt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.hardware.biometrics.BiometricPrompt.Builder(activity)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setAllowedAuthenticators(
                    android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
                        or android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
                )
                .build()
        } else {
            android.hardware.biometrics.BiometricPrompt.Builder(activity)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setNegativeButton(
                    "Cancel",
                    activity.mainExecutor,
                    DialogInterface.OnClickListener { _, _ ->
                        onError("Authentication cancelled.")
                    }
                )
                .build()
        }
        prompt.authenticate(cancellationSignal, activity.mainExecutor, callback)
    }
}
