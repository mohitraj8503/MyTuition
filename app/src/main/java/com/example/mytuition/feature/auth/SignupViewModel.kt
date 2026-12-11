package com.example.mytuition.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.mytuition.core.domain.model.UserRole
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** UI state for the signup screen. */
sealed interface SignupUiState {
    object Idle : SignupUiState
    object Loading : SignupUiState

    /**
     * Signup succeeded. [otpId] is the OTP request id returned by
     * [AuthSessionRepository.requestOtp] — the OTP screen needs it to verify.
     */
    data class Success(val email: String, val otpId: String) : SignupUiState
    data class Error(val message: String) : SignupUiState
}

/**
 * Per-field validation errors shown inline under each input. Null means the
 * field is currently valid (or not yet validated).
 */
data class SignupFieldErrors(
    val name: String? = null,
    val email: String? = null,
    val password: String? = null,
    val confirmPassword: String? = null,
    val phone: String? = null
) {
    val hasErrors: Boolean
        get() = name != null || email != null || password != null ||
            confirmPassword != null || phone != null
}

/** Form state held by [SignupViewModel]; the screen binds its fields to this. */
data class SignupFormState(
    val name: String = "",
    val email: String = "",
    val password: String = "",
    val confirmPassword: String = "",
    val phone: String = "",
    val role: UserRole = UserRole.STUDENT
)

/**
 * ViewModel for the signup screen.
 *
 * On submit it validates every field locally, then calls
 * [AuthSessionRepository.signUp]. Because a fresh account must verify its
 * email before use, a successful signup immediately requests an OTP via
 * [AuthSessionRepository.requestOtp] and the success state carries that
 * request's [OtpRequest.otpId] so the OTP screen can verify the code.
 */
class SignupViewModel(
    private val authSessionRepository: AuthSessionRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow<SignupUiState>(SignupUiState.Idle)
    val uiState: StateFlow<SignupUiState> = _uiState.asStateFlow()

    private val _form = MutableStateFlow(SignupFormState())
    val form: StateFlow<SignupFormState> = _form.asStateFlow()

    private val _fieldErrors = MutableStateFlow(SignupFieldErrors())
    val fieldErrors: StateFlow<SignupFieldErrors> = _fieldErrors.asStateFlow()

    fun onNameChange(value: String) {
        _form.value = _form.value.copy(name = value)
        _fieldErrors.value = _fieldErrors.value.copy(
            name = if (value.isBlank()) null else AuthValidators.nameError(value)
        )
    }

    fun onEmailChange(value: String) {
        _form.value = _form.value.copy(email = value.trim())
        _fieldErrors.value = _fieldErrors.value.copy(
            email = if (value.isBlank()) null else AuthValidators.emailError(value)
        )
    }

    fun onPasswordChange(value: String) {
        _form.value = _form.value.copy(password = value)
        _fieldErrors.value = _fieldErrors.value.copy(
            password = if (value.isBlank()) null else AuthValidators.passwordError(value),
            confirmPassword = if (_form.value.confirmPassword.isBlank()) null
            else AuthValidators.confirmPasswordError(value, _form.value.confirmPassword)
        )
    }

    fun onConfirmPasswordChange(value: String) {
        _form.value = _form.value.copy(confirmPassword = value)
        _fieldErrors.value = _fieldErrors.value.copy(
            confirmPassword = if (value.isBlank()) null
            else AuthValidators.confirmPasswordError(_form.value.password, value)
        )
    }

    fun onPhoneChange(value: String) {
        _form.value = _form.value.copy(phone = value)
        _fieldErrors.value = _fieldErrors.value.copy(
            phone = if (value.isBlank()) null else AuthValidators.phoneError(value)
        )
    }

    fun onRoleChange(role: UserRole) {
        _form.value = _form.value.copy(role = role)
    }

    /** Validates all fields; returns false and surfaces inline errors if any fail. */
    private fun validateAll(): Boolean {
        val f = _form.value
        val errors = SignupFieldErrors(
            name = AuthValidators.nameError(f.name),
            email = AuthValidators.emailError(f.email),
            password = AuthValidators.passwordError(f.password),
            confirmPassword = AuthValidators.confirmPasswordError(f.password, f.confirmPassword),
            phone = AuthValidators.phoneError(f.phone)
        )
        _fieldErrors.value = errors
        return !errors.hasErrors
    }

    /** Runs validation, then sign-up, then the OTP request for the new account. */
    fun signUp() {
        if (_uiState.value is SignupUiState.Loading) return
        if (!validateAll()) return

        viewModelScope.launch {
            _uiState.value = SignupUiState.Loading
            val f = _form.value
            val signupResult = authSessionRepository.signUp(
                SignupRequest(
                    name = f.name.trim(),
                    email = f.email.trim(),
                    password = f.password,
                    passwordConfirm = f.confirmPassword,
                    phone = f.phone.trim().ifBlank { null },
                    role = f.role.name
                )
            )
            if (signupResult.isFailure) {
                val message = signupResult.exceptionOrNull()?.message
                    ?: "Couldn't create your account. Please try again."
                _uiState.value = SignupUiState.Error(message)
                return@launch
            }
            // Fresh accounts verify their email via OTP before use.
            val email = f.email.trim()
            val otpResult = authSessionRepository.requestOtp(email)
            if (otpResult.isFailure) {
                val message = otpResult.exceptionOrNull()?.message
                    ?: "Account created, but we couldn't send the verification code. Please try signing in."
                _uiState.value = SignupUiState.Error(message)
                return@launch
            }
            val otpId = otpResult.getOrNull()?.otpId
            if (otpId.isNullOrBlank()) {
                _uiState.value = SignupUiState.Error("Account created, but no verification request was returned. Please try signing in.")
                return@launch
            }
            _uiState.value = SignupUiState.Success(email, otpId)
        }
    }

    fun resetState() {
        _uiState.value = SignupUiState.Idle
    }

    companion object {
        fun provideFactory(authSessionRepository: AuthSessionRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return SignupViewModel(authSessionRepository) as T
                }
            }
    }
}
