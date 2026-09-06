package com.careflux.backend.config

import org.junit.Assert.assertFalse
import org.junit.Test

class OperationalDataConfigTest {
    @Test
    fun unconfiguredEnvironmentDoesNotClaimOperationalReadiness() {
        assertFalse(OperationalDataConfig.isConfigured)
    }
}
