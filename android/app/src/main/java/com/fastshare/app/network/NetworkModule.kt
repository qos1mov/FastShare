package com.fastshare.app.network

import com.fastshare.app.BuildConfig
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Supplies the current bearer token, or null before registration. */
fun interface TokenProvider {
    fun token(): String?
}

/** Adds Authorization in one place so call sites never handle the raw token. */
class AuthInterceptor(private val tokens: TokenProvider) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val token = tokens.token()
        if (token == null || request.header("Authorization") != null || isRegister(request.url.encodedPath)) {
            return chain.proceed(request)
        }
        return chain.proceed(request.newBuilder().header("Authorization", "Bearer $token").build())
    }

    private fun isRegister(path: String): Boolean = path.endsWith("/api/v1/devices/register")
}

/**
 * Retries only idempotent methods (GET, HEAD) on I/O failure, with bounded
 * exponential backoff. POST and PUT are never retried here: transfer creation
 * is protected by its Idempotency-Key at the repository level instead.
 */
class IdempotentRetryInterceptor(
    private val maxAttempts: Int = 3,
    private val baseDelayMs: Long = 250,
    private val maxDelayMs: Long = 2_000,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.method != "GET" && request.method != "HEAD") return chain.proceed(request)
        var attempt = 1
        while (true) {
            try {
                return chain.proceed(request)
            } catch (e: IOException) {
                if (attempt >= maxAttempts || chain.call().isCanceled()) throw e
                sleep(backoffMs(attempt))
                attempt++
            }
        }
    }

    fun backoffMs(attempt: Int): Long = minOf(maxDelayMs, baseDelayMs shl (attempt - 1))
}

object NetworkModule {
    /** http -> ws, https -> wss; anything else is rejected. */
    fun webSocketUrl(baseUrl: String): String {
        val trimmed = baseUrl.trimEnd('/')
        val ws = when {
            trimmed.startsWith("https://") -> "wss://" + trimmed.removePrefix("https://")
            trimmed.startsWith("http://") -> "ws://" + trimmed.removePrefix("http://")
            else -> throw IllegalArgumentException("Unsupported base URL scheme")
        }
        return "$ws/api/v1/ws"
    }

    val moshi: Moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()

    fun httpClient(tokens: TokenProvider, debug: Boolean = BuildConfig.DEBUG): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .addInterceptor(AuthInterceptor(tokens))
            .addInterceptor(IdempotentRetryInterceptor())
        if (debug) {
            val logging = HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.BASIC
                redactHeader("Authorization")
                redactHeader("X-Download-Grant")
            }
            builder.addInterceptor(logging)
        }
        return builder.build()
    }

    fun api(client: OkHttpClient, baseUrl: String = BuildConfig.API_BASE_URL): FastShareApi =
        Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(FastShareApi::class.java)
}
