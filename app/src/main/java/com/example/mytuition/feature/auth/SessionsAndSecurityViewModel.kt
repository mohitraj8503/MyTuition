package com.example.mytuition.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** UI state for the sessions & security screen. */
sealed interface SessionsUiState {
    object Loading : SessionsUiState
    data class Loaded(
        val sessions: List<KnownSession>,
        val biometricEnabled: Boolean
    ) : SessionsUiState
    data class Error(val message: String) : SessionsUiState
}

/**
 * ViewModel for the sessions & security screen: lists known sessions, revokes
 * individual sessions, toggles biometric unlock and logs out everywhere.
 */
class SessionsAndSecurityViewModel(
    private val authSessionRepository: AuthSessionRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow<SessionsUiState>(SessionsUiState.Loading)
    val uiState: StateFlow<SessionsUiState> = _uiState.asStateFlow()

    /** True while a revoke / logout-everywhere request is in flight. */
    private val _isMutating = MutableStateFlow(false)
    val isMutating: StateFlow<Boolean> = _isMutating.asStateFlow()

    /** True once logout-everywhere succeeds — the screen navigates to Login. */
    private val _loggedOutEverywhere = MutableStateFlow(false)
    val loggedOutEverywhere: StateFlow<Boolean> = _loggedOutEverywhere.asStateFlow()

    /** Device ids currently being revoked (disables their Revoke buttons). */
    private val _revokingDeviceIds = MutableStateFlow<Set<String>>(emptySet())
    val revokingDeviceIds: StateFlow<Set<String>> = _revokingDeviceIds.asStateFlow()

    init {
        load()
    }

    /** Loads the known sessions and the biometric toggle state. */
    fun load() {
        viewModelScope.launch {
            _uiState.value = SessionsUiState.Loading
            try {
                val sessions = authSessionRepository.getKnownSessions()
                val biometricEnabled = authSessionRepository.isBiometricEnabled()
                _uiState.value = SessionsUiState.Loaded(sessions, biometricEnabled)
            } catch (e: Exception) {
                _uiState.value = SessionsUiState.Error(
                    e.message ?: "Couldn't load your sessions. Please try again."
                )
            }
        }
    }

    /** Revokes one other session, then refreshes the list. */
    fun revokeSession(deviceId: String) {
        if (deviceId in _revokingDeviceIds.value) return
        viewModelScope.launch {
            _revokingDeviceIds.value = _revokingDeviceIds.value + deviceId
            try {
                authSessionRepository.revokeKnownSession(deviceId)
                val sessions = authSessionRepository.getKnownSessions()
                val biometricEnabled = authSessionRepository.isBiometricEnabled()
                _uiState.value = SessionsUiState.Loaded(sessions, biometricEnabled)
            } catch (e: Exception) {
                _uiState.value = SessionsUiState.Error(
                    e.message ?: "Couldn't revoke that session. Please try again."
                )
            } finally {
                _revokingDeviceIds.value = _revokingDeviceIds.value - deviceId
            }
        }
    }

    /** Turns biometric unlock on or off and refreshes the toggle state. */
    fun setBiometricEnabled(enabled: Boolean) {
        viewModelScope.launch {
            authSessionRepository.setBiometricEnabled(enabled)
            val current = _uiState.value
            if (current is SessionsUiState.Loaded) {
                _uiState.value = current.copy(biometricEnabled = enabled)
            }
        }
    }

    /** Logs out on every device, including this one. */
    fun logoutEverywhere() {
        if (_isMutating.value) return
        viewModelScope.launch {
            _isMutating.value = true
            try {
                authSessionRepository.logoutEverywhere()
                _loggedOutEverywhere.value = true
            } catch (e: Exception) {
                _uiState.value = SessionsUiState.Error(
                    e.message ?: "Couldn't log out everywhere. Please try again."
                )
            } finally {
                _isMutating.value = false
            }
        }
    }

    companion object {
        fun provideFactory(authSessionRepository: AuthSessionRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return SessionsAndSecurityViewModel(authSessionRepository) as T
                }
            }
    }
}
