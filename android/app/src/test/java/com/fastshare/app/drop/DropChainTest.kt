package com.fastshare.app.drop

import android.content.ContentResolver
import android.net.Uri
import com.fastshare.app.device.CryptoStore
import com.fastshare.app.device.DeviceSession
import com.fastshare.app.device.SessionStorage
import com.fastshare.app.gallery.GalleryImage
import com.fastshare.app.gesture.GestureState
import com.fastshare.app.gesture.HandObservation
import com.fastshare.app.network.FastShareApi
import com.fastshare.app.network.NetworkModule
import com.fastshare.app.transfer.PendingMediaEntry
import com.fastshare.app.transfer.PendingMediaWriter
import com.fastshare.app.transfer.TransferIo
import com.fastshare.app.transfer.TransferRepository
import io.mockk.every
import io.mockk.mockk
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Collections
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The whole paired drop through the real classes: HandDropSession -> coordinators -> RealDropPort ->
 * TransferRepository -> HTTP. Only the backend is a fake (answers by path, so coroutine order does not
 * matter) and so are the gallery stream and MediaStore.
 */
class DropChainTest {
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
        val written = ByteArrayOutputStream()

        override fun begin(displayName: String, mimeType: String): PendingMediaEntry = object : PendingMediaEntry {
            override fun openOutput(): OutputStream = written

            override fun publish(): String {
                published = true
                return SAVED_URI
            }

            override fun discard() = Unit
        }
    }

    private lateinit var server: MockWebServer
    private lateinit var media: FakeMedia
    private lateinit var repo: TransferRepository
    private lateinit var port: RealDropPort
    private val calls: MutableList<String> = Collections.synchronizedList(mutableListOf())

    // A real PNG signature first: send() declares the type sniffed from these bytes.
    private val data = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) +
        ByteArray(80_000) { (it % 11).toByte() }
    private val sha = TransferIo.hex(MessageDigest.getInstance("SHA-256").digest(data))

    private fun q(s: String) = s.replace('~', '"')

    private fun transferJson(state: String): String = q(
        "{~transfer_id~:~t1~,~source_device_id~:~a~,~target_device_id~:~b~,~display_name~:~p.png~," +
            "~mime_type~:~image/png~,~size_bytes~:${data.size},~sha256~:~$sha~,~state~:~$state~," +
            "~created_at~:~2026-12-04T00:00:00Z~,~expires_at~:~2026-12-05T00:00:00Z~}"
    )

    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setBody(body)

    private val backend = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path.orEmpty()
            val method = request.method.orEmpty()
            if (path.endsWith("/devices/register")) {
                return json(q("{~device_id~:~a~,~token~:~tok~,~expires_at~:~2027-01-01T00:00:00Z~}"), 201)
            }
            calls += "$method ${path.substringAfter("/api/v1/transfers")}"
            return when {
                method == "POST" && path == "/api/v1/transfers" -> json(transferJson("ready"), 201)
                method == "PUT" && path.endsWith("/content") -> json(transferJson("ready"))
                method == "GET" && path.endsWith("/content") -> MockResponse().setBody(Buffer().write(data))
                path.endsWith("/hand-left") -> json(transferJson("ready"))
                path.endsWith("/cancel") -> json(transferJson("cancelled"))
                path.endsWith("/complete") -> json(transferJson("completed"))
                path.endsWith(
                    "/release"
                ) -> json(q("{~transfer~:${transferJson("ready")},~grant~:~g-1~,~expires_at~:~2026-12-05T00:00:00Z~}"))
                else -> MockResponse().setResponseCode(404)
            }
        }
    }

    @Before
    fun setUp() {
        server = MockWebServer().apply {
            dispatcher = backend
            start()
        }
        val session = DeviceSession(MemoryStorage(), PlainCrypto, deviceName = "Test", appVersion = "1.0")
        val api: FastShareApi = NetworkModule.api(NetworkModule.httpClient(session, debug = false), server.url("/").toString())
        session.api = api
        runBlocking { session.ensureRegistered() }
        val uri = mockk<Uri>(relaxed = true)
        val resolver = mockk<ContentResolver>()
        every { resolver.openInputStream(uri) } answers { ByteArrayInputStream(data) }
        media = FakeMedia()
        repo = TransferRepository(api, session, resolver, media)
        val photo = GalleryImage(9L, uri, "p.png", "image/png", data.size.toLong())
        port = RealDropPort(api, session, repo) { id -> if (id == "9") photo else null }
    }

    @After
    fun tearDown() = server.shutdown()

    private fun hand(t: Long, closed: Boolean) = HandObservation(
        timestampMs = t,
        isHandPresent = true,
        confidence = 0.9f,
        openPalmScore = if (closed) 0.1f else 0.9f,
        closedFistScore = if (closed) 0.9f else 0.1f,
        fingerCountEstimate = if (closed) 0 else 5,
        handCenterX = 0.5f,
        handCenterY = 0.5f
    )

    @Test
    fun grabReleaseClaimDownloadVerifiesAndSavesOnce() = runBlocking {
        val haptics = mutableListOf<HapticCue>()
        val saved = mutableListOf<String>()
        val drop = HandDropSession(
            this,
            port,
            port::takeClaim,
            { repo.receiveReleased(it) },
            {},
            { if (it != HapticCue.NONE) haptics += it },
            { saved += it }
        )
        drop.receiverId = "b"
        drop.onSenderState(GestureState.HOLDING, "9")
        drop.awaitIdle()
        drop.onSenderState(GestureState.RELEASED, "9")
        drop.awaitIdle()
        var t = 0L
        repeat(4) { drop.onReceiverObservation(hand(t, closed = true)).also { t += 33 } }
        repeat(4) { drop.onReceiverObservation(hand(t, closed = false)).also { t += 33 } }
        drop.awaitIdle()

        assertEquals(listOf(SAVED_URI), saved)
        assertTrue(media.published)
        assertTrue(media.written.toByteArray().contentEquals(data))
        assertEquals(
            listOf("POST ", "PUT /t1/content", "POST /t1/hand-left", "POST /release", "GET /t1/content", "POST /t1/complete"),
            calls.toList()
        )
        assertEquals(listOf(HapticCue.GRAB, HapticCue.RELEASE), haptics)
    }

    @Test
    fun cancelWhileHoldingWithdrawsOnceAndNothingIsClaimed() = runBlocking {
        val saved = mutableListOf<String>()
        val drop = HandDropSession(this, port, port::takeClaim, { repo.receiveReleased(it) }, {}, {}, { saved += it })
        drop.receiverId = "b"
        drop.onSenderState(GestureState.HOLDING, "9")
        drop.awaitIdle()
        drop.onSenderState(GestureState.CANCELLED, null)
        drop.onSenderState(GestureState.CANCELLED, null)
        drop.cancelHeld()
        drop.awaitIdle()

        assertEquals(1, calls.count { it.endsWith("/cancel") })
        assertFalse(calls.any { it.endsWith("/release") || it.endsWith("/hand-left") || it.startsWith("GET") })
        assertTrue(saved.isEmpty())
        assertFalse(media.published)
    }

    private companion object {
        const val SAVED_URI = "content://media/external/images/media/42"
    }
}
