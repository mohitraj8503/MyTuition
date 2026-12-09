package com.example.mytuition.feature.auth

import android.app.Activity
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.mytuition.core.domain.model.UserRole
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** UI state for the biometric unlock screen. */
sealed interface BiometricUiState {
    object Idle : BiometricUiState

    /** Biometric hardware / enrolment is missing — the screen shows an explainer. */
    data class Unavailable(val reason: String) : BiometricUiState
    object Authenticating : BiometricUiState
    data class Success(val role: UserRole) : BiometricUiState
    data class Error(val message: String) : BiometricUiState
}

/**
 * ViewModel for the biometric unlock screen. Delegates the actual prompt to
 * the data layer's [BiometricManager] and resolves the signed-in user's role
 * from the stored session once authentication succeeds.
 *
 * NOTE: this depends on [BiometricManager.authenticate] taking
 * `(Activity, String, String, onSuccess: () -> Unit, onError: (String) -> Unit,
 * onFailed: () -> Unit)` — the signature the data-layer contract specifies.
 * If the data agent ships a different callback shape, this call site is the
 * one place to adjust.
 */
class BiometricUnlockViewModel(
    private val authSessionRepository: AuthSessionRepository,
    private val biometricManager: BiometricManager = BiometricManager()
) : ViewModel() {

    private val _uiState = MutableStateFlow<BiometricUiState>(BiometricUiState.Idle)
    val uiState: StateFlow<BiometricUiState> = _uiState.asStateFlow()

    /** Checks whether biometric unlock can be offered on this device. */
    fun checkAvailability(context: Context) {
        if (!BiometricManager.isAvailable(context)) {
            _uiState.value = BiometricUiState.Unavailable(
                "Biometric unlock isn't available on this device. " +
                    "Set up a fingerprint or face unlock in your device settings, " +
                    "or sign in with your password instead."
            )
        } else {
            _uiState.value = BiometricUiState.Idle
        }
    }

    /** Shows the system biometric prompt; success resolves the session role. */
    fun authenticate(activity: Activity) {
        if (_uiState.value is BiometricUiState.Authenticating) return
        _uiState.value = BiometricUiState.Authenticating
        biometricManager.authenticate(
            activity,
            title = "Unlock MyTuition",
            subtitle = "Use your fingerprint or face to continue",
            onSuccess = {
                viewModelScope.launch {
                    val session = authSessionRepository.getCurrentSession()
                    _uiState.value = BiometricUiState.Success(
                        session?.role ?: UserRole.STUDENT
                    )
                }
            },
            onError = { message ->
                _uiState.value = BiometricUiState.Error(message)
            },
            onFailed = {
                _uiState.value = BiometricUiState.Error(
                    "Biometric didn't match. Please try again or use your password."
                )
            }
        )
    }

    fun resetState() {
        _uiState.value = BiometricUiState.Idle
    }

    companion object {
        fun provideFactory(authSessionRepository: AuthSessionRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return BiometricUnlockViewModel(authSessionRepository) as T
                }
            }
    }
}
