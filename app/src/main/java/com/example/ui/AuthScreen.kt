package com.example.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.example.data.auth.AuthRepository
import com.example.data.auth.AuthUser
import com.example.ui.auth.CarefluxAuthScreen

/**
 * AuthScreen delegates directly to the canonical CarefluxAuthScreen.
 * Preserves compatibility while providing the modern, accessible,
 * pharmacy-first identity and authentication experience.
 */
@Composable
fun AuthScreen(
    onAuthSuccess: (AuthUser) -> Unit,
    onShowOnboarding: (() -> Unit)? = null,
    authRepository: AuthRepository = androidx.compose.runtime.remember { AuthRepository() },
    remoteDataSource: com.example.data.remote.RemoteDataSource? = null,
    modifier: Modifier = Modifier
) {
    CarefluxAuthScreen(
        onAuthSuccess = onAuthSuccess,
        onShowOnboarding = onShowOnboarding,
        authRepository = authRepository,
        modifier = modifier
    )
}

// Keep utility accessible from com.example.ui package
fun isGoogleProvider(user: AuthUser): Boolean {
    return user.providerIds.contains("google.com")
}
