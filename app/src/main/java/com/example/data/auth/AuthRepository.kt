package com.example.data.auth

class AuthRepository(
    private val authDataSource: AuthDataSource = FirebaseAuthDataSourceImpl()
) {
    companion object {
        @Volatile
        private var customSessionTokenProvider: (suspend () -> String?)? = null

        @Volatile
        private var testCurrentUser: AuthUser? = null

        fun setSessionTokenProvider(provider: (suspend () -> String?)?) {
            customSessionTokenProvider = provider
        }

        fun setTestCurrentUser(user: AuthUser?) {
            testCurrentUser = user
        }

        fun clearTestOverrides() {
            customSessionTokenProvider = null
            testCurrentUser = null
        }
    }

    fun getCurrentUser(): AuthUser? {
        if (com.example.BuildConfig.DEBUG && testCurrentUser != null) {
            return testCurrentUser
        }
        return authDataSource.getCurrentUser()
    }

    suspend fun getIdToken(forceRefresh: Boolean = false): String? {
        if (com.example.BuildConfig.DEBUG) {
            val custom = customSessionTokenProvider?.invoke()
            if (!custom.isNullOrBlank()) return custom
            val testUser = testCurrentUser
            if (testUser != null) {
                return "TEST_SESSION_TOKEN_${testUser.uid}"
            }
        }
        return authDataSource.getIdToken(forceRefresh)
    }

    suspend fun signInWithEmailAndPassword(email: String, pass: String): Result<AuthUser> =
        authDataSource.signInWithEmailAndPassword(email, pass)
    suspend fun createUserWithEmailAndPassword(email: String, pass: String): Result<AuthUser> =
        authDataSource.createUserWithEmailAndPassword(email, pass)
    suspend fun signInWithGoogleIdToken(idToken: String): Result<AuthUser> =
        authDataSource.signInWithGoogleIdToken(idToken)
    suspend fun sendEmailVerification(): Result<Unit> =
        authDataSource.sendEmailVerification()
    suspend fun sendPasswordResetEmail(email: String): Result<Unit> =
        authDataSource.sendPasswordResetEmail(email)
    suspend fun updateDisplayName(displayName: String): Result<Unit> =
        authDataSource.updateDisplayName(displayName)
    suspend fun reloadUser(): Result<AuthUser> {
        if (com.example.BuildConfig.DEBUG && testCurrentUser != null) {
            return Result.success(testCurrentUser!!)
        }
        return authDataSource.reloadUser()
    }
    fun signOut() = authDataSource.signOut()
    fun addAuthStateListener(onUserChanged: (AuthUser?) -> Unit): AuthListenerToken =
        authDataSource.addAuthStateListener(onUserChanged)
}
