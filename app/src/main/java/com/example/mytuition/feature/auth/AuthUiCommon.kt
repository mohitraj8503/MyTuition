package com.example.mytuition.feature.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mytuition.core.designsystem.MyTuitionColors
import com.example.mytuition.core.designsystem.MyTuitionTypography
import com.example.mytuition.core.designsystem.components.BackHeader

/**
 * Shared validation rules for the auth flow.
 *
 * Password rule (shared with signup / reset): at least 8 characters and must
 * contain an upper-case letter, a lower-case letter, a digit and a special
 * character. [passwordScore] returns 0..4 so the strength meter can render live.
 */
object AuthValidators {

    private val EMAIL_REGEX = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\$")

    /** True when [email] looks like a deliverable email address. */
    fun isValidEmail(email: String): Boolean = EMAIL_REGEX.matches(email.trim())

    /**
     * Password strength score, 0..4:
     * 1 point each for length >= 8, an upper-case letter, a lower-case letter,
     * a digit, and a special character — capped at 4 so a fully valid password
     * still reads as "Strong" rather than overflowing the meter.
     */
    fun passwordScore(password: String): Int {
        var score = 0
        if (password.length >= 8) score++
        if (password.any { it.isUpperCase() }) score++
        if (password.any { it.isLowerCase() }) score++
        if (password.any { it.isDigit() }) score++
        if (password.any { !it.isLetterOrDigit() }) score++
        return score.coerceAtMost(4)
    }

    /** True when [password] satisfies the full strength policy. */
    fun isValidPassword(password: String): Boolean =
        password.length >= 8 &&
            password.any { it.isUpperCase() } &&
            password.any { it.isLowerCase() } &&
            password.any { it.isDigit() } &&
            password.any { !it.isLetterOrDigit() }

    /** Human-readable label for a [passwordScore] value. */
    fun passwordStrengthLabel(score: Int): String = when (score) {
        0, 1 -> "Weak"
        2 -> "Fair"
        3 -> "Good"
        else -> "Strong"
    }

    /** Returns an error string for [name], or null when it is valid. */
    fun nameError(name: String): String? = when {
        name.trim().length < 2 -> "Please enter your full name"
        else -> null
    }

    /** Returns an error string for [email], or null when it is valid. */
    fun emailError(email: String): String? = when {
        email.isBlank() -> "Please enter your email"
        !isValidEmail(email) -> "Please enter a valid email address"
        else -> null
    }

    /** Returns an error string for [password], or null when it is valid. */
    fun passwordError(password: String): String? = when {
        password.isBlank() -> "Please enter a password"
        !isValidPassword(password) ->
            "Use 8+ characters with upper & lower case, a number and a symbol"
        else -> null
    }

    /** Returns an error string when [confirm] does not match [password]. */
    fun confirmPasswordError(password: String, confirm: String): String? = when {
        confirm.isBlank() -> "Please confirm your password"
        confirm != password -> "Passwords do not match"
        else -> null
    }

    /**
     * Returns an error string for an optional [phone], or null when it is
     * blank (optional) or a valid 10-digit Indian mobile starting with 6–9.
     * An optional `+91` / `91` country code is accepted, mirroring the
     * repository-side rule so the error shows inline, before submit.
     */
    fun phoneError(phone: String?): String? {
        if (phone.isNullOrBlank()) return null
        var digits = phone.filter { it.isDigit() }
        // Strip an optional 91 country code (+91 becomes "91" after filtering).
        if (digits.startsWith("91") && digits.length == 12) digits = digits.substring(2)
        return if (Regex("^[6-9][0-9]{9}$").matches(digits)) null
        else "Please enter a valid 10-digit mobile number"
    }
}

/**
 * Screen-level hardening for auth screens: while the calling screen is
 * composed, the hosting Activity's window gets [WindowManager.LayoutParams.FLAG_SECURE]
 * (blocks screenshots and recent-apps thumbnails) and the root view gets
 * `filterTouchesWhenObscured = true` (blocks tapjacking — taps that arrive
 * through an overlay window are dropped). Both are undone on dispose, so
 * the protection is scoped to auth screens only and never leaks into the
 * rest of the app. Call this as the first statement of an auth screen.
 *
 * Deliberately NOT set globally (e.g. in MainActivity): FLAG_SECURE on
 * every screen would also block legitimate screenshots/sharing elsewhere.
 */
@Composable
fun AuthScreenSecurity() {
    val activity = LocalContext.current.findActivity()
    DisposableEffect(activity) {
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val decorView = window?.decorView
        val previousFilter = decorView?.filterTouchesWhenObscured
        decorView?.filterTouchesWhenObscured = true
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            if (previousFilter != null) decorView?.filterTouchesWhenObscured = previousFilter
        }
    }
}

/** Walks up [ContextWrapper]s to the hosting [Activity], or null. */
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Shared auth scaffold matching the login look: soft pastel background,
 * a [BackHeader] on top and a white clay card (40dp top radius) holding the
 * form content. Content scrolls so small screens and open keyboards never clip.
 *
 * @param title Header title shown in the back header.
 * @param subtitle Subtitle rendered under the screen title inside the card.
 * @param screenTitle Title rendered inside the card (defaults to [title]).
 * @param onBack Back navigation; null hides the back affordance.
 */
