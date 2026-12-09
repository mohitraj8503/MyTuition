package com.example.mytuition.feature.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.mytuition.core.designsystem.MyTuitionColors
import com.example.mytuition.core.designsystem.MyTuitionTypography
import com.example.mytuition.core.di.AppContainer
import com.example.mytuition.core.domain.model.UserRole

/**
 * Create-account screen: full name, email, password + confirm, optional phone
 * and a Student / Teacher role selector. Password strength is metered live and
 * every field shows its own inline validation error.
 *
 * @param onSignupSuccess Called with the verified email and the OTP request id
 *  once signup succeeds, so the caller can navigate to OTP verification.
 * @param onBack Back navigation.
 * @param onNavigateToLogin Link at the bottom for users who already have an account.
 */
@Composable
fun SignupScreen(
    onSignupSuccess: (email: String, otpId: String) -> Unit,
    onBack: () -> Unit,
    onNavigateToLogin: () -> Unit,
    viewModel: SignupViewModel = viewModel(
        factory = SignupViewModel.provideFactory(AppContainer.authSessionRepository)
    )
) {
    AuthScreenSecurity()

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val form by viewModel.form.collectAsStateWithLifecycle()
    val errors by viewModel.fieldErrors.collectAsStateWithLifecycle()

    var isPasswordVisible by remember { mutableStateOf(false) }
    var isConfirmVisible by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val isLoading = state is SignupUiState.Loading

    LaunchedEffect(state) {
        if (state is SignupUiState.Success) {
            val success = state as SignupUiState.Success
            onSignupSuccess(success.session.email, success.otpId)
            viewModel.resetState()
        }
    }

    val passwordScore = AuthValidators.passwordScore(form.password)

    AuthScaffold(
        title = "Sign up",
        onBack = onBack,
        screenTitle = "Create Account",
        subtitle = "Join MyTuition and start learning today"
    ) {
        ClayTextField(
            label = "Full name",
            value = form.name,
            onValueChange = viewModel::onNameChange,
            error = errors.name,
            enabled = !isLoading,
            leadingIcon = Icons.Rounded.Person,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Text,
                imeAction = ImeAction.Next
            )
        )
        Spacer(modifier = Modifier.height(14.dp))

        ClayTextField(
            label = "Email",
            value = form.email,
            onValueChange = viewModel::onEmailChange,
            error = errors.email,
            enabled = !isLoading,
            leadingIcon = Icons.Rounded.Email,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Next
            )
        )
        Spacer(modifier = Modifier.height(14.dp))

        ClayTextField(
            label = "Password",
            value = form.password,
            onValueChange = viewModel::onPasswordChange,
            error = errors.password,
            enabled = !isLoading,
            leadingIcon = Icons.Rounded.Lock,
            visualTransformation = if (isPasswordVisible) VisualTransformation.None
            else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Next
            ),
            trailingContent = {
                IconButton(
                    onClick = { isPasswordVisible = !isPasswordVisible },
                    modifier = Modifier.size(24.dp)
                ) {
                    Icon(
                        imageVector = if (isPasswordVisible) Icons.Rounded.VisibilityOff
                        else Icons.Rounded.Visibility,
                        contentDescription = if (isPasswordVisible) "Hide password" else "Show password",
                        tint = MyTuitionColors.TextTertiary
                    )
                }
            }
        )
        if (form.password.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            PasswordStrengthMeter(
                score = passwordScore,
                label = AuthValidators.passwordStrengthLabel(passwordScore)
            )
        }
        Spacer(modifier = Modifier.height(14.dp))

        ClayTextField(
            label = "Confirm password",
            value = form.confirmPassword,
            onValueChange = viewModel::onConfirmPasswordChange,
            error = errors.confirmPassword,
            enabled = !isLoading,
            leadingIcon = Icons.Rounded.Lock,
            visualTransformation = if (isConfirmVisible) VisualTransformation.None
            else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Next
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
        Spacer(modifier = Modifier.height(14.dp))

        ClayTextField(
            label = "Phone (optional)",
            value = form.phone,
            onValueChange = viewModel::onPhoneChange,
            error = errors.phone,
            enabled = !isLoading,
            leadingIcon = Icons.Rounded.Phone,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Phone,
                imeAction = ImeAction.Done
            )
        )
        Spacer(modifier = Modifier.height(18.dp))

        // Role selector: Student / Teacher pills.
        Text(
            text = "I am a",
            style = MyTuitionTypography.LabelMedium.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF221A44)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, bottom = 6.dp)
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            RolePill(
                label = "Student",
                selected = form.role == UserRole.STUDENT,
                onClick = { viewModel.onRoleChange(UserRole.STUDENT) },
                enabled = !isLoading,
                modifier = Modifier.weight(1f)
            )
            RolePill(
                label = "Teacher",
                selected = form.role == UserRole.TEACHER,
                onClick = { viewModel.onRoleChange(UserRole.TEACHER) },
                enabled = !isLoading,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(modifier = Modifier.height(20.dp))

        if (state is SignupUiState.Error) {
            AuthErrorText(text = (state as SignupUiState.Error).message)
            Spacer(modifier = Modifier.height(12.dp))
        }

        AuthLoadingButton(
            text = "Create Account",
            loading = isLoading,
            onClick = {
                focusManager.clearFocus()
                viewModel.signUp()
            }
        )
        Spacer(modifier = Modifier.height(18.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Text(
                text = "Already have an account? ",
                style = MyTuitionTypography.BodyMedium.copy(
                    fontSize = 15.sp,
                    color = Color(0xFF6E6A8F)
                )
            )
            Text(
                text = "Log in",
                style = MyTuitionTypography.BodyMedium.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MyTuitionColors.PrimaryPurple
                ),
                modifier = Modifier
                    .clickable(enabled = !isLoading) { onNavigateToLogin() }
                    .padding(vertical = 4.dp)
            )
        }
    }
}

/** Single selectable role pill used by the signup role selector. */
@Composable
private fun RolePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = modifier
            .height(48.dp)
            .clip(shape)
            .background(
                if (selected) MyTuitionColors.PrimaryPurpleGhost else Color(0xFFF1F0F5)
            )
            .border(
                2.dp,
                if (selected) MyTuitionColors.PrimaryPurple else Color(0xFFE8E6F0),
                shape
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MyTuitionTypography.LabelLarge.copy(
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = if (selected) MyTuitionColors.PrimaryPurple else Color(0xFF6E6A8F)
            )
        )
    }
}
