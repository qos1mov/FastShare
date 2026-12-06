package com.fastshare.app.network

import com.fastshare.app.device.CryptoStore
import com.fastshare.app.device.DeviceSession
import com.fastshare.app.device.SessionStorage
import com.fastshare.app.device.SessionUnavailableException
import com.fastshare.app.transfer.ChecksumMismatchException
import com.fastshare.app.transfer.StreamSource
import com.fastshare.app.transfer.StreamingRequestBody
import com.fastshare.app.transfer.TransferIo
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class NetworkAndSessionTest {
    private lateinit var server: MockWebServer
    private lateinit var storage: MemoryStorage
    private lateinit var session: DeviceSession
    private lateinit var api: FastShareApi

    private class MemoryStorage : SessionStorage {
        override var deviceId: String? = null
        override var encryptedToken: String? = null
        override fun clear() {
            deviceId = null
            encryptedToken = null
        }
    }

    private object FakeCrypto : CryptoStore {
        override fun encrypt(plain: String) = "enc:" + plain.reversed()
        override fun decrypt(encoded: String) = if (encoded.startsWith("enc:")) encoded.removePrefix("enc:").reversed() else null
    }

    private fun token(id: String, t: String) =
        MockResponse().setResponseCode(201).setBody("""{"device_id":"$id","token":"$t","expires_at":"2027-01-01T00:00:00Z"}""")

    private fun transferJson(size: Long, sha: String) =
        """{"transfer_id":"t1","source_device_id":"a","target_device_id":"b","display_name":"p.png","mime_type":"image/png","size_bytes":$size,"sha256":"$sha","state":"offered","created_at":"2026-12-04T00:00:00Z","expires_at":"2026-12-05T00:00:00Z"}"""

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        storage = MemoryStorage()
        session = DeviceSession(storage, FakeCrypto, deviceName = "Test", appVersion = "1.0")
        api = NetworkModule.api(NetworkModule.httpClient(session, debug = false), server.url("/").toString())
        session.api = api
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun registerHasNoAuthAndLaterCallsCarryBearer() = runBlocking {
        server.enqueue(token("d1", "tok-1"))
        server.enqueue(MockResponse().setBody("[]"))
        val devices = session.withSession { api.pairedDevices() }
        assertTrue(devices.isEmpty())
        val register = server.takeRequest()
        assertEquals("/api/v1/devices/register", register.path)
        assertNull(register.getHeader("Authorization"))
        assertEquals("Bearer tok-1", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun tokenIsStoredOnlyEncrypted() = runBlocking {
        server.enqueue(token("d1", "tok-1"))
        session.ensureRegistered()
        assertEquals("d1", storage.deviceId)
        assertTrue(storage.encryptedToken!!.startsWith("enc:"))
        assertTrue(!storage.encryptedToken!!.contains("tok-1"))
    }

    @Test
    fun tamperedTokenDropsSession() {
        storage.deviceId = "d1"
        storage.encryptedToken = "garbage"
        assertNull(session.token())
        assertNull(storage.deviceId)
    }

    @Test
    fun recoversFrom401Once() = runBlocking {
        server.enqueue(token("d1", "tok-1"))
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"detail":"x"}"""))
        server.enqueue(token("d2", "tok-2"))
        server.enqueue(MockResponse().setBody("[]"))
        session.withSession { api.pairedDevices() }
        assertEquals(4, server.requestCount)
        assertEquals("d2", storage.deviceId)
    }

    @Test
    fun secondConsecutive401Surfaces() = runBlocking {
        server.enqueue(token("d1", "tok-1"))
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(token("d2", "tok-2"))
        server.enqueue(MockResponse().setResponseCode(401))
        try {
            session.withSession { api.pairedDevices() }
            fail("expected SessionUnavailableException")
        } catch (e: SessionUnavailableException) {
            assertEquals(4, server.requestCount)
        }
    }

    // OkHttp's own connection retry is off, so only IdempotentRetryInterceptor can retry.
    // DISCONNECT_AFTER_REQUEST drops the socket per request; DISCONNECT_AT_START only
    // applies to a newly accepted connection and is ignored on a kept-alive one.
    private fun retryClient() = OkHttpClient.Builder()
        .retryOnConnectionFailure(false)
        .addInterceptor(IdempotentRetryInterceptor(sleep = {}))
        .build()

    // With OkHttp's connection retry off there is no fallback between the IPv6 and
    // IPv4 addresses of "localhost", so address the IPv4 socket MockWebServer listens on.
    private fun ipv4Url(path: String) = server.url(path).newBuilder().host("127.0.0.1").build()

    @Test
    fun idempotentGetIsRetriedAfterDisconnect() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(MockResponse().setBody("[]"))
        retryClient().newCall(Request.Builder().url(ipv4Url("/api/v1/devices")).build()).execute().use {
            assertEquals(200, it.code)
            assertEquals("[]", it.body!!.string())
        }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun postIsNeverRetried() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(MockResponse().setBody("{}"))
        val request = Request.Builder()
            .url(ipv4Url("/api/v1/transfers"))
            .post("{}".toRequestBody("application/json".toMediaType()))
            .build()
        try {
            retryClient().newCall(request).execute().close()
            fail("expected IOException")
        } catch (e: java.io.IOException) {
            // expected: a POST is not replayed by the interceptor
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun backoffIsBounded() {
        val r = IdempotentRetryInterceptor(baseDelayMs = 250, maxDelayMs = 2000)
        assertEquals(250, r.backoffMs(1))
        assertEquals(500, r.backoffMs(2))
        assertEquals(2000, r.backoffMs(10))
    }

    @Test
    fun webSocketUrlFollowsScheme() {
        assertEquals("wss://api.example.com/api/v1/ws", NetworkModule.webSocketUrl("https://api.example.com/"))
        assertEquals("ws://192.0.2.10:8000/api/v1/ws", NetworkModule.webSocketUrl("http://192.0.2.10:8000/"))
        try {
            NetworkModule.webSocketUrl("ftp://x/")
            fail("expected rejection")
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun uploadStreamsExactBytesWithIdempotencyKey() = runBlocking {
        val data = ByteArray(200_000) { (it % 7).toByte() }
        val sha = TransferIo.hex(MessageDigest.getInstance("SHA-256").digest(data))
        server.enqueue(token("d1", "tok-1"))
        server.enqueue(MockResponse().setResponseCode(201).setBody(transferJson(data.size.toLong(), sha)))
        server.enqueue(MockResponse().setBody(transferJson(data.size.toLong(), sha)))
        session.ensureRegistered()
        api.createTransfer("key-1", CreateTransferRequest("b", "p.png", "image/png", data.size.toLong(), sha))
        var sent = 0L
        val body =
            StreamingRequestBody(StreamSource { ByteArrayInputStream(data) }, "image/png".toMediaType(), data.size.toLong()) { s, _ ->
                sent =
                    s
            }
        api.uploadContent("t1", body)
        server.takeRequest()
        assertEquals("key-1", server.takeRequest().getHeader("Idempotency-Key"))
        val upload = server.takeRequest()
        assertEquals("PUT", upload.method)
        assertArrayEquals(data, upload.body.readByteArray())
        assertEquals(data.size.toLong(), sent)
    }

    @Test
    fun downloadVerifiesChecksum() = runBlocking {
        val data = ByteArray(150_000) { (it % 13).toByte() }
        val sha = TransferIo.hex(MessageDigest.getInstance("SHA-256").digest(data))
        server.enqueue(token("d1", "tok-1"))
        session.ensureRegistered()
        server.enqueue(MockResponse().setBody(Buffer().write(data)))
        server.enqueue(MockResponse().setBody(Buffer().write(data)))
        val out = ByteArrayOutputStream()
        api.downloadContent("t1", "grant-1").use { TransferIo.copyVerifying(it.byteStream(), out, sha, data.size.toLong()) }
        assertArrayEquals(data, out.toByteArray())
        server.takeRequest()
        assertEquals("grant-1", server.takeRequest().getHeader("X-Download-Grant"))
        try {
            api.downloadContent("t1", "grant-2").use {
                TransferIo.copyVerifying(it.byteStream(), ByteArrayOutputStream(), "f".repeat(64), data.size.toLong())
            }
            fail("expected checksum mismatch")
        } catch (e: ChecksumMismatchException) {
            // expected: the caller deletes the pending MediaStore entry
        }
    }
}
