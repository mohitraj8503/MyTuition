package com.example.mytuition.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** UI state for the forgot-password screen. */
sealed interface ForgotPasswordUiState {
    object Idle : ForgotPasswordUiState
    object Loading : ForgotPasswordUiState

    /**
     * The reset link was requested. The message is deliberately generic —
     * it never reveals whether the email exists in our system.
     */
    object EmailSent : ForgotPasswordUiState
    data class Error(val message: String) : ForgotPasswordUiState
}

/**
 * ViewModel for the forgot-password screen. Submits the email to
 * [AuthSessionRepository.requestPasswordReset]; on success the screen shows
 * the "check your email" state without confirming whether the address is
 * registered.
 */
class ForgotPasswordViewModel(
    private val authSessionRepository: AuthSessionRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow<ForgotPasswordUiState>(ForgotPasswordUiState.Idle)
    val uiState: StateFlow<ForgotPasswordUiState> = _uiState.asStateFlow()

    private val _email = MutableStateFlow("")
    val email: StateFlow<String> = _email.asStateFlow()

    private val _emailError = MutableStateFlow<String?>(null)
    val emailError: StateFlow<String?> = _emailError.asStateFlow()

    fun onEmailChange(value: String) {
        _email.value = value.trim()
        _emailError.value = if (value.isBlank()) null else AuthValidators.emailError(value)
    }

    fun requestReset() {
        if (_uiState.value is ForgotPasswordUiState.Loading) return
        val error = AuthValidators.emailError(_email.value)
        _emailError.value = error
        if (error != null) return

        viewModelScope.launch {
            _uiState.value = ForgotPasswordUiState.Loading
            val result = authSessionRepository.requestPasswordReset(_email.value.trim())
            if (result.isSuccess) {
                _uiState.value = ForgotPasswordUiState.EmailSent
            } else {
                val message = result.exceptionOrNull()?.message
                    ?: "Something went wrong. Please try again."
                _uiState.value = ForgotPasswordUiState.Error(message)
            }
        }
    }

    fun resetState() {
        _uiState.value = ForgotPasswordUiState.Idle
    }

    companion object {
        fun provideFactory(authSessionRepository: AuthSessionRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return ForgotPasswordViewModel(authSessionRepository) as T
                }
            }
    }
}
