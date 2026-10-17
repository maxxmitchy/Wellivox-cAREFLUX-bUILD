package com.example.ui.auth

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.auth.AuthRepository
import com.example.data.auth.AuthUser
import com.example.data.auth.PracticeMode
import com.example.ui.components.controls.CarefluxButton
import com.example.ui.components.controls.CarefluxSecondaryButton
import com.example.ui.components.operations.BannerType
import com.example.ui.components.operations.CarefluxBanner
import com.example.ui.theme.AppThemeManager
import com.example.ui.theme.CarefluxTheme
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class AuthMode {
    SIGN_IN,
    SIGN_UP,
    FORGOT_PASSWORD
}

/**
 * Careflux Authentication Screen
 * Separates identity creation (WHO ARE YOU) from pharmacy workspace setup (WHICH PHARMACY).
 * Includes clean Sign-In, Sign-Up (User Identity only), and Forgot Password recovery.
 */
@Composable
fun CarefluxAuthScreen(
    onAuthSuccess: (AuthUser) -> Unit,
    onShowOnboarding: (() -> Unit)? = null,
    authRepository: AuthRepository = remember { AuthRepository() },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var authMode by remember { mutableStateOf(AuthMode.SIGN_IN) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var fullName by remember { mutableStateOf("") }
    var phoneNumber by remember { mutableStateOf("") }
    var practiceMode by remember { mutableStateOf(PracticeMode.PHARMACY_TEAM) }
    var showPassword by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }

    // Banners for user-facing, accessible feedback
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var successMessage by remember { mutableStateOf<String?>(null) }

    // Email verification state
    var pendingVerificationUser by remember { mutableStateOf<AuthUser?>(null) }
    var pendingVerificationMessage by remember { mutableStateOf<String?>(null) }

    // Check if currentUser already has an active session
    LaunchedEffect(Unit) {
        val currentUser = authRepository.getCurrentUser()
        if (currentUser != null) {
            if (currentUser.isEmailVerified || isGoogleProvider(currentUser)) {
                onAuthSuccess(currentUser)
            } else {
                val reloadRes = authRepository.reloadUser()
                reloadRes.fold(
                    onSuccess = { refreshed ->
                        if (refreshed.isEmailVerified || isGoogleProvider(refreshed)) {
                            onAuthSuccess(refreshed)
                        } else {
                            pendingVerificationUser = refreshed
                        }
                    },
                    onFailure = {
                        pendingVerificationUser = currentUser
                    }
                )
            }
        }
    }

    // Google Sign-In setup
    val gso = remember {
        GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestIdToken(context.getString(R.string.default_web_client_id))
            .requestEmail()
            .build()
    }
    val googleSignInClient = remember { GoogleSignIn.getClient(context, gso) }

    val googleSignInLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (data != null) {
            isLoading = true
            errorMessage = null
            val task = GoogleSignIn.getSignedInAccountFromIntent(data)
            try {
                val account = task.getResult(ApiException::class.java)
                val idToken = account.idToken
                if (idToken != null) {
                    scope.launch {
                        val authResult = authRepository.signInWithGoogleIdToken(idToken)
                        isLoading = false
                        authResult.fold(
                            onSuccess = { user ->
                                onAuthSuccess(user)
                            },
                            onFailure = { ex ->
                                errorMessage = AuthErrorMapper.mapError(ex)
                            }
                        )
                    }
                } else {
                    isLoading = false
                    errorMessage = "Failed to retrieve Google credentials. Please retry."
                }
            } catch (e: Exception) {
                isLoading = false
                errorMessage = AuthErrorMapper.mapError(e)
            }
        }
    }

    if (pendingVerificationUser != null) {
        val user = pendingVerificationUser!!
        CarefluxEmailVerificationView(
            user = user,
            authRepository = authRepository,
            initialFeedbackMessage = pendingVerificationMessage,
            onVerified = { verifiedUser ->
                pendingVerificationUser = null
                pendingVerificationMessage = null
                onAuthSuccess(verifiedUser)
            },
            onCancel = {
                authRepository.signOut()
                pendingVerificationUser = null
                pendingVerificationMessage = null
            }
        )
        return
    }

    val isDark = AppThemeManager.isDark
    val scrollState = rememberScrollState()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(CarefluxTheme.colors.background)
            .padding(horizontal = CarefluxTheme.spacing.lg)
            .verticalScroll(scrollState),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = CarefluxTheme.spacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // App Branding
            Image(
                painter = painterResource(id = R.drawable.ic_careflux_logo),
                contentDescription = "Careflux Logo",
                modifier = Modifier
                    .size(60.dp)
                    .clip(CircleShape)
                    .clickable(
                        enabled = onShowOnboarding != null,
                        role = if (onShowOnboarding != null) Role.Button else null,
                        onClickLabel = if (onShowOnboarding != null) "View welcome onboarding" else null
                    ) {
                        onShowOnboarding?.invoke()
                    }
                    .testTag("auth_branding_logo")
            )
            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.sm))
            Text(
                text = "CarefluxRx",
                style = CarefluxTheme.typography.screenTitle,
                fontSize = 26.sp,
                fontWeight = FontWeight.Medium,
                color = CarefluxTheme.colors.onBackground
            )
            Text(
                text = "Pharmacy Operating System",
                style = CarefluxTheme.typography.metadata,
                color = CarefluxTheme.colors.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.lg))

            // Main Auth Card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("auth_card"),
                shape = CarefluxTheme.shapes.card,
                colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
                border = androidx.compose.foundation.BorderStroke(1.dp, CarefluxTheme.colors.outline)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(CarefluxTheme.spacing.xl),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Header text
                    val title = when (authMode) {
                        AuthMode.SIGN_IN -> "Sign In"
                        AuthMode.SIGN_UP -> "Create Account"
                        AuthMode.FORGOT_PASSWORD -> "Reset Password"
                    }
                    val subtitle = when (authMode) {
                        AuthMode.SIGN_IN -> "Access your Careflux workspace"
                        AuthMode.SIGN_UP -> "Create your professional Careflux account"
                        AuthMode.FORGOT_PASSWORD -> "We will send recovery instructions to your email"
                    }

                    Text(
                        text = title,
                        style = CarefluxTheme.typography.screenTitle,
                        color = CarefluxTheme.colors.onSurface
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = subtitle,
                        style = CarefluxTheme.typography.bodySecondary,
                        color = CarefluxTheme.colors.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(CarefluxTheme.spacing.md))

                    // Persistent Status Banners
                    if (!errorMessage.isNullOrBlank()) {
                        CarefluxBanner(
                            message = errorMessage!!,
                            type = BannerType.ERROR,
                            onDismiss = { errorMessage = null },
                            modifier = Modifier.padding(bottom = CarefluxTheme.spacing.sm),
                            testTag = "auth_error_banner"
                        )
                    }

                    if (!successMessage.isNullOrBlank()) {
                        CarefluxBanner(
                            message = successMessage!!,
                            type = BannerType.SUCCESS,
                            onDismiss = { successMessage = null },
                            modifier = Modifier.padding(bottom = CarefluxTheme.spacing.sm),
                            testTag = "auth_success_banner"
                        )
                    }

                    when (authMode) {
                        AuthMode.SIGN_IN -> {
                            // EMAIL
                            OutlinedTextField(
                                value = email,
                                onValueChange = {
                                    email = it.trim()
                                    errorMessage = null
                                },
                                label = { Text("Email Address") },
                                leadingIcon = {
                                    Icon(Icons.Default.Email, contentDescription = "Email", tint = CarefluxTheme.colors.onSurfaceVariant)
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                shape = CarefluxTheme.shapes.sm,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("auth_email_field"),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = CarefluxTheme.colors.primary,
                                    unfocusedBorderColor = CarefluxTheme.colors.outline
                                )
                            )

                            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.sm))

                            // PASSWORD
                            OutlinedTextField(
                                value = password,
                                onValueChange = {
                                    password = it
                                    errorMessage = null
                                },
                                label = { Text("Password") },
                                leadingIcon = {
                                    Icon(Icons.Default.Lock, contentDescription = "Password", tint = CarefluxTheme.colors.onSurfaceVariant)
                                },
                                trailingIcon = {
                                    IconButton(
                                        onClick = { showPassword = !showPassword },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("toggle_password_visibility")
                                    ) {
                                        Icon(
                                            imageVector = if (showPassword) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                            contentDescription = if (showPassword) "Hide password" else "Show password",
                                            tint = CarefluxTheme.colors.onSurfaceVariant
                                        )
                                    }
                                },
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                shape = CarefluxTheme.shapes.sm,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("auth_password_field"),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = CarefluxTheme.colors.primary,
                                    unfocusedBorderColor = CarefluxTheme.colors.outline
                                )
                            )

                            // Forgot Password link
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = CarefluxTheme.spacing.xs),
                                horizontalArrangement = Arrangement.End
                            ) {
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .clickable(
                                            role = Role.Button,
                                            onClickLabel = "Reset forgotten password"
                                        ) {
                                            errorMessage = null
                                            successMessage = null
                                            authMode = AuthMode.FORGOT_PASSWORD
                                        }
                                        .padding(horizontal = CarefluxTheme.spacing.xs, vertical = 12.dp)
                                        .testTag("forgot_password_link"),
                                    contentAlignment = Alignment.CenterEnd
                                ) {
                                    Text(
                                        text = "Forgot password?",
                                        style = CarefluxTheme.typography.metadata,
                                        color = CarefluxTheme.colors.primary,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.sm))

                            // Sign In Action Button
                            CarefluxButton(
                                text = "Sign In to Operations",
                                onClick = {
                                    if (email.isBlank() || password.isBlank()) {
                                        errorMessage = "Please enter both email and password."
                                        return@CarefluxButton
                                    }
                                    isLoading = true
                                    errorMessage = null
                                    scope.launch {
                                        val result = authRepository.signInWithEmailAndPassword(email, password)
                                        isLoading = false
                                        result.fold(
                                            onSuccess = { user ->
                                                if (user.isEmailVerified) {
                                                    onAuthSuccess(user)
                                                } else {
                                                    pendingVerificationUser = user
                                                }
                                            },
                                            onFailure = { ex ->
                                                errorMessage = AuthErrorMapper.mapError(ex)
                                            }
                                        )
                                    }
                                },
                                isLoading = isLoading,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("auth_action_button")
                            )

                            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.md))

                            // Separator
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                HorizontalDivider(modifier = Modifier.weight(1f), color = CarefluxTheme.colors.outline)
                                Text(
                                    text = "OR",
                                    style = CarefluxTheme.typography.metadata,
                                    color = CarefluxTheme.colors.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = CarefluxTheme.spacing.sm)
                                )
                                HorizontalDivider(modifier = Modifier.weight(1f), color = CarefluxTheme.colors.outline)
                            }

                            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.md))

                            // Google Sign-In Button
                            OutlinedButton(
                                onClick = {
                                    errorMessage = null
                                    val intent = googleSignInClient.signInIntent
                                    googleSignInLauncher.launch(intent)
                                },
                                shape = CarefluxTheme.shapes.button,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(CarefluxTheme.spacing.minTouchTarget)
                                    .testTag("google_auth_button")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AccountCircle,
                                        contentDescription = "Google Icon",
                                        tint = CarefluxTheme.colors.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Continue with Google",
                                        style = CarefluxTheme.typography.buttonLabel,
                                        color = CarefluxTheme.colors.onSurface
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.lg))

                            // Toggle to Sign Up
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = "Don't have an account? ",
                                    style = CarefluxTheme.typography.bodySecondary,
                                    color = CarefluxTheme.colors.onSurfaceVariant
                                )
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .clickable(
                                            role = Role.Button,
                                            onClickLabel = "Switch to Sign Up screen"
                                        ) {
                                            errorMessage = null
                                            successMessage = null
                                            authMode = AuthMode.SIGN_UP
                                        }
                                        .padding(horizontal = 8.dp, vertical = 12.dp)
                                        .testTag("toggle_auth_mode"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "Sign Up",
                                        style = CarefluxTheme.typography.bodySecondary,
                                        fontWeight = FontWeight.Medium,
                                        color = CarefluxTheme.colors.primary
                                    )
                                }
                            }
                        }

                        AuthMode.SIGN_UP -> {
                            // PRACTICE MODE
                            Text(
                                text = "How do you practice?",
                                style = CarefluxTheme.typography.cardTitle,
                                color = CarefluxTheme.colors.onSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("practice_mode_label")
                            )
                            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xs))
                            Text(
                                text = "You can work with a pharmacy team or operate independently as a solo pharmacist.",
                                style = CarefluxTheme.typography.metadata,
                                color = CarefluxTheme.colors.onSurfaceVariant,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.sm))
                            Row(
                                modifier = Modifier.fillMaxWidth().selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(CarefluxTheme.spacing.sm)
                            ) {
                                val modes = listOf(
                                    PracticeMode.PHARMACY_TEAM to ("Pharmacy / Team" to "Join or manage a pharmacy workspace"),
                                    PracticeMode.SOLO_PHARMACIST to ("Solo Pharmacist" to "Professional practice without a pharmacy affiliation")
                                )
                                modes.forEach { (mode, copy) ->
                                    val selected = practiceMode == mode
                                    Card(
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 92.dp)
                                            .clickable(
                                                role = Role.RadioButton,
                                                onClickLabel = "Select "+copy.first
                                            ) {
                                                practiceMode = mode
                                                errorMessage = null
                                            }
                                            .testTag("practice_mode_"+mode.name.lowercase()),
                                        shape = CarefluxTheme.shapes.sm,
                                        colors = CardDefaults.cardColors(
                                            containerColor = if (selected) CarefluxTheme.colors.primaryContainer else CarefluxTheme.colors.surfaceVariant
                                        ),
                                        border = androidx.compose.foundation.BorderStroke(
                                            1.dp,
                                            if (selected) CarefluxTheme.colors.primary else CarefluxTheme.colors.outline
                                        )
                                    ) {
                                        Column(
                                            modifier = Modifier.fillMaxSize().padding(12.dp),
                                            verticalArrangement = Arrangement.Center
                                        ) {
                                            Text(
                                                text = copy.first,
                                                style = CarefluxTheme.typography.cardTitle,
                                                fontWeight = FontWeight.Medium,
                                                color = if (selected) CarefluxTheme.colors.onPrimaryContainer else CarefluxTheme.colors.onSurface
                                            )
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = copy.second,
                                                style = CarefluxTheme.typography.metadata,
                                                color = if (selected) CarefluxTheme.colors.onPrimaryContainer else CarefluxTheme.colors.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.md))

                            // FULL NAME
                            OutlinedTextField(
                                value = fullName,
                                onValueChange = {
                                    fullName = it
                                    errorMessage = null
                                },
                                label = { Text("Full Name") },
                                leadingIcon = {
                                    Icon(Icons.Default.Person, contentDescription = "Name", tint = CarefluxTheme.colors.onSurfaceVariant)
                                },
                                singleLine = true,
                                shape = CarefluxTheme.shapes.sm,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("auth_name_field"),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = CarefluxTheme.colors.primary,
                                    unfocusedBorderColor = CarefluxTheme.colors.outline
                                )
                            )

                            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.sm))

                            // PHONE NUMBER
                            OutlinedTextField(
                                value = phoneNumber,
                                onValueChange = {
                                    phoneNumber = it
                                    errorMessage = null
                                },
                                label = { Text("Phone Number") },
                                placeholder = { Text("+234 800 000 0000") },
                                leadingIcon = {
                                    Icon(Icons.Default.Phone, contentDescription = "Phone", tint = CarefluxTheme.colors.onSurfaceVariant)
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                shape = CarefluxTheme.shapes.sm,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("auth_phone_field"),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = CarefluxTheme.colors.primary,
                                    unfocusedBorderColor = CarefluxTheme.colors.outline
                                )
                            )

                            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.sm))

                            // EMAIL
                            OutlinedTextField(
                                value = email,
                                onValueChange = {
                                    email = it.trim()
                                    errorMessage = null
                                },
                                label = { Text("Email Address") },
                                leadingIcon = {
                                    Icon(Icons.Default.Email, contentDescription = "Email", tint = CarefluxTheme.colors.onSurfaceVariant)
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                shape = CarefluxTheme.shapes.sm,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("auth_email_field"),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = CarefluxTheme.colors.primary,
                                    unfocusedBorderColor = CarefluxTheme.colors.outline
                                )
                            )

                            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.sm))

                            // PASSWORD
                            OutlinedTextField(
                                value = password,
                                onValueChange = {
                                    password = it
                                    errorMessage = null
                                },
                                label = { Text("Password (min 6 characters)") },
                                leadingIcon = {
                                    Icon(Icons.Default.Lock, contentDescription = "Password", tint = CarefluxTheme.colors.onSurfaceVariant)
                                },
                                trailingIcon = {
                                    IconButton(
                                        onClick = { showPassword = !showPassword },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("toggle_password_visibility")
                                    ) {
                                        Icon(
                                            imageVector = if (showPassword) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                            contentDescription = if (showPassword) "Hide password" else "Show password",
                                            tint = CarefluxTheme.colors.onSurfaceVariant
                                        )
                                    }
                                },
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                shape = CarefluxTheme.shapes.sm,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("auth_password_field"),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = CarefluxTheme.colors.primary,
                                    unfocusedBorderColor = CarefluxTheme.colors.outline
                                )
                            )

                            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.md))

                            // Note about workspace setup
                            Text(
                                text = if (practiceMode == PracticeMode.SOLO_PHARMACIST) {
                                    "Next step: set up your professional profile and submit your pharmacist verification. A pharmacy affiliation is not required."
                                } else {
                                    "Next step: you'll be prompted to create or join your pharmacy workspace."
                                },
                                style = CarefluxTheme.typography.metadata,
                                color = CarefluxTheme.colors.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )

                            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.md))

                            // Create Account Button
                            CarefluxButton(
                                text = "Create Account & Continue",
                                onClick = {
                                    if (fullName.isBlank() || email.isBlank() || password.isBlank()) {
                                        errorMessage = "Please enter your name, email, and password."
                                        return@CarefluxButton
                                    }
                                    if (password.length < 6) {
                                        errorMessage = "Password must be at least 6 characters long."
                                        return@CarefluxButton
                                    }
                                    isLoading = true
                                    errorMessage = null

                                    scope.launch {
                                        val createRes = authRepository.createUserWithEmailAndPassword(email, password)
                                        createRes.fold(
                                            onSuccess = { newUser ->
                                                authRepository.updateDisplayName(fullName.trim())
                                                context.getSharedPreferences("careflux_prefs", android.content.Context.MODE_PRIVATE)
                                                    .edit()
                                                    .putString("pending_phone_number", phoneNumber.trim())
                                                    .putString("pending_display_name", fullName.trim())
                                                    .putString("pending_display_name_uid", newUser.uid)
                                                    .putString("practice_mode", practiceMode.name)
                                                    .apply()

                                                // Do not silently discard email-delivery failures. The user
                                                // still enters the verification screen so they can retry.
                                                val verificationEmailResult = authRepository.sendEmailVerification()
                                                isLoading = false
                                                pendingVerificationUser = newUser
                                                pendingVerificationMessage = verificationEmailResult.exceptionOrNull()?.let {
                                                    "Your account was created, but we couldn't send the verification email. Use Resend Verification Link below. " + AuthErrorMapper.mapError(it)
                                                }
                                            },
                                            onFailure = { ex ->
                                                isLoading = false
                                                errorMessage = AuthErrorMapper.mapError(ex)
                                            }
                                        )
                                    }
                                },
                                isLoading = isLoading,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("auth_action_button")
                            )

                            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.lg))

                            // Toggle to Sign In
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = "Already have an account? ",
                                    style = CarefluxTheme.typography.bodySecondary,
                                    color = CarefluxTheme.colors.onSurfaceVariant
                                )
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .clickable(
                                            role = Role.Button,
                                            onClickLabel = "Switch to Sign In screen"
                                        ) {
                                            errorMessage = null
                                            successMessage = null
                                            authMode = AuthMode.SIGN_IN
                                        }
                                        .padding(horizontal = 8.dp, vertical = 12.dp)
                                        .testTag("toggle_auth_mode"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "Sign In",
                                        style = CarefluxTheme.typography.bodySecondary,
                                        fontWeight = FontWeight.Medium,
                                        color = CarefluxTheme.colors.primary
                                    )
                                }
                            }
                        }

                        AuthMode.FORGOT_PASSWORD -> {
                            // Recovery email input
                            OutlinedTextField(
                                value = email,
                                onValueChange = {
                                    email = it.trim()
                                    errorMessage = null
                                    successMessage = null
                                },
                                label = { Text("Account Email Address") },
                                leadingIcon = {
                                    Icon(Icons.Default.Email, contentDescription = "Email", tint = CarefluxTheme.colors.onSurfaceVariant)
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                shape = CarefluxTheme.shapes.sm,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("auth_email_field"),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = CarefluxTheme.colors.primary,
                                    unfocusedBorderColor = CarefluxTheme.colors.outline
                                )
                            )

                            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.lg))

                            CarefluxButton(
                                text = "Send Recovery Email",
                                onClick = {
                                    if (email.isBlank()) {
                                        errorMessage = "Please enter your registered account email."
                                        return@CarefluxButton
                                    }
                                    isLoading = true
                                    errorMessage = null
                                    successMessage = null

                                    scope.launch {
                                        val result = authRepository.sendPasswordResetEmail(email)
                                        isLoading = false
                                        result.fold(
                                            onSuccess = {
                                                successMessage = "Password reset instructions have been sent to $email. Please check your inbox."
                                            },
                                            onFailure = { ex ->
                                                errorMessage = AuthErrorMapper.mapError(ex)
                                            }
                                        )
                                    }
                                },
                                isLoading = isLoading,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("auth_action_button")
                            )

                            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.md))

                            CarefluxSecondaryButton(
                                text = "Back to Sign In",
                                icon = Icons.AutoMirrored.Filled.ArrowBack,
                                onClick = {
                                    errorMessage = null
                                    successMessage = null
                                    authMode = AuthMode.SIGN_IN
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("back_to_sign_in_button")
                            )
                        }
                    }
                }
            }

            // Quick Theme Toggle Pill
            Spacer(modifier = Modifier.height(CarefluxTheme.spacing.md))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(CarefluxTheme.colors.surface)
                    .border(1.dp, CarefluxTheme.colors.outline, RoundedCornerShape(20.dp))
                    .clickable(
                        role = Role.Button,
                        onClickLabel = if (isDark) "Switch to Light Mode" else "Switch to Dark Mode"
                    ) { AppThemeManager.toggleTheme() }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag("auth_theme_toggle")
            ) {
                Text(
                    text = if (isDark) "☀️ Switch to Light Mode" else "🌙 Switch to Dark Mode",
                    style = CarefluxTheme.typography.metadata,
                    color = CarefluxTheme.colors.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * Modern Email Verification Screen with Careflux design tokens
 */
@Composable
fun CarefluxEmailVerificationView(
    user: AuthUser,
    authRepository: AuthRepository,
    initialFeedbackMessage: String? = null,
    retryDelayMillis: Long = 1000L,
    maxAttempts: Int = 5,
    onVerified: (AuthUser) -> Unit,
    onCancel: () -> Unit
) {
    require(retryDelayMillis >= 0L) { "retryDelayMillis must not be negative" }
    require(maxAttempts >= 1) { "maxAttempts must be at least 1" }
    val scope = rememberCoroutineScope()
    var currentUserState by remember(user) { mutableStateOf(user) }
    var isChecking by remember { mutableStateOf(false) }
    var resendCooldown by remember { mutableIntStateOf(0) }
    var feedbackMessage by remember(user) { mutableStateOf(initialFeedbackMessage) }
    var feedbackType by remember(user) {
        mutableStateOf(if (initialFeedbackMessage.isNullOrBlank()) BannerType.INFO else BannerType.ERROR)
    }

    LaunchedEffect(resendCooldown) {
        if (resendCooldown > 0) {
            delay(1000)
            resendCooldown -= 1
        }
    }

    // The verification link is completed outside the app. Firebase may briefly
    // continue returning the old verification state when the user returns, even
    // after a reload/token refresh. Retry a bounded number of times so confirmation
    // does not require signing out and back in.
    suspend fun checkVerificationStatus(): Result<AuthUser> {
        var lastResult: Result<AuthUser>? = null

        repeat(maxAttempts) { attempt ->
            val result = authRepository.reloadUser()
            lastResult = result

            if (result.isFailure) {
                // Surface refresh failures immediately rather than misreporting
                // them as a successful refresh that still reports unverified.
                return result
            }

            val refreshedUser = result.getOrThrow()
            if (refreshedUser.isEmailVerified || isGoogleProvider(refreshedUser)) {
                return result
            }

            if (attempt < maxAttempts - 1 && retryDelayMillis > 0L) {
                delay(retryDelayMillis)
            }
        }

        return lastResult ?: Result.failure(
            IllegalStateException("Unable to refresh email verification status")
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CarefluxTheme.colors.background)
            .padding(CarefluxTheme.spacing.lg),
        contentAlignment = Alignment.Center
    ) {
        Card(
            shape = CarefluxTheme.shapes.lg,
            colors = CardDefaults.cardColors(containerColor = CarefluxTheme.colors.surface),
            border = androidx.compose.foundation.BorderStroke(1.dp, CarefluxTheme.colors.outline),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("email_verification_card")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(CarefluxTheme.spacing.xl),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Default.MarkEmailRead,
                    contentDescription = "Verify Email",
                    tint = CarefluxTheme.colors.primary,
                    modifier = Modifier.size(64.dp)
                )

                Spacer(modifier = Modifier.height(CarefluxTheme.spacing.md))

                Text(
                    text = "Verify Your Email",
                    style = CarefluxTheme.typography.screenTitle,
                    color = CarefluxTheme.colors.onSurface,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(CarefluxTheme.spacing.xs))

                Text(
                    text = "We sent a secure verification link to:\n${currentUserState.email ?: user.email ?: ""}\n\nPlease click the link in your email to activate your account.",
                    style = CarefluxTheme.typography.body,
                    color = CarefluxTheme.colors.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(CarefluxTheme.spacing.md))

                if (!feedbackMessage.isNullOrBlank()) {
                    CarefluxBanner(
                        message = feedbackMessage!!,
                        type = feedbackType,
                        onDismiss = { feedbackMessage = null },
                        modifier = Modifier.padding(bottom = CarefluxTheme.spacing.sm)
                    )
                }

                CarefluxButton(
                    text = "I've Verified My Email",
                    onClick = {
                        if (!isChecking) {
                            scope.launch {
                                isChecking = true
                                feedbackMessage = null
                                try {
                                    val verificationResult = checkVerificationStatus()
                                    verificationResult.fold(
                                        onSuccess = { updatedUser ->
                                            currentUserState = updatedUser
                                            if (updatedUser.isEmailVerified || isGoogleProvider(updatedUser)) {
                                                onVerified(updatedUser)
                                            } else {
                                                feedbackType = BannerType.WARNING
                                                feedbackMessage = "Firebase still reports this email as unverified. If you just clicked the link, wait a moment and tap this button again."
                                            }
                                        },
                                        onFailure = { ex ->
                                            feedbackType = BannerType.ERROR
                                            feedbackMessage = AuthErrorMapper.mapError(ex)
                                        }
                                    )
                                } catch (ex: Exception) {
                                    android.util.Log.e(
                                        "CarefluxEmailVerification",
                                        "Verification confirmation failed unexpectedly",
                                        ex
                                    )
                                    feedbackType = BannerType.ERROR
                                    feedbackMessage = AuthErrorMapper.mapError(ex)
                                        .ifBlank { "We couldn't check your verification status. Check your connection and try again." }
                                } finally {
                                    isChecking = false
                                }
                            }
                        }
                    },
                    isLoading = isChecking,
                    enabled = !isChecking,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("confirm_email_verified_button")
                )

                Spacer(modifier = Modifier.height(CarefluxTheme.spacing.sm))

                CarefluxSecondaryButton(
                    text = if (resendCooldown > 0) "Resend in ${resendCooldown}s" else "Resend Verification Link",
                    onClick = {
                        if (resendCooldown == 0) {
                            scope.launch {
                                val sendRes = authRepository.sendEmailVerification()
                                sendRes.fold(
                                    onSuccess = {
                                        feedbackType = BannerType.SUCCESS
                                        feedbackMessage = "A fresh verification link has been sent to your email."
                                        resendCooldown = 60
                                    },
                                    onFailure = { ex ->
                                        feedbackType = BannerType.ERROR
                                        feedbackMessage = AuthErrorMapper.mapError(ex)
                                    }
                                )
                            }
                        }
                    },
                    enabled = resendCooldown == 0,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("resend_verification_email_button")
                )

                Spacer(modifier = Modifier.height(CarefluxTheme.spacing.md))

                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clickable(
                            role = Role.Button,
                            onClickLabel = "Sign out and cancel email verification"
                        ) { onCancel() }
                        .padding(horizontal = CarefluxTheme.spacing.md, vertical = 12.dp)
                        .testTag("cancel_verification_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Sign Out & Cancel",
                        style = CarefluxTheme.typography.bodySecondary,
                        color = CarefluxTheme.colors.error,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

fun isGoogleProvider(user: AuthUser): Boolean {
    return user.providerIds.contains("google.com")
}
