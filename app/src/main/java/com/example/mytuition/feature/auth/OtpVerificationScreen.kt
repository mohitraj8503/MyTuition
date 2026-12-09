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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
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
 * 6-box OTP verification screen. One digit per box; typing auto-advances and
 * the code is verified automatically once all 6 digits are entered. The
 * resend button is gated by a 60s countdown from the ViewModel.
 *
 * @param email The email the code was sent to (shown in the subtitle).
 * @param otpId The OTP request id from signup / requestOtp, passed to verify.
 * @param onOtpSuccess Called with the verified session's role so the caller
 *  can navigate to the role-appropriate Home.
 * @param onBack Back navigation.
 */
@Composable
fun OtpVerificationScreen(
    email: String,
    otpId: String,
    onOtpSuccess: (UserRole) -> Unit,
    onBack: () -> Unit,
    viewModel: OtpVerificationViewModel = viewModel(
        factory = OtpVerificationViewModel.provideFactory(
            AppContainer.authSessionRepository, email, otpId,
            LocalContext.current.applicationContext
        )
    )
) {
    AuthScreenSecurity()

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val code by viewModel.code.collectAsStateWithLifecycle()
    val countdown by viewModel.resendCountdown.collectAsStateWithLifecycle()
    val lockoutSeconds by viewModel.lockoutRemainingSeconds.collectAsStateWithLifecycle()

    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    val isVerifying = state is OtpUiState.Verifying
    val isResending = state is OtpUiState.Resending
    val isLockedOut = lockoutSeconds > 0

    LaunchedEffect(state) {
        if (state is OtpUiState.Success) {
            val session = (state as OtpUiState.Success).session
            onOtpSuccess(session.role)
            viewModel.resetState()
        }
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    AuthScaffold(
        title = "Verify code",
        onBack = onBack,
        screenTitle = "Enter the Code",
        subtitle = "We sent a 6-digit code to $email"
    ) {
        // Hidden single text field drives the six visible boxes: one field
        // keeps keyboard/backspace behaviour correct across all boxes.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester),
            contentAlignment = Alignment.Center
        ) {
            BasicTextField(
                value = code,
                onValueChange = viewModel::onCodeChange,
                enabled = !isVerifying && !isLockedOut,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                cursorBrush = SolidColor(Color.Transparent),
                textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
                modifier = Modifier
                    .size(1.dp)
                    .focusRequester(focusRequester)
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.clickable { focusRequester.requestFocus() }
            ) {
                for (i in 0 until 6) {
                    val digit = code.getOrNull(i)?.toString() ?: ""
                    val isActive = code.length == i
                    val boxShape = RoundedCornerShape(14.dp)
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(boxShape)
                            .background(if (isActive) Color(0xFFF5F2FF) else Color(0xFFF1F0F5))
                            .border(
                                2.dp,
                                if (isActive) MyTuitionColors.PrimaryPurple else Color(0xFFE8E6F0),
                                boxShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = digit,
                            style = MyTuitionTypography.HeadlineSmall.copy(
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF221A44)
                            ),
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Lockout message takes precedence over a generic error: when the
        // user returns to an already-locked-out screen the ViewModel state
        // is Idle, so without this the disabled UI would have no explanation.
        if (isLockedOut) {
            AuthErrorText(
                text = "Too many attempts. Try again in ${OtpManager.formatRemaining(lockoutSeconds)}."
            )
            Spacer(modifier = Modifier.height(12.dp))
        } else if (state is OtpUiState.Error) {
            AuthErrorText(text = (state as OtpUiState.Error).message)
            Spacer(modifier = Modifier.height(12.dp))
        }

        AuthLoadingButton(
            text = "Verify",
            loading = isVerifying,
            enabled = code.length == 6 && !isLockedOut,
            onClick = {
                focusManager.clearFocus()
                viewModel.verify()
            }
        )
        Spacer(modifier = Modifier.height(20.dp))

        // Resend with countdown.
        if (countdown > 0) {
            Text(
                text = "Resend code in ${countdown}s",
                style = MyTuitionTypography.LabelMedium.copy(
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MyTuitionColors.TextTertiary
                )
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Didn't get the code? ",
                    style = MyTuitionTypography.BodyMedium.copy(
                        fontSize = 15.sp,
                        color = Color(0xFF6E6A8F)
                    )
                )
                Text(
                    text = if (isResending) "Sending..." else "Resend",
                    style = MyTuitionTypography.BodyMedium.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MyTuitionColors.PrimaryPurple
                    ),
                    modifier = Modifier.clickable(enabled = !isResending && !isLockedOut) {
                        viewModel.resend()
                    }
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Tip: the code may take a few seconds to arrive. Check your spam folder too.",
            style = MyTuitionTypography.LabelMedium.copy(
                fontSize = 13.sp,
                color = MyTuitionColors.TextTertiary
            ),
            textAlign = TextAlign.Center
        )
    }
}
