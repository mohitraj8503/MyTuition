package com.example.mytuition.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** UI state for the reset-password screen. */
sealed interface ResetPasswordUiState {
    object Idle : ResetPasswordUiState
    object Loading : ResetPasswordUiState
    object Success : ResetPasswordUiState
    data class Error(val message: String) : ResetPasswordUiState
}

/**
 * ViewModel for the reset-password screen. The reset [token] arrives from the
 * email deep link (navigation argument) or, when absent, is typed into the
 * manual token field on the screen. Either way it is forwarded verbatim to
 * [AuthSessionRepository.confirmPasswordReset].
 */
class ResetPasswordViewModel(
    private val authSessionRepository: AuthSessionRepository,
    private val navToken: String?
) : ViewModel() {

    private val _uiState = MutableStateFlow<ResetPasswordUiState>(ResetPasswordUiState.Idle)
    val uiState: StateFlow<ResetPasswordUiState> = _uiState.asStateFlow()

    private val _newPassword = MutableStateFlow("")
    val newPassword: StateFlow<String> = _newPassword.asStateFlow()

    private val _confirmPassword = MutableStateFlow("")
    val confirmPassword: StateFlow<String> = _confirmPassword.asStateFlow()

    private val _manualToken = MutableStateFlow("")
    val manualToken: StateFlow<String> = _manualToken.asStateFlow()

    private val _passwordError = MutableStateFlow<String?>(null)
    val passwordError: StateFlow<String?> = _passwordError.asStateFlow()

    private val _confirmError = MutableStateFlow<String?>(null)
    val confirmError: StateFlow<String?> = _confirmError.asStateFlow()

    private val _tokenError = MutableStateFlow<String?>(null)
    val tokenError: StateFlow<String?> = _tokenError.asStateFlow()

    /** True when the token came from the email link — no manual field needed. */
    val hasNavToken: Boolean get() = !navToken.isNullOrBlank()

    fun onNewPasswordChange(value: String) {
        _newPassword.value = value
        _passwordError.value = if (value.isBlank()) null else AuthValidators.passwordError(value)
        _confirmError.value = if (_confirmPassword.value.isBlank()) null
        else AuthValidators.confirmPasswordError(value, _confirmPassword.value)
    }

    fun onConfirmPasswordChange(value: String) {
        _confirmPassword.value = value
        _confirmError.value = if (value.isBlank()) null
        else AuthValidators.confirmPasswordError(_newPassword.value, value)
    }

    fun onManualTokenChange(value: String) {
        _manualToken.value = value.trim()
        _tokenError.value = null
    }

    /** Validates and submits the new password with the reset token. */
    fun confirmReset() {
        if (_uiState.value is ResetPasswordUiState.Loading) return

        val token = navToken?.takeIf { it.isNotBlank() } ?: _manualToken.value
        _passwordError.value = AuthValidators.passwordError(_newPassword.value)
        _confirmError.value = AuthValidators.confirmPasswordError(
            _newPassword.value, _confirmPassword.value
        )
        _tokenError.value = if (token.isBlank()) "Please enter the reset code from your email" else null

        if (_passwordError.value != null || _confirmError.value != null || _tokenError.value != null) {
            return
        }

        viewModelScope.launch {
            _uiState.value = ResetPasswordUiState.Loading
            val result = authSessionRepository.confirmPasswordReset(
                token = token,
                password = _newPassword.value,
                passwordConfirm = _confirmPassword.value
            )
            if (result.isSuccess) {
                _uiState.value = ResetPasswordUiState.Success
            } else {
                val message = result.exceptionOrNull()?.message
                    ?: "Couldn't reset your password. The link may have expired — request a new one."
                _uiState.value = ResetPasswordUiState.Error(message)
            }
        }
    }

    fun resetState() {
        _uiState.value = ResetPasswordUiState.Idle
    }

    companion object {
        fun provideFactory(
            authSessionRepository: AuthSessionRepository,
            token: String?
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return ResetPasswordViewModel(authSessionRepository, token) as T
                }
            }
    }
}
