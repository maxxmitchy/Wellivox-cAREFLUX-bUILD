package com.careflux.backend.persistence

import org.junit.Assert.assertTrue
import org.junit.Test

class OperationalPersistenceFactoryTest {
    @Test
    fun unconfiguredEnvironmentSelectsFailClosedPersistence() {
        assertTrue(OperationalPersistenceFactory.create() is UnconfiguredOperationalPersistence)
    }
}
