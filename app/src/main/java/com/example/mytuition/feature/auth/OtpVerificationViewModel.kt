package com.example.mytuition.feature.auth

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.mytuition.core.domain.model.UserRole
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** UI state for the OTP verification screen. */
sealed interface OtpUiState {
    object Idle : OtpUiState
    object Verifying : OtpUiState
    object Resending : OtpUiState
    data class Success(val session: AuthSessionData) : OtpUiState
    data class Error(val message: String) : OtpUiState
}

/**
 * ViewModel for the 6-digit OTP verification screen.
 *
 * Holds the six boxes as a single string (one char per box). The 60s resend
 * countdown and the SMS auto-read come from the data layer's [OtpManager]
 * (cooldown [StateFlow][OtpManager.secondsRemaining] + auto-read code
 * [StateFlow][OtpManager.autoReadCode]); verification itself goes through
 * [AuthSessionRepository.verifyOtp].
 */
class OtpVerificationViewModel(
    private val authSessionRepository: AuthSessionRepository,
    private val email: String,
    private val otpId: String,
    appContext: Context
) : ViewModel() {

    private val otpManager = OtpManager(appContext.applicationContext, viewModelScope)
    private val sessionStore = SessionStore(appContext.applicationContext)

    private val _uiState = MutableStateFlow<OtpUiState>(OtpUiState.Idle)
    val uiState: StateFlow<OtpUiState> = _uiState.asStateFlow()

    /** The code as typed, up to 6 digits; the screen renders one box per char. */
    private val _code = MutableStateFlow("")
    val code: StateFlow<String> = _code.asStateFlow()

    /** Seconds remaining before the code can be resent (0 = resend allowed). */
    val resendCountdown: StateFlow<Int> = otpManager.secondsRemaining

    /**
     * Seconds left on the brute-force lockout (0 = not locked out). The
     * deadline is persisted in [SessionStore], so a lockout survives an
     * app restart; this flow is just the live countdown for the UI.
     */
    private val _lockoutRemainingSeconds = MutableStateFlow(0)
    val lockoutRemainingSeconds: StateFlow<Int> = _lockoutRemainingSeconds.asStateFlow()

    private var lockoutTickerJob: Job? = null

    init {
        otpManager.startCooldown()
        otpManager.startSmsRetriever()
        viewModelScope.launch {
            otpManager.autoReadCode.collect { autoCode ->
                if (autoCode != null) {
                    onSmsCodeReceived(autoCode)
                    otpManager.consumeAutoReadCode()
                }
            }
        }
        // Restore a lockout that was still running when the app died. A
        // stale (already-expired) deadline is cleared, not honoured.
        viewModelScope.launch {
            val until = sessionStore.getOtpLockoutUntilMillis()
            if (until != null && until > System.currentTimeMillis()) {
                startLockoutTicker(until)
            } else if (until != null) {
                sessionStore.clearOtpLockout()
            }
        }
    }

    /** Sets the code from a single box edit (digit entry / backspace). */
    fun onCodeChange(newCode: String) {
        val digitsOnly = newCode.filter { it.isDigit() }.take(6)
        _code.value = digitsOnly
        if (_uiState.value is OtpUiState.Error) {
            _uiState.value = OtpUiState.Idle
        }
        if (digitsOnly.length == 6) {
            verify()
        }
    }

    /**
     * SMS Retriever hook: called when an SMS containing the OTP is auto-read
     * (via [OtpManager.autoReadCode]) or by a future manual SMS listener.
     * Accepts the full message body or just the code — the 6-digit code is
     * extracted and verified automatically.
     */
    fun onSmsCodeReceived(code: String) {
        val digits = OtpManager.extractCode(code) ?: code.filter { it.isDigit() }.take(6)
        if (digits.length == 6) {
            _code.value = digits
            verify()
        }
    }

    /** Verifies the current 6-digit code. */
    fun verify() {
        val current = _code.value
        if (current.length != 6) {
            _uiState.value = OtpUiState.Error("Please enter the 6-digit code")
            return
        }
        if (_uiState.value is OtpUiState.Verifying) return
        if (_lockoutRemainingSeconds.value > 0) {
            _uiState.value = OtpUiState.Error(lockoutMessage(_lockoutRemainingSeconds.value))
            return
        }
        viewModelScope.launch {
            _uiState.value = OtpUiState.Verifying
            val result = authSessionRepository.verifyOtp(otpId, current)
            if (result.isSuccess) {
                val session = result.getOrNull()
                if (session != null) {
                    sessionStore.resetOtpFailures()
                    sessionStore.clearOtpLockout()
                    cancelLockoutTicker()
                    _uiState.value = OtpUiState.Success(session)
                } else {
                    _uiState.value = OtpUiState.Error("Verification failed. Please try again.")
                }
            } else {
                val failures = sessionStore.recordOtpFailure()
                if (OtpManager.shouldLockOut(failures)) {
                    val until = OtpManager.lockoutUntilMillis(System.currentTimeMillis())
                    sessionStore.setOtpLockoutUntil(until)
                    sessionStore.resetOtpFailures()
                    // Set the countdown synchronously: the ticker updates it
                    // asynchronously, and the error below must not read 0.
                    val remainingSeconds = ((until - System.currentTimeMillis()) / 1000L)
                        .toInt().coerceAtLeast(0)
                    _lockoutRemainingSeconds.value = remainingSeconds
                    startLockoutTicker(until)
                    _uiState.value = OtpUiState.Error(lockoutMessage(remainingSeconds))
                } else {
                    val remaining = OtpManager.MAX_FAILED_ATTEMPTS - failures
                    val message = result.exceptionOrNull()?.message
                        ?: "That code didn't work. Please check and try again."
                    _uiState.value = OtpUiState.Error(
                        "$message ($remaining ${if (remaining == 1) "attempt" else "attempts"} left)"
                    )
                }
            }
        }
    }

    /** User-facing lockout message with the live M:SS countdown. */
    private fun lockoutMessage(remainingSeconds: Int): String =
        "Too many incorrect attempts. Try again in ${OtpManager.formatRemaining(remainingSeconds)}."

    /** Ticks [_lockoutRemainingSeconds] down to zero, then clears the lockout. */
    private fun startLockoutTicker(untilMillis: Long) {
        lockoutTickerJob?.cancel()
        lockoutTickerJob = viewModelScope.launch {
            while (true) {
                val remaining = ((untilMillis - System.currentTimeMillis()) / 1000L)
                    .toInt().coerceAtLeast(0)
                _lockoutRemainingSeconds.value = remaining
                if (remaining <= 0) break
                delay(1_000L)
            }
            sessionStore.clearOtpLockout()
            if (_uiState.value is OtpUiState.Error) _uiState.value = OtpUiState.Idle
        }
    }

    private fun cancelLockoutTicker() {
        lockoutTickerJob?.cancel()
        lockoutTickerJob = null
        _lockoutRemainingSeconds.value = 0
    }

    /** Requests a fresh code and restarts the 60s countdown. */
    fun resend() {
        if (otpManager.secondsRemaining.value > 0) return
        if (_uiState.value is OtpUiState.Resending) return
        // A lockout also blocks resending: otherwise a fresh code would
        // reset the counter and the lockout could be bypassed for free.
        if (_lockoutRemainingSeconds.value > 0) {
            _uiState.value = OtpUiState.Error(lockoutMessage(_lockoutRemainingSeconds.value))
            return
        }
        viewModelScope.launch {
            _uiState.value = OtpUiState.Resending
            val result = authSessionRepository.resendOtp(email)
            if (result.isSuccess) {
                _code.value = ""
                sessionStore.resetOtpFailures()
                sessionStore.clearOtpLockout()
                cancelLockoutTicker()
                _uiState.value = OtpUiState.Idle
                otpManager.startCooldown()
            } else {
                val message = result.exceptionOrNull()?.message
                    ?: "Couldn't resend the code. Please try again."
                _uiState.value = OtpUiState.Error(message)
            }
        }
    }

    fun resetState() {
        _uiState.value = OtpUiState.Idle
    }

    override fun onCleared() {
        otpManager.cancel()
        lockoutTickerJob?.cancel()
        super.onCleared()
    }

    companion object {
        fun provideFactory(
            authSessionRepository: AuthSessionRepository,
            email: String,
            otpId: String,
            context: Context
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return OtpVerificationViewModel(authSessionRepository, email, otpId, context) as T
                }
            }
    }
}
