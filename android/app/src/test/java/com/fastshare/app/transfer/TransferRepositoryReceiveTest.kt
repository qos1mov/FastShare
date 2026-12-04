package com.fastshare.app.transfer

import com.fastshare.app.device.CryptoStore
import com.fastshare.app.device.DeviceSession
import com.fastshare.app.device.SessionStorage
import com.fastshare.app.network.FastShareApi
import com.fastshare.app.network.NetworkModule
import com.fastshare.app.network.TransferView
import io.mockk.mockk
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
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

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

    private val data = ByteArray(120_000) { (it % 11).toByte() }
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
        repo = TransferRepository(api, session, mockk(relaxed = true), media)
    }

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
        server.enqueue(MockResponse().setResponseCode(500).setBody("{\"detail\":\"boom\"}"))
        try {
            repo.receive(offer())
            fail("expected server error")
        } catch (e: Exception) {
            // expected: HttpException from Retrofit
        }
        assertEquals(1, media.begun)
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
}
