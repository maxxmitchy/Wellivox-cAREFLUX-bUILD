package com.example.auth

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.auth.AuthDataSource
import com.example.data.auth.AuthListenerToken
import com.example.data.auth.AuthRepository
import com.example.data.auth.AuthUser
import com.example.ui.auth.AuthErrorMapper
import com.example.ui.auth.CarefluxEmailVerificationView
import com.example.ui.isGoogleProvider
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

class DynamicFakeAuthDataSource(
    var currentUserState: AuthUser? = null,
    var reloadResponses: MutableList<Result<AuthUser>> = mutableListOf(),
    var reloadException: Exception? = null,
    var reloadGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
) : AuthDataSource {
    var reloadCallCount = 0

    override fun getCurrentUser(): AuthUser? = currentUserState

    override suspend fun getIdToken(forceRefresh: Boolean): String? = "mock_token"

    override suspend fun signInWithEmailAndPassword(email: String, pass: String): Result<AuthUser> =
        Result.success(currentUserState ?: AuthUser("uid123", email, "Test User", false, emptyList()))

    override suspend fun createUserWithEmailAndPassword(email: String, pass: String): Result<AuthUser> =
        Result.success(currentUserState ?: AuthUser("uid123", email, "Test User", false, emptyList()))

    override suspend fun signInWithGoogleIdToken(idToken: String): Result<AuthUser> =
        Result.success(currentUserState ?: AuthUser("uid123", "user@example.com", "Test User", true, listOf("google.com")))

    override suspend fun sendEmailVerification(): Result<Unit> = Result.success(Unit)

    override suspend fun sendPasswordResetEmail(email: String): Result<Unit> = Result.success(Unit)

    override suspend fun updateDisplayName(displayName: String): Result<Unit> = Result.success(Unit)

    override suspend fun reloadUser(): Result<AuthUser> {
        reloadCallCount++
        reloadGate?.await()
        reloadException?.let { return Result.failure(it) }
        if (reloadResponses.isNotEmpty()) {
            val next = reloadResponses.removeAt(0)
            next.onSuccess { currentUserState = it }
            return next
        }
        val current = currentUserState
        if (current != null) {
            return Result.success(current)
        }
        return Result.failure(IllegalStateException("No user logged in"))
    }

    override fun signOut() {
        currentUserState = null
    }

    override fun addAuthStateListener(onUserChanged: (AuthUser?) -> Unit): AuthListenerToken {
        return object : AuthListenerToken { override fun remove() {} }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CarefluxEmailVerificationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Before
    fun setup() {
        AuthRepository.clearTestOverrides()
    }

    @Test
    fun testImmediateVerification_firstRefreshInvokesCallback() {
        val unverifiedUser = AuthUser("uid1", "test@careflux.org", "Pharmacist", false, emptyList())
        val verifiedUser = unverifiedUser.copy(isEmailVerified = true)
        val fakeDataSource = DynamicFakeAuthDataSource(
            currentUserState = unverifiedUser,
            reloadResponses = mutableListOf(Result.success(verifiedUser))
        )
        val repository = AuthRepository(fakeDataSource)

        var verifiedCallbackUser: AuthUser? = null

        composeTestRule.setContent {
            MyApplicationTheme {
                CarefluxEmailVerificationView(
                    user = unverifiedUser,
                    authRepository = repository,
                    onVerified = { verifiedCallbackUser = it },
                    onCancel = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("I've Verified My Email").assertIsDisplayed()
        composeTestRule.onNodeWithText("I've Verified My Email").performClick()
        composeTestRule.waitForIdle()

        assertEquals(1, fakeDataSource.reloadCallCount)
        assertNotNull(verifiedCallbackUser)
        assertTrue(verifiedCallbackUser!!.isEmailVerified)
    }

    @Test
    fun testDelayedVerification_laterRetryInvokesCallback() {
        val unverifiedUser = AuthUser("uid1", "test@careflux.org", "Pharmacist", false, emptyList())
        val verifiedUser = unverifiedUser.copy(isEmailVerified = true)
        val fakeDataSource = DynamicFakeAuthDataSource(
            currentUserState = unverifiedUser,
            reloadResponses = mutableListOf(
                Result.success(unverifiedUser),
                Result.success(verifiedUser)
            )
        )
        val repository = AuthRepository(fakeDataSource)

        var verifiedCallbackUser: AuthUser? = null

        composeTestRule.setContent {
            MyApplicationTheme {
                CarefluxEmailVerificationView(
                    user = unverifiedUser,
                    authRepository = repository,
                    onVerified = { verifiedCallbackUser = it },
                    onCancel = {},
                    retryDelayMillis = 0L
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("I've Verified My Email").performClick()
        composeTestRule.waitForIdle()

        assertEquals(2, fakeDataSource.reloadCallCount)
        assertNotNull(verifiedCallbackUser)
        assertTrue(verifiedCallbackUser!!.isEmailVerified)
    }

    @Test
    fun testAllRetriesUnverified_screenRemainsAndDisplaysWarning() {
        val unverifiedUser = AuthUser("uid1", "test@careflux.org", "Pharmacist", false, emptyList())
        val fakeDataSource = DynamicFakeAuthDataSource(
            currentUserState = unverifiedUser,
            reloadResponses = mutableListOf(
                Result.success(unverifiedUser),
                Result.success(unverifiedUser),
                Result.success(unverifiedUser),
                Result.success(unverifiedUser),
                Result.success(unverifiedUser)
            )
        )
        val repository = AuthRepository(fakeDataSource)

        var verifiedCallbackUser: AuthUser? = null

        composeTestRule.setContent {
            MyApplicationTheme {
                CarefluxEmailVerificationView(
                    user = unverifiedUser,
                    authRepository = repository,
                    onVerified = { verifiedCallbackUser = it },
                    onCancel = {},
                    retryDelayMillis = 0L
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("I've Verified My Email").performClick()
        composeTestRule.waitForIdle()

        // 5 bounded attempts occurred
        assertEquals(5, fakeDataSource.reloadCallCount)
        // Callback was NOT invoked
        assertNull(verifiedCallbackUser)
        // Warning feedback is displayed to user
        composeTestRule.onNodeWithText("Firebase still reports this email as unverified", substring = true).assertIsDisplayed()
        // Button remains displayed and usable again
        composeTestRule.onNodeWithText("I've Verified My Email").assertIsDisplayed()
        composeTestRule.onNodeWithText("I've Verified My Email").assertIsEnabled()
    }

    @Test
    fun testNetworkError_stopsImmediatelyWithoutRetryingAndSurfacesError() {
        val unverifiedUser = AuthUser("uid1", "test@careflux.org", "Pharmacist", false, emptyList())
        val fakeDataSource = DynamicFakeAuthDataSource(
            currentUserState = unverifiedUser,
            reloadException = IOException("Network connection timeout")
        )
        val repository = AuthRepository(fakeDataSource)

        var verifiedCallbackUser: AuthUser? = null

        composeTestRule.setContent {
            MyApplicationTheme {
                CarefluxEmailVerificationView(
                    user = unverifiedUser,
                    authRepository = repository,
                    onVerified = { verifiedCallbackUser = it },
                    onCancel = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("I've Verified My Email").performClick()
        composeTestRule.waitForIdle()

        // Network error aborts immediately (does not waste 5 attempts)
        assertEquals(1, fakeDataSource.reloadCallCount)
        assertNull(verifiedCallbackUser)
        // Error banner is surfaced
        val expectedMessage = AuthErrorMapper.mapError(IOException("Network connection timeout"))
        composeTestRule.onNodeWithText(expectedMessage, substring = true).assertIsDisplayed()
        // Button is re-enabled for retry
        composeTestRule.onNodeWithText("I've Verified My Email").assertIsEnabled()
    }

    @Test
    fun testGoogleProviderUser_bypassesVerificationImmediately() {
        val googleUser = AuthUser("uid-g", "google@careflux.org", "Dr. Google", false, listOf("google.com"))
        assertTrue(isGoogleProvider(googleUser))

        val fakeDataSource = DynamicFakeAuthDataSource(
            currentUserState = googleUser,
            reloadResponses = mutableListOf(Result.success(googleUser))
        )
        val repository = AuthRepository(fakeDataSource)

        var verifiedCallbackUser: AuthUser? = null

        composeTestRule.setContent {
            MyApplicationTheme {
                CarefluxEmailVerificationView(
                    user = googleUser,
                    authRepository = repository,
                    onVerified = { verifiedCallbackUser = it },
                    onCancel = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("I've Verified My Email").performClick()
        composeTestRule.waitForIdle()

        assertEquals(1, fakeDataSource.reloadCallCount)
        assertNotNull(verifiedCallbackUser)
        assertEquals("uid-g", verifiedCallbackUser!!.uid)
    }

    @Test
    fun testNoOverlappingChecks_concurrentClicksIgnoredWhileLoading() {
        val unverifiedUser = AuthUser("uid1", "test@careflux.org", "Pharmacist", false, emptyList())
        val reloadGate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val fakeDataSource = DynamicFakeAuthDataSource(
            currentUserState = unverifiedUser,
            reloadGate = reloadGate
        )
        val repository = AuthRepository(fakeDataSource)

        composeTestRule.setContent {
            MyApplicationTheme {
                CarefluxEmailVerificationView(
                    user = unverifiedUser,
                    authRepository = repository,
                    onVerified = {},
                    onCancel = {},
                    retryDelayMillis = 0L
                )
            }
        }
        composeTestRule.waitForIdle()

        val button = composeTestRule.onNodeWithText("I've Verified My Email")
        button.assertIsEnabled()
        button.performClick()

        // Wait until the first refresh has actually started and is suspended.
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            fakeDataSource.reloadCallCount == 1
        }
        composeTestRule.onNodeWithTag("confirm_email_verified_button")
            .assertIsNotEnabled()

        // Re-query by stable test tag after recomposition.
        val loadingButton =
            composeTestRule.onNodeWithTag("confirm_email_verified_button")

        // A disabled button must not start another refresh.
        runCatching { loadingButton.performClick() }
        assertEquals(1, fakeDataSource.reloadCallCount)

        reloadGate.complete(Unit)

        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            fakeDataSource.reloadCallCount == 5
        }
        composeTestRule.waitForIdle()

        assertEquals(5, fakeDataSource.reloadCallCount)
        composeTestRule.onNodeWithTag("confirm_email_verified_button")
            .assertIsEnabled()
    }
}
