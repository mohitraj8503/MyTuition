package com.example.mytuition.feature.auth

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.MarkEmailRead
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.mytuition.core.designsystem.MyTuitionColors
import com.example.mytuition.core.designsystem.MyTuitionTypography
import com.example.mytuition.core.di.AppContainer

/**
 * Forgot-password screen: one email field, then a generic "check your email"
 * success state that never reveals whether the address is registered.
 *
 * @param onBack Back navigation.
 * @param onNavigateToLogin Shown on the success state so the user can return
 *  to login after following the reset link.
 */
@Composable
fun ForgotPasswordScreen(
    onBack: () -> Unit,
    onNavigateToLogin: () -> Unit,
    viewModel: ForgotPasswordViewModel = viewModel(
        factory = ForgotPasswordViewModel.provideFactory(AppContainer.authSessionRepository)
    )
) {
    AuthScreenSecurity()

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val email by viewModel.email.collectAsStateWithLifecycle()
    val emailError by viewModel.emailError.collectAsStateWithLifecycle()

    val focusManager = LocalFocusManager.current
    val isLoading = state is ForgotPasswordUiState.Loading
    val emailSent = state is ForgotPasswordUiState.EmailSent

    AuthScaffold(
        title = "Forgot password",
        onBack = onBack,
        screenTitle = if (emailSent) "Check Your Email" else "Forgot Password?",
        subtitle = if (emailSent) {
            "If an account exists for $email, a password reset link is on its way."
        } else {
            "Enter your email and we'll send you a link to reset your password"
        }
    ) {
        if (emailSent) {
            Icon(
                imageVector = Icons.Rounded.MarkEmailRead,
                contentDescription = null,
                tint = MyTuitionColors.PrimaryPurple,
                modifier = Modifier.size(72.dp)
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "Didn't get the email? Check your spam folder, or wait a few minutes and try again.",
                style = MyTuitionTypography.BodyMedium.copy(
                    fontSize = 15.sp,
                    color = MyTuitionColors.TextSecondary
                ),
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(24.dp))
            AuthLoadingButton(
                text = "Back to Login",
                onClick = onNavigateToLogin
            )
        } else {
            ClayTextField(
                label = "Email",
                value = email,
                onValueChange = viewModel::onEmailChange,
                error = emailError,
                enabled = !isLoading,
                leadingIcon = Icons.Rounded.Email,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Done
                )
            )
            Spacer(modifier = Modifier.height(20.dp))

            if (state is ForgotPasswordUiState.Error) {
                AuthErrorText(text = (state as ForgotPasswordUiState.Error).message)
                Spacer(modifier = Modifier.height(12.dp))
            }

            AuthLoadingButton(
                text = "Send Reset Link",
                loading = isLoading,
                onClick = {
                    focusManager.clearFocus()
                    viewModel.requestReset()
                }
            )
        }
    }
}
