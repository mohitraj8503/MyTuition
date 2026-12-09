package com.example.mytuition.feature.auth

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.mytuition.core.designsystem.MyTuitionColors
import com.example.mytuition.core.di.AppContainer

/**
 * Reset-password screen: new password + confirm, with a live strength meter.
 * The reset token normally arrives from the email deep link ([token] nav arg);
 * when it is absent the screen shows a manual token field instead.
 *
 * @param token Reset token from the email link, or null when the user must
 *  paste/type the code from the email themselves.
 * @param onResetSuccess Called once the password is changed so the caller can
 *  navigate back to Login.
 * @param onBack Back navigation.
 */
@Composable
fun ResetPasswordScreen(
    token: String?,
    onResetSuccess: () -> Unit,
    onBack: () -> Unit,
    viewModel: ResetPasswordViewModel = viewModel(
        factory = ResetPasswordViewModel.provideFactory(
            AppContainer.authSessionRepository, token
        )
    )
) {
    AuthScreenSecurity()

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val newPassword by viewModel.newPassword.collectAsStateWithLifecycle()
    val confirmPassword by viewModel.confirmPassword.collectAsStateWithLifecycle()
    val manualToken by viewModel.manualToken.collectAsStateWithLifecycle()
    val passwordError by viewModel.passwordError.collectAsStateWithLifecycle()
    val confirmError by viewModel.confirmError.collectAsStateWithLifecycle()
    val tokenError by viewModel.tokenError.collectAsStateWithLifecycle()

    var isNewVisible by remember { mutableStateOf(false) }
    var isConfirmVisible by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val isLoading = state is ResetPasswordUiState.Loading

    LaunchedEffect(state) {
        if (state is ResetPasswordUiState.Success) {
            onResetSuccess()
            viewModel.resetState()
        }
    }

    val passwordScore = AuthValidators.passwordScore(newPassword)

    AuthScaffold(
        title = "Reset password",
        onBack = onBack,
        screenTitle = "Set a New Password",
        subtitle = "Choose a strong password for your account"
    ) {
        if (!viewModel.hasNavToken) {
            ClayTextField(
                label = "Reset code from email",
                value = manualToken,
                onValueChange = viewModel::onManualTokenChange,
                error = tokenError,
                enabled = !isLoading,
                leadingIcon = Icons.Rounded.Key,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Next
                )
            )
            Spacer(modifier = Modifier.height(14.dp))
        }

        ClayTextField(
            label = "New password",
            value = newPassword,
            onValueChange = viewModel::onNewPasswordChange,
            error = passwordError,
            enabled = !isLoading,
            leadingIcon = Icons.Rounded.Lock,
            visualTransformation = if (isNewVisible) VisualTransformation.None
            else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Next
            ),
            trailingContent = {
                IconButton(
                    onClick = { isNewVisible = !isNewVisible },
                    modifier = Modifier.size(24.dp)
                ) {
                    Icon(
                        imageVector = if (isNewVisible) Icons.Rounded.VisibilityOff
                        else Icons.Rounded.Visibility,
                        contentDescription = if (isNewVisible) "Hide password" else "Show password",
                        tint = MyTuitionColors.TextTertiary
                    )
                }
            }
        )
        if (newPassword.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            PasswordStrengthMeter(
                score = passwordScore,
                label = AuthValidators.passwordStrengthLabel(passwordScore)
            )
        }
        Spacer(modifier = Modifier.height(14.dp))

        ClayTextField(
            label = "Confirm new password",
            value = confirmPassword,
            onValueChange = viewModel::onConfirmPasswordChange,
            error = confirmError,
            enabled = !isLoading,
            leadingIcon = Icons.Rounded.Lock,
            visualTransformation = if (isConfirmVisible) VisualTransformation.None
            else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done
            ),
            trailingContent = {
                IconButton(
                    onClick = { isConfirmVisible = !isConfirmVisible },
                    modifier = Modifier.size(24.dp)
                ) {
                    Icon(
                        imageVector = if (isConfirmVisible) Icons.Rounded.VisibilityOff
                        else Icons.Rounded.Visibility,
                        contentDescription = if (isConfirmVisible) "Hide password" else "Show password",
                        tint = MyTuitionColors.TextTertiary
                    )
                }
            }
        )
        Spacer(modifier = Modifier.height(20.dp))

        if (state is ResetPasswordUiState.Error) {
            AuthErrorText(text = (state as ResetPasswordUiState.Error).message)
            Spacer(modifier = Modifier.height(12.dp))
        }

        AuthLoadingButton(
            text = "Reset Password",
            loading = isLoading,
            onClick = {
                focusManager.clearFocus()
                viewModel.confirmReset()
            }
        )
    }
}
