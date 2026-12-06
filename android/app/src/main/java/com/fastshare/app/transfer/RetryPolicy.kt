package com.fastshare.app.transfer

import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import retrofit2.HttpException

/**
 * Repository-level retry for transfer calls that are safe to repeat: transfer creation (the same
 * Idempotency-Key returns the same transfer) and a verified download (each attempt starts a fresh
 * pending MediaStore entry). It retries I/O failures, HTTP 5xx and HTTP 429; a 429 waits for its
 * Retry-After (seconds, capped at [maxDelayMs]). Client errors, checksum mismatches and
 * cancellation are never retried. IdempotentRetryInterceptor only covers GET connection failures.
 */
class RetryPolicy(
    val maxAttempts: Int = 3,
    private val baseDelayMs: Long = 500,
    private val maxDelayMs: Long = 8_000,
    private val sleep: suspend (Long) -> Unit = { delay(it) }
) {
    init {
        require(maxAttempts >= 1) { "maxAttempts must be >= 1" }
        require(baseDelayMs >= 0 && maxDelayMs >= baseDelayMs) { "invalid delays" }
    }

    suspend fun <T> run(block: suspend () -> T): T {
        var attempt = 1
        while (true) {
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt >= maxAttempts || !isRetryable(e)) throw e
                sleep(delayFor(e, attempt))
                attempt++
            }
        }
    }

    fun backoffMs(attempt: Int): Long = minOf(maxDelayMs, baseDelayMs shl (attempt - 1).coerceIn(0, MAX_SHIFT))

    fun delayFor(e: Throwable, attempt: Int): Long {
        val retryAfter = (e as? HttpException)
            ?.takeIf { it.code() == HTTP_TOO_MANY_REQUESTS }
            ?.let { retryAfterMs(it.response()?.headers()?.get("Retry-After")) }
        return retryAfter?.coerceAtMost(maxDelayMs) ?: backoffMs(attempt)
    }

    companion object {
        private const val HTTP_TOO_MANY_REQUESTS = 429
        private const val HTTP_SERVER_ERROR = 500
        private const val MAX_SHIFT = 20

        fun isRetryable(e: Throwable): Boolean = when (e) {
            is FileNotFoundException -> false
            is IOException -> true
            is HttpException -> e.code() == HTTP_TOO_MANY_REQUESTS || e.code() >= HTTP_SERVER_ERROR
            else -> false
        }

        /** Retry-After in delta-seconds; an HTTP-date or garbage falls back to the backoff. */
        fun retryAfterMs(header: String?): Long? = header?.trim()?.toLongOrNull()?.takeIf { it >= 0 }?.times(1000)
    }
}
