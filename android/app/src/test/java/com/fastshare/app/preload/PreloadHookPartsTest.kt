package com.fastshare.app.preload

import com.fastshare.app.network.PeerDevice
import com.fastshare.app.network.PreloadCreateRequest
import java.io.ByteArrayInputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PreloadHookPartsTest {
    private class Port : PreloadSender.Port {
        val created = mutableListOf<PreloadCreateRequest>()

        override fun create(request: PreloadCreateRequest): List<String> {
            created += request
            return request.wrappedKeys.keys.toList()
        }

        override fun upload(preloadId: String, part: String, size: Long, body: (OutputStream) -> Unit) =
            body(OutputStream.nullOutputStream())

        override fun discard(preloadId: String) = Unit
    }

    private val key = KeyWrap.encodePublicKey(KeyWrap.publicKey(KeyWrap.newKeyPair()))

    @Test
    fun sampleAndScaleTable() {
        assertEquals(1, PreviewSize.sampleSize(400, 300))
        assertEquals(1, PreviewSize.sampleSize(1023, 10))
        assertEquals(2, PreviewSize.sampleSize(1024, 10))
        assertEquals(8, PreviewSize.sampleSize(3000, 4096))
        assertEquals(400 to 300, PreviewSize.scaled(400, 300))
        assertEquals(512 to 384, PreviewSize.scaled(4000, 3000))
        assertEquals(384 to 512, PreviewSize.scaled(3000, 4000))
        assertEquals(512 to 1, PreviewSize.scaled(5000, 2))
        assertEquals(90, PreviewSize.degreesFor(6))
        assertEquals(270, PreviewSize.degreesFor(8))
        assertEquals(0, PreviewSize.degreesFor(1))
    }

    @Test
    fun onlyOnlineKeyedPeersTakeAPreload() {
        val peers = listOf(
            PeerDevice("b", "B", "android", true, key),
            PeerDevice("c", "C", "android", false, key),
            PeerDevice("d", "D", "android", true, null)
        )
        assertEquals(listOf("b"), PreloadPeers.from(peers).map { it.deviceId })
    }

    @Test
    fun noEligiblePeerMeansNoPreloadAndThePhotoIsNeverOpened() = runBlocking {
        val port = Port()
        val hook = ApiPreloadHook(PreloadSender(port), {
            fail("photo opened")
            null
        }, { emptyList() }, {}, Dispatchers.Unconfined)
        assertNull(hook.start("p1"))
        assertTrue(port.created.isEmpty())
    }

    @Test
    fun missingPhotoThrowsSoTheFallbackIsReported() = runBlocking {
        val peers = listOf(PeerDevice("b", "B", "android", true, key))
        val hook = ApiPreloadHook(PreloadSender(Port()), { null }, { peers }, {}, Dispatchers.Unconfined)
        try {
            hook.start("p1")
            fail("expected failure")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("p1"))
        }
    }

    @Test
    fun eligiblePeerGetsAPreloadAndDiscardIsForwarded() = runBlocking {
        val port = Port()
        val discarded = mutableListOf<String>()
        val peers = listOf(PeerDevice("b", "B", "android", true, key))
        val bytes = ByteArray(100) { it.toByte() }
        val photo = PreloadSender.Photo("image/jpeg", ByteArray(10), bytes.size.toLong()) { ByteArrayInputStream(bytes) }
        val hook = ApiPreloadHook(PreloadSender(port), { photo }, { peers }, { discarded += it }, Dispatchers.Unconfined)
        val id = hook.start("p1")
        assertEquals(listOf("b"), port.created.single().wrappedKeys.keys.toList())
        hook.discard(id!!)
        assertEquals(listOf(id), discarded)
    }
}
