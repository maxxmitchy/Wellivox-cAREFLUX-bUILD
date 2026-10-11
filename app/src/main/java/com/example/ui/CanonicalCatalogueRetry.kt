package com.example.ui

import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.retryWhen
import java.io.IOException

/**
 * Retries transient canonical-catalogue failures using exponential backoff.
 *
 * Permanent Firestore authorization/configuration failures are allowed to reach the caller's
 * error handler instead of generating an endless retry loop.
 */
internal fun isRetryableCanonicalCatalogueFailure(cause: Throwable): Boolean {
    if (cause is IOException) return true
    val firestoreCode = (cause as? FirebaseFirestoreException)?.code ?: return false
    return firestoreCode in setOf(
        FirebaseFirestoreException.Code.ABORTED,
        FirebaseFirestoreException.Code.DEADLINE_EXCEEDED,
        FirebaseFirestoreException.Code.INTERNAL,
        FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED,
        FirebaseFirestoreException.Code.UNAVAILABLE,
        FirebaseFirestoreException.Code.UNKNOWN
    )
}

internal fun <T> Flow<T>.retryCanonicalCatalogue(
    onRetry: (cause: Throwable, attempt: Long, backoffMillis: Long) -> Unit,
    shouldRetry: (Throwable) -> Boolean = ::isRetryableCanonicalCatalogueFailure,
    delayBeforeRetry: suspend (Long) -> Unit = { millis -> delay(millis) }
): Flow<T> = retryWhen { cause, attempt ->
    if (!shouldRetry(cause)) return@retryWhen false
    val exponent = attempt.coerceAtMost(5L).toInt()
    val backoffMillis = minOf(30_000L, 1_000L * (1L shl exponent))
    onRetry(cause, attempt, backoffMillis)
    delayBeforeRetry(backoffMillis)
    true
}
