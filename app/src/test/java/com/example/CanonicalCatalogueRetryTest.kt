package com.example.ui

import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class CanonicalCatalogueRetryTest {
    @Test
    fun transientFailure_retriesAndEmitsTheNextCatalogue() = runTest {
        var subscriptions = 0
        val retryEvents = mutableListOf<Pair<Long, Long>>()
        val delays = mutableListOf<Long>()

        val values = flow {
            subscriptions++
            if (subscriptions == 1) throw IOException("temporary listener failure")
            emit("catalogue-ready")
        }.retryCanonicalCatalogue(
            onRetry = { cause, attempt, backoffMillis ->
                assertEquals("temporary listener failure", cause.message)
                retryEvents += attempt to backoffMillis
            },
            delayBeforeRetry = { delays += it }
        ).toList()

        assertEquals(listOf("catalogue-ready"), values)
        assertEquals(2, subscriptions)
        assertEquals(listOf(0L to 1_000L), retryEvents)
        assertEquals(listOf(1_000L), delays)
    }

    @Test
    fun permanentFailure_doesNotRetryOrWait() = runTest {
        var subscriptions = 0
        val delays = mutableListOf<Long>()
        val terminal = IllegalStateException("Firebase is not configured")

        val values = flow<String> {
            subscriptions++
            throw terminal
        }.retryCanonicalCatalogue(
            onRetry = { _, _, _ -> error("Permanent failure must not enter retry callback") },
            shouldRetry = ::isRetryableCanonicalCatalogueFailure,
            delayBeforeRetry = { delays += it }
        ).catch { emit("terminal-error") }.toList()

        assertEquals(listOf("terminal-error"), values)
        assertEquals(1, subscriptions)
        assertTrue(delays.isEmpty())
    }

    @Test
    fun repeatedFailures_useExponentialBackoffCappedAtThirtySeconds() = runTest {
        var subscriptions = 0
        val delays = mutableListOf<Long>()
        val attempts = mutableListOf<Long>()

        val values = flow {
            subscriptions++
            if (subscriptions <= 7) throw IOException("temporary failure $subscriptions")
            emit("recovered")
        }.retryCanonicalCatalogue(
            onRetry = { _, attempt, _ -> attempts += attempt },
            delayBeforeRetry = { delays += it }
        ).toList()

        assertEquals(listOf("recovered"), values)
        assertEquals(8, subscriptions)
        assertEquals((0L..6L).toList(), attempts)
        assertEquals(
            listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L),
            delays
        )
        assertTrue(delays.all { it <= 30_000L })
    }
}
