package com.example.mytuition.feature.auth

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.auth.api.phone.SmsRetriever
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Owns everything OTP-UI related that is NOT the network call itself
 * (the network calls live in [AuthSessionRepository]):
 * the 60-second resend cooldown, 6-digit code validation, and SMS
 * auto-read via the SMS Retriever API.
 *
 * SMS Retriever setup note (for the README / backend owner):
 * - The OTP SMS must contain an 11-character app hash, computed with the
 *   AppSignatureHelper algorithm from the app's signing key
 *   (see https://developers.google.com/identity/sms-retriever/verify).
 *   Without that hash in the message, the retriever never delivers it.
 * - No SMS permission is needed: the retriever only sees messages that
 *   contain the app hash, and only for ~5 minutes after [startSmsRetriever].
 * - This class never reads the SMS inbox and never sees messages for other apps.
 *
 * Lifecycle: the UI calls [startSmsRetriever] when the OTP screen appears and
 * [stopSmsRetriever] when it leaves. [cancel] stops the cooldown job; call it
 * from `ViewModel.onCleared()` when the manager is ViewModel-scoped.
 */
class OtpManager(
    context: Context,
    private val scope: CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
) {

    companion object {
        /** Seconds the user must wait before a new OTP can be requested. */
        const val RESEND_COOLDOWN_SECONDS: Int = 60

        /** OTP codes are exactly this many digits. */
        const val OTP_LENGTH: Int = 6

        /** Failed verifications that trigger a lockout. */
        const val MAX_FAILED_ATTEMPTS: Int = 5

        /** Lockout length after [MAX_FAILED_ATTEMPTS] failures. */
        const val LOCKOUT_DURATION_MILLIS: Long = 5L * 60L * 1000L

        /** True when [failedAttempts] reaches the lockout threshold. */
        fun shouldLockOut(failedAttempts: Int): Boolean =
            failedAttempts >= MAX_FAILED_ATTEMPTS

        /** Lockout deadline for a failure at [nowMillis] (epoch millis). */
        fun lockoutUntilMillis(nowMillis: Long): Long =
            nowMillis + LOCKOUT_DURATION_MILLIS

        /**
         * Formats [seconds] as M:SS ("5:00", "1:05", "0:09") for the lockout
         * countdown. Built manually (not `String.format`) so the digits are
         * locale-independent.
         */
        fun formatRemaining(seconds: Int): String {
            val s = seconds.coerceAtLeast(0)
            return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
        }

        private const val TAG = "OtpManager"

        private val CODE_REGEX = Regex("\\b\\d{$OTP_LENGTH}\\b")

        /** True when [code] is exactly 6 digits (after trimming). */
        fun isValidCode(code: String): Boolean =
            code.trim().length == OTP_LENGTH && code.trim().all { it.isDigit() }

        /** Extracts the first 6-digit code from a message, or null. */
        fun extractCode(message: String): String? =
            CODE_REGEX.find(message)?.value
    }

    private val appContext: Context = context.applicationContext

    private val _secondsRemaining = MutableStateFlow(0)
    /** Seconds left on the resend cooldown; 0 means resend is allowed. */
    val secondsRemaining: StateFlow<Int> = _secondsRemaining.asStateFlow()

    private val _autoReadCode = MutableStateFlow<String?>(null)
    /**
     * The 6-digit code auto-read from an incoming OTP SMS, or null.
     * The UI observes this, fills the OTP field, and then calls
     * [consumeAutoReadCode] so the same code is not re-applied.
     */
    val autoReadCode: StateFlow<String?> = _autoReadCode.asStateFlow()

    private var cooldownJob: Job? = null
    private var receiverRegistered = false

    private val smsReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != SmsRetriever.SMS_RETRIEVED_ACTION) return
            val extras: Bundle = intent.extras ?: return
            val status = extras.get(SmsRetriever.EXTRA_STATUS) as? com.google.android.gms.common.api.Status
                ?: return
            when (status.statusCode) {
                com.google.android.gms.common.api.CommonStatusCodes.SUCCESS -> {
                    val message = extras.getString(SmsRetriever.EXTRA_SMS_MESSAGE) ?: return
                    extractCode(message)?.let { code -> _autoReadCode.value = code }
                }
                com.google.android.gms.common.api.CommonStatusCodes.TIMEOUT -> {
                    // Retriever gives up after ~5 minutes with no matching SMS.
                    // Not an error: the user can still type the code manually.
                    Log.d(TAG, "SMS Retriever timed out; manual entry still available")
                }
            }
        }
    }

    /**
     * Starts the resend cooldown from [RESEND_COOLDOWN_SECONDS] (or [seconds]).
     * Call after a successful [AuthSessionRepository.requestOtp] /
     * `resendOtp`. Restarting while a cooldown is running resets it.
     */
    fun startCooldown(seconds: Int = RESEND_COOLDOWN_SECONDS) {
        cooldownJob?.cancel()
        cooldownJob = scope.launch {
            var remaining = seconds
            _secondsRemaining.value = remaining
            while (remaining > 0) {
                delay(1_000L)
                remaining--
                _secondsRemaining.value = remaining
            }
        }
    }

    /** Cancels a running cooldown and resets the counter to 0. */
    fun cancelCooldown() {
        cooldownJob?.cancel()
        cooldownJob = null
        _secondsRemaining.value = 0
    }

    /**
     * Registers the SMS Retriever receiver and asks Play Services to listen
     * for an OTP SMS containing this app's hash. Safe to call repeatedly —
     * a second call while listening is a no-op.
     */
    fun startSmsRetriever() {
        if (receiverRegistered) return
        val filter = IntentFilter(SmsRetriever.SMS_RETRIEVED_ACTION)
        ContextCompat.registerReceiver(
            appContext,
            smsReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true
        SmsRetriever.getClient(appContext).startSmsRetriever()
            .addOnFailureListener { e ->
                Log.w(TAG, "startSmsRetriever failed", e)
            }
    }

    /** Unregisters the receiver. Safe to call when not listening. */
    fun stopSmsRetriever() {
        if (!receiverRegistered) return
        try {
            appContext.unregisterReceiver(smsReceiver)
        } catch (_: IllegalArgumentException) {
            // Already unregistered (e.g. process death raced the call).
        }
        receiverRegistered = false
    }

    /** Clears the auto-read code after the UI has consumed it. */
    fun consumeAutoReadCode() {
        _autoReadCode.value = null
    }

    /** Stops the cooldown job and the SMS listener. */
    fun cancel() {
        cancelCooldown()
        stopSmsRetriever()
    }
}