@Composable
fun AuthScaffold(
    title: String,
    onBack: (() -> Unit)?,
    subtitle: String,
    screenTitle: String = title,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF4F6FA))
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (onBack != null) {
                BackHeader(title = title, onBackClick = onBack)
            } else {
                Spacer(modifier = Modifier.height(48.dp))
            }

            val cardShape = RoundedCornerShape(topStart = 40.dp, topEnd = 40.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(cardShape)
                    .background(Color.White)
                    .border(2.dp, Color(0xFFEFE9FF), cardShape)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 26.dp)
                        .padding(top = 32.dp, bottom = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = screenTitle,
                        style = MyTuitionTypography.HeadlineLarge.copy(
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF221A44)
                        )
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = subtitle,
                        style = MyTuitionTypography.BodyMedium.copy(
                            fontSize = 15.sp,
                            color = Color(0xFF6E6A8F)
                        )
                    )
                    Spacer(modifier = Modifier.height(22.dp))
                    content()
                }
            }
        }
    }
}

/**
 * Clay inset text field styled like the login fields: rounded 20dp container,
 * light grey background that turns lavender on focus, optional leading icon,
 * optional trailing content (e.g. password visibility toggle), and an inline
 * red error line under the field.
 */
@Composable
fun ClayTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    trailingContent: @Composable (() -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    singleLine: Boolean = true
) {
    var isFocused by remember { mutableStateOf(false) }
    val corner = RoundedCornerShape(20.dp)
    val bg = if (isFocused) Color(0xFFF5F2FF) else Color(0xFFF1F0F5)
    val border = when {
        error != null -> MyTuitionColors.StatusRed
        isFocused -> MyTuitionColors.PrimaryPurple
        else -> Color(0xFFE8E6F0)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MyTuitionTypography.LabelMedium.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF221A44)
            ),
            modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(corner)
                .background(bg)
                .border(2.dp, border, corner)
                .padding(vertical = 14.dp, horizontal = 18.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (leadingIcon != null) {
                    androidx.compose.material3.Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = if (isFocused) MyTuitionColors.PrimaryPurple else MyTuitionColors.TextTertiary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                }
                Box(modifier = Modifier.weight(1f)) {
                    if (value.isEmpty()) {
                        Text(
                            text = label,
                            style = MyTuitionTypography.BodyMedium.copy(
                                fontSize = 15.sp,
                                color = MyTuitionColors.TextTertiary
                            )
                        )
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        enabled = enabled,
                        singleLine = singleLine,
                        visualTransformation = visualTransformation,
                        textStyle = TextStyle(
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF221A44)
                        ),
                        keyboardOptions = keyboardOptions,
                        keyboardActions = keyboardActions,
                        cursorBrush = SolidColor(MyTuitionColors.PrimaryPurple),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { isFocused = it.isFocused }
                    )
                }
                if (trailingContent != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    trailingContent()
                }
            }
        }
        if (error != null) {
            Spacer(modifier = Modifier.height(6.dp))
            AuthErrorText(text = error)
        }
    }
}

/**
 * Live password-strength meter: four segments that fill left-to-right as the
 * [score] (0..4) grows, plus a text label ("Weak" / "Fair" / "Good" / "Strong").
 */
@Composable
fun PasswordStrengthMeter(
    score: Int,
    label: String,
    modifier: Modifier = Modifier
) {
    val segmentColors = listOf(
        MyTuitionColors.StatusRed,
        MyTuitionColors.StatusOrange,
        MyTuitionColors.StatusAmber,
        MyTuitionColors.StatusGreen
    )
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            for (i in 0 until 4) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(
                            if (i < score) segmentColors[i] else Color(0xFFE8E6F0)
                        )
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Password strength: $label",
            style = MyTuitionTypography.LabelMedium.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = if (score <= 1) MyTuitionColors.StatusRed else MyTuitionColors.TextSecondary
            )
        )
    }
}

/** Inline red error text, 13sp, matching the login screen's error style. */
@Composable
fun AuthErrorText(
    text: String,
    modifier: Modifier = Modifier
) {
    Text(
        text = text,
        color = MyTuitionColors.StatusRed,
        style = MyTuitionTypography.LabelMedium.copy(
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        ),
        modifier = modifier.fillMaxWidth()
    )
}

/**
 * Purple pill primary button (56dp, 28dp radius) with an in-button spinner
 * while [loading] is true. Disabled while loading so double taps cannot
 * fire duplicate auth requests.
 */
@Composable
fun AuthLoadingButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    enabled: Boolean = true
) {
    val shape = RoundedCornerShape(28.dp)
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(shape)
            .background(
                if (enabled && !loading) MyTuitionColors.PrimaryPurple
                else MyTuitionColors.PrimaryPurple.copy(alpha = 0.55f)
            )
            .border(2.dp, Color(0xFF5538CC), shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled && !loading,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        if (loading) {
            CircularProgressIndicator(
                color = Color.White,
                modifier = Modifier.size(24.dp),
                strokeWidth = 2.5.dp
            )
        } else {
            Text(
                text = text,
                style = MyTuitionTypography.LabelLarge.copy(
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            )
        }
    }
}
