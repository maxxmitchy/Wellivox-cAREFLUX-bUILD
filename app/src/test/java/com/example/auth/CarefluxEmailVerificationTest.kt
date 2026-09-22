package com.example.auth

import com.example.data.auth.AuthDataSource
import com.example.data.auth.AuthListenerToken
import com.example.data.auth.AuthRepository
import com.example.data.auth.AuthUser
import com.example.ui.auth.AuthErrorMapper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class FakeAuthDataSource(
    var currentUserState: AuthUser? = null,
    var reloadedUser: AuthUser? = null,
    var reloadException: Exception? = null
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
        reloadException?.let { return Result.failure(it) }
        val resultUser = reloadedUser ?: currentUserState
        if (resultUser != null) {
            currentUserState = resultUser
            return Result.success(resultUser)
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

class CarefluxEmailVerificationTest {

    @Before
    fun setup() {
        AuthRepository.clearTestOverrides()
    }

    @Test
    fun `test unverified user remains unverified after reload`() = runBlocking {
        val unverifiedUser = AuthUser("uid1", "test@careflux.org", "Pharmacist", false, emptyList())
        val fakeDataSource = FakeAuthDataSource(
            currentUserState = unverifiedUser,
            reloadedUser = unverifiedUser.copy(isEmailVerified = false)
        )
        val repository = AuthRepository(fakeDataSource)

        val reloadResult = repository.reloadUser()
        assertTrue(reloadResult.isSuccess)
        val refreshed = reloadResult.getOrThrow()
        assertFalse(refreshed.isEmailVerified)
        assertEquals(1, fakeDataSource.reloadCallCount)
    }

    @Test
    fun `test verified user after Firebase reload advances with updated state`() = runBlocking {
        val unverifiedUser = AuthUser("uid1", "test@careflux.org", "Pharmacist", false, emptyList())
        val verifiedUser = unverifiedUser.copy(isEmailVerified = true)
        val fakeDataSource = FakeAuthDataSource(
            currentUserState = unverifiedUser,
            reloadedUser = verifiedUser
        )
        val repository = AuthRepository(fakeDataSource)

        var resultUser: AuthUser? = null
        val reloadResult = repository.reloadUser()
        assertTrue(reloadResult.isSuccess)
        val refreshed = reloadResult.getOrThrow()
        if (refreshed.isEmailVerified) {
            resultUser = refreshed
        }

        assertEquals(verifiedUser, resultUser)
        assertTrue(resultUser!!.isEmailVerified)
        assertEquals(1, fakeDataSource.reloadCallCount)
    }

    @Test
    fun `test reload failure remains safely unverified with mapped feedback`() = runBlocking {
        val unverifiedUser = AuthUser("uid1", "test@careflux.org", "Pharmacist", false, emptyList())
        val fakeDataSource = FakeAuthDataSource(
            currentUserState = unverifiedUser,
            reloadException = IOException("Network connection error")
        )
        val repository = AuthRepository(fakeDataSource)

        val reloadResult = repository.reloadUser()
        assertTrue(reloadResult.isFailure)
        val exception = reloadResult.exceptionOrNull()!!
        val errorMessage = AuthErrorMapper.mapError(exception)

        assertTrue(errorMessage.isNotBlank())
        assertFalse(repository.getCurrentUser()!!.isEmailVerified)
    }

    @Test
    fun `test already verified user does not get stuck on verification`() = runBlocking {
        val alreadyVerifiedUser = AuthUser("uid1", "test@careflux.org", "Pharmacist", true, emptyList())
        val fakeDataSource = FakeAuthDataSource(
            currentUserState = alreadyVerifiedUser,
            reloadedUser = alreadyVerifiedUser
        )
        val repository = AuthRepository(fakeDataSource)

        val currentUser = repository.getCurrentUser()
        assertTrue(currentUser!!.isEmailVerified)

        val reloadResult = repository.reloadUser()
        assertTrue(reloadResult.isSuccess)
        assertTrue(reloadResult.getOrThrow().isEmailVerified)
    }
}
