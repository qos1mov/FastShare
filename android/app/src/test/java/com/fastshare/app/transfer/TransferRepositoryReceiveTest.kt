package com.fastshare.app.transfer

import android.content.ContentResolver
import android.net.Uri
import com.fastshare.app.device.CryptoStore
import com.fastshare.app.device.DeviceSession
import com.fastshare.app.device.SessionStorage
import com.fastshare.app.network.FastShareApi
import com.fastshare.app.network.NetworkModule
import com.fastshare.app.network.TransferView
import io.mockk.every
import io.mockk.mockk
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException

/** Repository-level download tests: the pending entry is published only on a verified checksum. */
class TransferRepositoryReceiveTest {
    private lateinit var server: MockWebServer
    private lateinit var session: DeviceSession
    private lateinit var api: FastShareApi
    private lateinit var media: FakeMedia
    private lateinit var repo: TransferRepository

    private class MemoryStorage : SessionStorage {
        override var deviceId: String? = null
        override var encryptedToken: String? = null
        override fun clear() {
            deviceId = null
            encryptedToken = null
        }
    }

    private object PlainCrypto : CryptoStore {
        override fun encrypt(plain: String) = "enc:$plain"
        override fun decrypt(encoded: String) = encoded.removePrefix("enc:")
    }

    class FakeMedia : PendingMediaWriter {
        var begun = 0
        var published = false
        var discarded = false
        val written = AtomicLong()
        val bytes = ByteArrayOutputStream()

        override fun begin(displayName: String, mimeType: String): PendingMediaEntry {
            begun++
            return object : PendingMediaEntry {
                override fun openOutput(): OutputStream = object : OutputStream() {
                    override fun write(b: Int) {
                        bytes.write(b)
                        written.incrementAndGet()
                    }

                    override fun write(b: ByteArray, off: Int, len: Int) {
                        bytes.write(b, off, len)
                        written.addAndGet(len.toLong())
                    }
                }

                override fun publish(): String {
                    published = true
                    return "content://media/external/images/media/1"
                }

                override fun discard() {
                    discarded = true
                }
            }
        }
    }

