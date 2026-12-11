package com.example.mytuition.feature.splash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.mytuition.core.domain.repository.AuthRepository
import com.example.mytuition.feature.auth.AuthSessionRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

import com.example.mytuition.core.data.local.TokenManager

class SplashViewModel(
    private val authRepository: AuthRepository,
    private val tokenManager: TokenManager? = null,
    private val authSessionRepository: AuthSessionRepository? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow<SplashState>(SplashState.Loading)
    val uiState: StateFlow<SplashState> = _uiState.asStateFlow()

    init {
        checkSession()
    }

    private fun checkSession() {
        viewModelScope.launch {
            val session = authSessionRepository?.getCurrentSession()
            val legacySession = if (session == null) authRepository.getCurrentSession() else null
            val role = session?.role ?: legacySession?.role
            if (role != null) {
                val biometricEnabled = authSessionRepository?.isBiometricEnabled() == true
                _uiState.value = if (biometricEnabled) {
                    SplashState.NavigateToBiometricUnlock(role)
                } else {
                    SplashState.NavigateToHome(role)
                }
            } else {
                val onboardingCompleted = tokenManager?.isOnboardingCompletedSync() ?: true
                if (onboardingCompleted) {
                    _uiState.value = SplashState.NavigateToLogin
                } else {
                    _uiState.value = SplashState.NavigateToOnboarding
                }
            }
        }
    }

    companion object {
        fun provideFactory(
            authRepository: AuthRepository,
            tokenManager: TokenManager? = null,
            authSessionRepository: AuthSessionRepository? = null
        ): ViewModelProvider.Factory = 
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return SplashViewModel(authRepository, tokenManager, authSessionRepository) as T
                }
            }
    }
}

sealed interface SplashState {
    object Loading : SplashState
    data class NavigateToHome(val role: com.example.mytuition.core.domain.model.UserRole = com.example.mytuition.core.domain.model.UserRole.STUDENT) : SplashState
    data class NavigateToBiometricUnlock(val role: com.example.mytuition.core.domain.model.UserRole) : SplashState
    object NavigateToLogin : SplashState
    object NavigateToOnboarding : SplashState
}
