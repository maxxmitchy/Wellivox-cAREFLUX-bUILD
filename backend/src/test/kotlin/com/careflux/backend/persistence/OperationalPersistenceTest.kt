package com.careflux.backend.persistence

import kotlinx.coroutines.test.runTest
import org.junit.Test

class OperationalPersistenceTest {
    @Test(expected = IllegalStateException::class)
    fun unconfiguredWorkspaceContextFailsClosed() = runTest {
        UnconfiguredOperationalPersistence().getWorkspaceContext("user-1")
    }

    @Test(expected = IllegalStateException::class)
    fun unconfiguredPermissionsFailClosed() = runTest {
        UnconfiguredOperationalPersistence().getPermissions("user-1")
    }
}
