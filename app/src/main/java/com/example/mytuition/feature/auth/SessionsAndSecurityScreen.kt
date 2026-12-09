package com.example.mytuition.feature.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.mytuition.core.designsystem.MyTuitionColors
import com.example.mytuition.core.designsystem.MyTuitionTypography
import com.example.mytuition.core.di.AppContainer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Sessions & security screen: every device signed in to this account, a
 * biometric unlock toggle, and a "log out of all devices" action behind a
 * confirmation dialog.
 *
 * @param onBack Back navigation.
 * @param onLoggedOut Called after logout-everywhere succeeds so the caller
 *  can navigate to Login.
 *
 * NOTE (follow-up): this screen is registered in the nav graph but is not yet
 * linked from Profile — profile-linking is a separate follow-up task.
 */
@Composable
fun SessionsAndSecurityScreen(
    onBack: () -> Unit,
    onLoggedOut: () -> Unit,
    viewModel: SessionsAndSecurityViewModel = viewModel(
        factory = SessionsAndSecurityViewModel.provideFactory(AppContainer.authSessionRepository)
    )
) {
    AuthScreenSecurity()

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val isMutating by viewModel.isMutating.collectAsStateWithLifecycle()
    val loggedOut by viewModel.loggedOutEverywhere.collectAsStateWithLifecycle()
    val revokingIds by viewModel.revokingDeviceIds.collectAsStateWithLifecycle()

    var showLogoutDialog by remember { mutableStateOf(false) }

    LaunchedEffect(loggedOut) {
        if (loggedOut) onLoggedOut()
    }

    AuthScaffold(
        title = "Security",
        onBack = onBack,
        screenTitle = "Sessions & Security",
        subtitle = "Manage where you're signed in"
    ) {
        when (val s = state) {
            is SessionsUiState.Loading -> {
                Spacer(modifier = Modifier.height(32.dp))
                CircularProgressIndicator(
                    color = MyTuitionColors.PrimaryPurple,
                    modifier = Modifier.size(32.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Loading your sessions...",
                    style = MyTuitionTypography.BodyMedium.copy(
                        fontSize = 15.sp,
                        color = MyTuitionColors.TextSecondary
                    )
                )
            }

            is SessionsUiState.Error -> {
                AuthErrorText(text = s.message)
                Spacer(modifier = Modifier.height(16.dp))
                AuthLoadingButton(text = "Retry", onClick = viewModel::load)
            }

            is SessionsUiState.Loaded -> {
                // --- Biometric toggle ---
                SectionTitle(text = "Biometric unlock")
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xFFF1F0F5))
                        .border(2.dp, Color(0xFFE8E6F0), RoundedCornerShape(20.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Fingerprint,
                        contentDescription = null,
                        tint = MyTuitionColors.PrimaryPurple,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Unlock with biometrics",
                            style = MyTuitionTypography.LabelLarge.copy(
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF221A44)
                            )
                        )
                        Text(
                            text = "Fingerprint or face on this device",
                            style = MyTuitionTypography.LabelMedium.copy(
                                fontSize = 13.sp,
                                color = MyTuitionColors.TextSecondary
                            )
                        )
                    }
                    Switch(
                        checked = s.biometricEnabled,
                        onCheckedChange = viewModel::setBiometricEnabled,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = MyTuitionColors.PrimaryPurple,
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = Color(0xFFD8D4E6)
                        )
                    )
                }

                Spacer(modifier = Modifier.height(24.dp))

                // --- Known sessions ---
                SectionTitle(text = "Signed-in devices")
                Spacer(modifier = Modifier.height(8.dp))

                val otherSessions = s.sessions.filter { !it.isCurrent }
                if (s.sessions.isEmpty()) {
                    EmptySessionsCard()
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        s.sessions.forEach { session ->
                            SessionRow(
                                session = session,
                                isRevoking = session.deviceId in revokingIds,
                                onRevoke = { viewModel.revokeSession(session.deviceId) }
                            )
                        }
                    }
                    if (otherSessions.isEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "No other sessions — only this device is signed in.",
                            style = MyTuitionTypography.LabelMedium.copy(
                                fontSize = 13.sp,
                                color = MyTuitionColors.TextTertiary
                            ),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                Spacer(modifier = Modifier.height(28.dp))

                AuthLoadingButton(
                    text = "Log Out of All Devices",
                    loading = isMutating,
                    onClick = { showLogoutDialog = true }
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "This signs you out everywhere, including this device.",
                    style = MyTuitionTypography.LabelMedium.copy(
                        fontSize = 13.sp,
                        color = MyTuitionColors.TextTertiary
                    ),
                    textAlign = TextAlign.Center
                )
            }
        }
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = {
                Text(
                    text = "Log out everywhere?",
                    style = MyTuitionTypography.TitleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF221A44)
                    )
                )
            },
            text = {
                Text(
                    text = "Every device signed in to this account will be signed out, including this one. You'll need to sign in again.",
                    style = MyTuitionTypography.BodyMedium.copy(
                        fontSize = 15.sp,
                        color = MyTuitionColors.TextSecondary
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showLogoutDialog = false
                    viewModel.logoutEverywhere()
                }) {
                    Text(
                        text = "Log out everywhere",
                        color = MyTuitionColors.StatusRed,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) {
                    Text(text = "Cancel", color = MyTuitionColors.PrimaryPurple)
                }
            }
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MyTuitionTypography.LabelLarge.copy(
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF221A44)
        ),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun EmptySessionsCard() {
    val shape = RoundedCornerShape(20.dp)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color(0xFFF1F0F5))
            .border(2.dp, Color(0xFFE8E6F0), shape)
            .padding(vertical = 24.dp, horizontal = 16.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Devices,
            contentDescription = null,
            tint = MyTuitionColors.TextTertiary,
            modifier = Modifier.size(40.dp)
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "No sessions found",
            style = MyTuitionTypography.LabelLarge.copy(
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF221A44)
            )
        )
        Text(
            text = "We couldn't find any signed-in devices.",
            style = MyTuitionTypography.LabelMedium.copy(
                fontSize = 13.sp,
                color = MyTuitionColors.TextSecondary
            ),
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun SessionRow(
    session: KnownSession,
    isRevoking: Boolean,
    onRevoke: () -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color.White)
            .border(2.dp, Color(0xFFE8E6F0), shape)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.PhoneAndroid,
            contentDescription = null,
            tint = MyTuitionColors.PrimaryPurple,
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = session.deviceLabel,
                    style = MyTuitionTypography.LabelLarge.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF221A44)
                    ),
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (session.isCurrent) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "This device",
                        style = MyTuitionTypography.LabelSmall.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(MyTuitionColors.PrimaryPurple)
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
            Text(
                text = "Last active ${formatLastActive(session.lastActiveMillis)}",
                style = MyTuitionTypography.LabelMedium.copy(
                    fontSize = 13.sp,
                    color = MyTuitionColors.TextSecondary
                )
            )
        }
        if (!session.isCurrent) {
            Spacer(modifier = Modifier.width(8.dp))
            if (isRevoking) {
                CircularProgressIndicator(
                    color = MyTuitionColors.PrimaryPurple,
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp
                )
            } else {
                TextButton(onClick = onRevoke) {
                    Text(
                        text = "Revoke",
                        color = MyTuitionColors.StatusRed,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp
                    )
                }
            }
        }
    }
}

/** Human-readable "last active" time, e.g. "12 Dec 2026, 10:24". */
private fun formatLastActive(millis: Long): String {
    if (millis <= 0L) return "unknown"
    val format = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault())
    return format.format(Date(millis))
}
