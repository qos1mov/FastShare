package com.fastshare.app.transfer

import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class RetryPolicyTest {
    private fun http(code: Int, retryAfter: String? = null): HttpException {
        val raw = okhttp3.Response.Builder()
            .request(Request.Builder().url("http://127.0.0.1/").build())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("x")
            .apply { if (retryAfter != null) header("Retry-After", retryAfter) }
            .build()
        return HttpException(Response.error<Any>("".toResponseBody(), raw))
    }

    @Test
    fun backoffDoublesAndIsBounded() {
        val p = RetryPolicy(baseDelayMs = 500, maxDelayMs = 8_000)
        assertEquals(500L, p.backoffMs(1))
        assertEquals(1_000L, p.backoffMs(2))
        assertEquals(8_000L, p.backoffMs(5))
        assertEquals(8_000L, p.backoffMs(100))
    }

    @Test
    fun retryAfterParsesDeltaSecondsOnly() {
        assertEquals(2_000L, RetryPolicy.retryAfterMs("2"))
        assertEquals(3_000L, RetryPolicy.retryAfterMs(" 3 "))
        assertNull(RetryPolicy.retryAfterMs("-1"))
        assertNull(RetryPolicy.retryAfterMs("Wed, 21 Oct 2026 07:28:00 GMT"))
        assertNull(RetryPolicy.retryAfterMs(null))
    }

    @Test
    fun a429WaitsForRetryAfterCappedAtTheMaximum() {
        val p = RetryPolicy(baseDelayMs = 500, maxDelayMs = 8_000)
        assertEquals(4_000L, p.delayFor(http(429, "4"), 1))
        assertEquals(8_000L, p.delayFor(http(429, "30"), 1))
        assertEquals(500L, p.delayFor(http(429), 1))
        assertEquals(1_000L, p.delayFor(http(503, "4"), 2))
    }

    @Test
    fun onlyTransientFailuresAreRetryable() {
        assertTrue(RetryPolicy.isRetryable(IOException("reset")))
        assertTrue(RetryPolicy.isRetryable(http(500)))
        assertTrue(RetryPolicy.isRetryable(http(503)))
        assertTrue(RetryPolicy.isRetryable(http(429)))
        assertFalse(RetryPolicy.isRetryable(FileNotFoundException("gone")))
        assertFalse(RetryPolicy.isRetryable(http(404)))
        assertFalse(RetryPolicy.isRetryable(http(415)))
        assertFalse(RetryPolicy.isRetryable(ChecksumMismatchException("a", "b")))
        assertFalse(RetryPolicy.isRetryable(IllegalStateException()))
    }

    @Test
    fun givesUpAfterMaxAttempts() = runBlocking {
        val sleeps = mutableListOf<Long>()
        var calls = 0
        val p = RetryPolicy(maxAttempts = 3, sleep = { sleeps += it })
        try {
            p.run<Unit> {
                calls++
                throw IOException("down")
            }
            fail("expected IOException")
        } catch (e: IOException) {
            assertEquals("down", e.message)
        }
        assertEquals(3, calls)
        assertEquals(listOf(500L, 1_000L), sleeps)
    }

    @Test
    fun succeedsOnALaterAttempt() = runBlocking {
        var calls = 0
        val p = RetryPolicy(sleep = {})
        val v = p.run {
            calls++
            if (calls < 2) throw http(502)
            "ok"
        }
        assertEquals("ok", v)
        assertEquals(2, calls)
    }

    @Test
    fun cancellationIsNeverRetried() = runBlocking {
        var calls = 0
        val p = RetryPolicy(sleep = {})
        try {
            p.run<Unit> {
                calls++
                throw CancellationException("stop")
            }
            fail("expected cancellation")
        } catch (e: CancellationException) {
            assertEquals("stop", e.message)
        }
        assertEquals(1, calls)
    }
}
