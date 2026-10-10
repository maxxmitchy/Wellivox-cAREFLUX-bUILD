package com.example.data.remote

import com.google.firebase.firestore.ListenerRegistration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CanonicalCatalogueListenerSetupTest {

    @Test
    fun firestoreAcquisitionFailure_isReturnedAndRegistrationIsNotAttempted() {
        val expected = IllegalStateException("Firebase is not configured")
        var registrationAttempted = false

        val result = acquireCanonicalCatalogueListener(
            source = { throw expected },
            register = {
                registrationAttempted = true
                object : ListenerRegistration {
                    override fun remove() = Unit
                }
            }
        )

        assertTrue(result.isFailure)
        assertSame(expected, result.exceptionOrNull())
        assertEquals(false, registrationAttempted)
    }

    @Test
    fun listenerRegistrationFailure_preservesOriginalException() {
        val expected = IllegalArgumentException("canonical_products listener setup failed")
        var sourceAcquired = false

        val result = acquireCanonicalCatalogueListener(
            source = {
                sourceAcquired = true
                "firestore-source"
            },
            register = {
                assertEquals("firestore-source", it)
                throw expected
            }
        )

        assertTrue(sourceAcquired)
        assertTrue(result.isFailure)
        assertSame(expected, result.exceptionOrNull())
    }
}