    // A real PNG signature first: send() declares the type sniffed from these bytes.
    private val data = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) +
        ByteArray(120_000) { (it % 11).toByte() }
    private val sha = TransferIo.hex(MessageDigest.getInstance("SHA-256").digest(data))

    private fun offer(sha256: String = sha): TransferView = requireNotNull(
        NetworkModule.moshi.adapter(TransferView::class.java).fromJson(transferJson("offered", sha256))
    )

    private fun transferJson(state: String, sha256: String) =
        """{"transfer_id":"t1","source_device_id":"a","target_device_id":"b","display_name":"../p.png","mime_type":"image/png","size_bytes":${data.size},"sha256":"$sha256","state":"$state","created_at":"2026-12-04T00:00:00Z","expires_at":"2026-12-05T00:00:00Z"}"""

    private fun grant() = MockResponse().setBody("""{"transfer_id":"t1","grant":"g-1","expires_at":"2026-12-05T00:00:00Z"}""")

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        session = DeviceSession(MemoryStorage(), PlainCrypto, deviceName = "Test", appVersion = "1.0")
        api = NetworkModule.api(NetworkModule.httpClient(session, debug = false), server.url("/").toString())
        session.api = api
        server.enqueue(
            MockResponse().setResponseCode(201).setBody("""{"device_id":"d1","token":"tok","expires_at":"2027-01-01T00:00:00Z"}""")
        )
        runBlocking { session.ensureRegistered() }
        server.takeRequest()
        media = FakeMedia()
        repo = TransferRepository(api, session, mockk(relaxed = true), media, retry = RetryPolicy(sleep = { sleeps += it }))
    }

    private val sleeps = mutableListOf<Long>()

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun verifiedDownloadIsPublishedAndCompleted() = runBlocking {
        server.enqueue(grant())
        server.enqueue(MockResponse().setBody(Buffer().write(data)))
        server.enqueue(MockResponse().setBody(transferJson("completed", sha)))
        val location = repo.receive(offer())
        assertEquals("content://media/external/images/media/1", location)
        assertTrue(media.published)
        assertFalse(media.discarded)
        assertArrayEquals(data, media.bytes.toByteArray())
        assertEquals("/api/v1/transfers/t1/accept", server.takeRequest().path)
        assertEquals("g-1", server.takeRequest().getHeader("X-Download-Grant"))
        val complete = server.takeRequest()
        assertTrue(complete.path!!.endsWith("/complete"))
        assertTrue(complete.body.readUtf8().contains(sha))
    }

    @Test
    fun checksumMismatchDiscardsEntryAndNeverCompletes() = runBlocking {
        server.enqueue(grant())
        server.enqueue(MockResponse().setBody(Buffer().write(data)))
        try {
            repo.receive(offer(sha256 = "0".repeat(64)))
            fail("expected checksum mismatch")
        } catch (e: ChecksumMismatchException) {
            // expected
        }
        assertTrue(media.discarded)
        assertFalse(media.published)
        assertEquals(2, server.requestCount - 1) // register, accept, download; no complete
    }

    @Test
    fun serverErrorDiscardsEntry() = runBlocking {
        server.enqueue(grant())
        repeat(3) { server.enqueue(MockResponse().setResponseCode(500).setBody("{\"detail\":\"boom\"}")) }
        try {
            repo.receive(offer())
            fail("expected server error")
        } catch (e: HttpException) {
            assertEquals(500, e.code())
        }
        // Three attempts, each into its own pending entry, all discarded.
        assertEquals(3, media.begun)
        assertEquals(listOf(500L, 1000L), sleeps)
        assertTrue(media.discarded)
        assertFalse(media.published)
    }

    @Test
    fun cancellationMidDownloadDiscardsEntry() = runBlocking {
        server.enqueue(grant())
        server.enqueue(MockResponse().setBody(Buffer().write(data)).throttleBody(4096, 50, TimeUnit.MILLISECONDS))
        val job = async(Dispatchers.IO) { repo.receive(offer()) }
        withTimeout(10_000) { while (media.written.get() == 0L) delay(10) }
        job.cancel()
        runCatching { job.await() }
        assertTrue("entry must be discarded on cancel", media.discarded)
        assertFalse(media.published)
        assertTrue(media.written.get() < data.size)
    }

    @Test
    fun bodyCutMidwayIsDownloadedAgainIntoAFreshEntry() = runBlocking {
        server.enqueue(grant())
        server.enqueue(MockResponse().setBody(Buffer().write(data)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        server.enqueue(MockResponse().setBody(Buffer().write(data)))
        server.enqueue(MockResponse().setBody(transferJson("completed", sha)))
        val location = repo.receive(offer())
        assertEquals("content://media/external/images/media/1", location)
        assertEquals(2, media.begun)
        assertTrue(media.discarded)
        assertTrue(media.published)
        assertEquals(listOf(500L), sleeps)
    }

    @Test
    fun notFoundDownloadIsNotRetried() = runBlocking {
        server.enqueue(grant())
        server.enqueue(MockResponse().setResponseCode(404).setBody("{\"detail\":\"gone\"}"))
        try {
            repo.receive(offer())
            fail("expected 404")
        } catch (e: HttpException) {
            assertEquals(404, e.code())
        }
        assertEquals(1, media.begun)
        assertTrue(media.discarded)
        assertTrue(sleeps.isEmpty())
    }

    private fun sendRepo(): Pair<TransferRepository, Uri> {
        val resolver = mockk<ContentResolver>()
        val uri = mockk<Uri>(relaxed = true)
        every { resolver.openInputStream(uri) } answers { ByteArrayInputStream(data) }
        return TransferRepository(api, session, resolver, media, retry = RetryPolicy(sleep = { sleeps += it })) to uri
    }

    @Test
    fun createIsRetriedWithTheSameIdempotencyKeyAfterA503() = runBlocking {
        val (r, uri) = sendRepo()
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(201).setBody(transferJson("created", sha)))
        server.enqueue(MockResponse().setBody(transferJson("ready", sha)))
        assertTrue(r.send(uri, "b", "p.png", "image/png") is SendResult.Sent)
        val first = server.takeRequest()
        val second = server.takeRequest()
        val upload = server.takeRequest()
        assertEquals("POST", first.method)
        assertNotNull(first.getHeader("Idempotency-Key"))
        assertEquals(first.getHeader("Idempotency-Key"), second.getHeader("Idempotency-Key"))
        assertEquals("PUT", upload.method)
        assertEquals(data.size.toLong(), upload.bodySize)
        assertEquals(listOf(500L), sleeps)
    }

    @Test
    fun createHonoursRetryAfterOn429() = runBlocking {
        val (r, uri) = sendRepo()
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "2"))
        server.enqueue(MockResponse().setResponseCode(201).setBody(transferJson("created", sha)))
        server.enqueue(MockResponse().setBody(transferJson("ready", sha)))
        assertTrue(r.send(uri, "b", "p.png", "image/png") is SendResult.Sent)
        assertEquals(listOf(2000L), sleeps)
    }

    @Test
    fun createClientErrorIsNotRetried() = runBlocking {
        val (r, uri) = sendRepo()
        server.enqueue(MockResponse().setResponseCode(415).setBody("{\"detail\":\"unsupported image type\"}"))
        try {
            r.send(uri, "b", "p.heic", "image/heic")
            fail("expected 415")
        } catch (e: HttpException) {
            assertEquals(415, e.code())
        }
        assertEquals(2, server.requestCount)
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun failedUploadIsNotReplayedAndTheTransferIsWithdrawn() = runBlocking {
        val (r, uri) = sendRepo()
        server.enqueue(MockResponse().setResponseCode(201).setBody(transferJson("created", sha)))
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(MockResponse().setBody(transferJson("cancelled", sha)))
        try {
            r.send(uri, "b", "p.png", "image/png")
            fail("expected upload failure")
        } catch (e: HttpException) {
            assertEquals(500, e.code())
        }
        server.takeRequest()
        assertEquals("PUT", server.takeRequest().method)
        assertTrue(requireNotNull(server.takeRequest().path).endsWith("/cancel"))
        assertEquals(4, server.requestCount)
    }
}
