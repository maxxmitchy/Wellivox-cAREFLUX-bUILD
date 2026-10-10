package com.example.ui

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.retryWhen

/**
 * Retries a canonical-catalogue stream after upstream failures using exponential backoff.
 *
 * [onRetry] is called before waiting, with the zero-based retry attempt and selected delay.
 * The delay function is injectable so tests can verify retry behavior without real-time waits.
 */
internal fun <T> Flow<T>.retryCanonicalCatalogue(
    onRetry: (cause: Throwable, attempt: Long, backoffMillis: Long) -> Unit,
    delayBeforeRetry: suspend (Long) -> Unit = { millis -> delay(millis) }
): Flow<T> = retryWhen { cause, attempt ->
    val exponent = attempt.coerceAtMost(5L).toInt()
    val backoffMillis = minOf(30_000L, 1_000L * (1L shl exponent))
    onRetry(cause, attempt, backoffMillis)
    delayBeforeRetry(backoffMillis)
    true
}
