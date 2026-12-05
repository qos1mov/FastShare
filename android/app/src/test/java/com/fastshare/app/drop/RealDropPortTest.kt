package com.fastshare.app.drop

import com.fastshare.app.device.CryptoStore
import com.fastshare.app.device.DeviceSession
import com.fastshare.app.device.SessionStorage
import com.fastshare.app.network.FastShareApi
import com.fastshare.app.network.NetworkModule
import com.fastshare.app.network.ReleaseResponse
import com.fastshare.app.transfer.PendingMediaEntry
import com.fastshare.app.transfer.PendingMediaWriter
import com.fastshare.app.transfer.TransferIo
import com.fastshare.app.transfer.TransferRepository
import io.mockk.mockk
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException

/** The real DropPort against a mock server: endpoints, the 404 case and the no-second-accept download. */
class RealDropPortTest {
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

    private class FakeMedia : PendingMediaWriter {
        var published = false
        var discarded = false

        override fun begin(displayName: String, mimeType: String): PendingMediaEntry = object : PendingMediaEntry {
            override fun openOutput(): OutputStream = ByteArrayOutputStream()

            override fun publish(): String {
                published = true
                return "content://media/external/images/media/9"
            }

            override fun discard() {
                discarded = true
            }
        }
    }

    private lateinit var server: MockWebServer
    private lateinit var media: FakeMedia
    private lateinit var repo: TransferRepository
    private lateinit var port: RealDropPort

    private val data = ByteArray(50_000) { (it % 7).toByte() }
    private val sha = TransferIo.hex(MessageDigest.getInstance("SHA-256").digest(data))

    private fun q(s: String) = s.replace('~', '"')

    private fun transferJson(state: String, sha256: String = sha): String {
        val fields = listOf(
            "~transfer_id~:~t1~",
            "~source_device_id~:~a~",
            "~target_device_id~:~b~",
            "~display_name~:~p.png~",
            "~mime_type~:~image/png~",
            "~size_bytes~:${data.size}",
            "~sha256~:~$sha256~",
            "~state~:~$state~",
            "~created_at~:~2026-12-04T00:00:00Z~",
            "~expires_at~:~2026-12-05T00:00:00Z~"
        )
        return q("{" + fields.joinToString(",") + "}")
    }

    private fun releaseJson(sha256: String = sha) =
        "{~transfer~:${transferJson("ready", sha256)},~grant~:~g-1~,~expires_at~:~2026-12-05T00:00:00Z~}".replace('~', '"')

    private fun parseRelease(sha256: String = sha): ReleaseResponse =
        requireNotNull(NetworkModule.moshi.adapter(ReleaseResponse::class.java).fromJson(releaseJson(sha256)))

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        val session = DeviceSession(MemoryStorage(), PlainCrypto, deviceName = "Test", appVersion = "1.0")
        val client = NetworkModule.httpClient(session, debug = false)
        val api: FastShareApi = NetworkModule.api(client, server.url("/").toString())
        session.api = api
        val registered = q("{~device_id~:~d1~,~token~:~tok~,~expires_at~:~2027-01-01T00:00:00Z~}")
        server.enqueue(MockResponse().setResponseCode(201).setBody(registered))
        runBlocking { session.ensureRegistered() }
        server.takeRequest()
        media = FakeMedia()
        repo = TransferRepository(api, session, mockk(relaxed = true), media)
        port = RealDropPort(api, session, repo) { null }
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun releaseReturnsTheTransferIdAndKeepsTheClaimOnce() = runBlocking {
        server.enqueue(MockResponse().setBody(releaseJson()))
        assertEquals("t1", port.release())
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/v1/transfers/release", request.path)
        val claim = port.takeClaim("t1")
        assertNotNull(claim)
        assertEquals("g-1", claim!!.grant)
        assertNull(port.takeClaim("t1"))
    }

    @Test
    fun releaseWithNothingHeldIsNullNotAnError() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("{~detail~:~no held transfer to release~}".replace('~', '"')))
        assertNull(port.release())
        assertNull(port.takeClaim("t1"))
    }

    @Test
    fun releaseServerErrorIsReported() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("{}"))
        try {
            port.release()
            fail("expected HttpException")
        } catch (e: HttpException) {
            assertEquals(500, e.code())
        }
    }

    @Test
    fun claimForAnotherTransferIsNotHandedOver() = runBlocking {
        server.enqueue(MockResponse().setBody(releaseJson()))
        port.release()
        assertNull(port.takeClaim("other"))
        assertNotNull(port.takeClaim("t1"))
    }

    @Test
    fun handLeftAndCancelUseTheirEndpoints() = runBlocking {
        server.enqueue(MockResponse().setBody(transferJson("ready")))
        server.enqueue(MockResponse().setBody(transferJson("cancelled")))
        port.handLeft("t1")
        port.cancel("t1")
        assertEquals("/api/v1/transfers/t1/hand-left", server.takeRequest().path)
        assertEquals("/api/v1/transfers/t1/cancel", server.takeRequest().path)
    }

    @Test
    fun unknownPhotoFailsBeforeAnyNetworkCall() = runBlocking {
        try {
            port.createHeld("42", "b")
            fail("expected IllegalStateException")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("42"))
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun releasedDownloadSkipsAcceptAndCompletesAfterChecksum() = runBlocking {
        server.enqueue(MockResponse().setBody(Buffer().write(data)))
        server.enqueue(MockResponse().setBody(transferJson("completed")))
        val location = repo.receiveReleased(parseRelease())
        assertEquals("content://media/external/images/media/9", location)
        assertTrue(media.published)
        val download = server.takeRequest()
        assertEquals("/api/v1/transfers/t1/content", download.path)
        assertEquals("g-1", download.getHeader("X-Download-Grant"))
        assertTrue(server.takeRequest().path!!.endsWith("/complete"))
        assertEquals(3, server.requestCount)
    }

    @Test
    fun releasedDownloadWithWrongChecksumIsDiscardedAndNeverCompleted() = runBlocking {
        server.enqueue(MockResponse().setBody(Buffer().write(data)))
        try {
            repo.receiveReleased(parseRelease("0".repeat(64)))
            fail("expected a checksum failure")
        } catch (e: Exception) {
            assertFalse(media.published)
            assertTrue(media.discarded)
        }
        assertEquals(2, server.requestCount)
    }
}
