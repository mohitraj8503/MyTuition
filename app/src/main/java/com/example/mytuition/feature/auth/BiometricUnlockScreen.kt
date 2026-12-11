package com.example.mytuition.feature.auth

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.mytuition.core.designsystem.MyTuitionColors
import com.example.mytuition.core.designsystem.MyTuitionTypography
import com.example.mytuition.core.di.AppContainer
import com.example.mytuition.core.domain.model.UserRole

/**
 * Biometric unlock screen, shown when biometric unlock is enabled and a
 * session already exists. The user taps to bring up the system prompt; on
 * success the caller navigates to the role-appropriate Home.
 *
 * @param onUnlockSuccess Called with the session's role after a successful
 *  biometric authentication.
 * @param onUsePasswordFallback "Use password instead" — navigates to Login.
 * @param onBack Back navigation (same destination as the password fallback).
 */
@Composable
fun BiometricUnlockScreen(
    onUnlockSuccess: (UserRole) -> Unit,
    onUsePasswordFallback: () -> Unit,
    onBack: () -> Unit,
    viewModel: BiometricUnlockViewModel = viewModel(
        factory = BiometricUnlockViewModel.provideFactory(AppContainer.authSessionRepository)
    )
) {
    AuthScreenSecurity()

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? Activity

    LaunchedEffect(Unit) {
        viewModel.checkAvailability(context)
    }

    LaunchedEffect(state) {
        if (state is BiometricUiState.Success) {
            onUnlockSuccess((state as BiometricUiState.Success).role)
            viewModel.resetState()
        }
    }

    val isUnavailable = state is BiometricUiState.Unavailable
    val isAuthenticating = state is BiometricUiState.Authenticating

    AuthScaffold(
        title = "Unlock",
        onBack = onBack,
        screenTitle = "Welcome Back",
        subtitle = if (isUnavailable) {
            "Biometric unlock isn't set up on this device"
        } else {
            "Unlock MyTuition with your fingerprint or face"
        }
    ) {
        // Big fingerprint medallion.
        val medallionShape = CircleShape
        Box(
            modifier = Modifier
                .size(120.dp)
                .clip(medallionShape)
                .background(MyTuitionColors.PrimaryPurpleGhost)
                .border(2.dp, Color(0xFFEFE9FF), medallionShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Fingerprint,
                contentDescription = "Fingerprint",
                tint = MyTuitionColors.PrimaryPurple,
                modifier = Modifier.size(64.dp)
            )
        }
        Spacer(modifier = Modifier.height(24.dp))

        if (isUnavailable) {
            Text(
                text = (state as BiometricUiState.Unavailable).reason,
                style = MyTuitionTypography.BodyMedium.copy(
                    fontSize = 15.sp,
                    color = MyTuitionColors.TextSecondary
                ),
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(24.dp))
            AuthLoadingButton(
                text = "Use Password Instead",
                onClick = onUsePasswordFallback
            )
        } else {
            if (state is BiometricUiState.Error) {
                AuthErrorText(text = (state as BiometricUiState.Error).message)
                Spacer(modifier = Modifier.height(12.dp))
            }

            AuthLoadingButton(
                text = "Unlock with Biometrics",
                loading = isAuthenticating,
                enabled = activity != null,
                onClick = { activity?.let { viewModel.authenticate(it) } }
            )
            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Use password instead",
                style = MyTuitionTypography.BodyMedium.copy(
                    fontSize = 15.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                    color = MyTuitionColors.PrimaryPurple
                ),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onUsePasswordFallback
                    )
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Your biometrics never leave this device — the system prompt verifies you locally.",
                style = MyTuitionTypography.LabelMedium.copy(
                    fontSize = 13.sp,
                    color = MyTuitionColors.TextTertiary
                ),
                textAlign = TextAlign.Center
            )
        }
    }
}
