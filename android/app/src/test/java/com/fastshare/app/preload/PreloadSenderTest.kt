package com.fastshare.app.preload

import com.fastshare.app.network.PreloadCreateRequest
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PreloadSenderTest {
    private val b = KeyWrap.newKeyPair()
    private val c = KeyWrap.newKeyPair()
    private val full = ByteArray(200_000) { (it * 31).toByte() }
    private val preview = ByteArray(3_000) { (it * 7).toByte() }
    private val dec = Base64.getUrlDecoder()

    private class FakePort(val failOn: String? = null) : PreloadSender.Port {
        var request: PreloadCreateRequest? = null
        val parts = mutableMapOf<String, ByteArray>()
        val discarded = mutableListOf<String>()

        override fun create(request: PreloadCreateRequest): List<String> {
            this.request = request
            return request.wrappedKeys.keys.sorted()
        }

        override fun upload(preloadId: String, part: String, size: Long, body: (OutputStream) -> Unit) {
            if (part == failOn) throw IOException("network down")
            val out = ByteArrayOutputStream()
            body(out)
            assertEquals("declared $part size", size, out.size().toLong())
            parts[part] = out.toByteArray()
        }

        override fun discard(preloadId: String) {
            discarded += preloadId
        }
    }

    private fun photo(size: Long = full.size.toLong()) = PreloadSender.Photo("image/jpeg", preview, size) { ByteArrayInputStream(full) }

    private fun peers() = listOf(
        PreloadSender.Peer("dev-b", KeyWrap.publicKey(b)),
        PreloadSender.Peer("dev-c", KeyWrap.publicKey(c))
    )

    private fun sha(x: ByteArray) = MessageDigest.getInstance("SHA-256").digest(x)

    private fun open(key: ByteArray, sealed: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        ContentCipher.decrypt(key, ByteArrayInputStream(sealed), out)
        return out.toByteArray()
    }

    @Test
    fun eachPeerOpensOnlyItsOwnBundleAndGetsThePhotoBack() {
        val port = FakePort()
        val started = PreloadSender(port).start(photo(), peers())!!
        val req = port.request!!
        assertTrue(Regex("^[0-9a-f]{32}$").matches(started.preloadId))
        assertEquals(started.preloadId, req.preloadId)
        assertEquals(listOf("dev-b", "dev-c"), started.recipients)
        for ((id, keyset) in listOf("dev-b" to b, "dev-c" to c)) {
            val sealed = dec.decode(req.wrappedKeys.getValue(id))
            val bundle = KeyWrap.unwrapBundle(sealed, keyset, KeyWrap.context(req.preloadId, id))
            assertArrayEquals(sha(full), bundle.fullSha256)
            assertArrayEquals(sha(preview), bundle.previewSha256)
            assertArrayEquals(full, open(bundle.contentKey, port.parts.getValue("full")))
            assertArrayEquals(preview, open(bundle.contentKey, port.parts.getValue("preview")))
        }
        val forC = dec.decode(req.wrappedKeys.getValue("dev-c"))
        assertThrows(GeneralSecurityException::class.java) {
            KeyWrap.unwrapBundle(forC, b, KeyWrap.context(req.preloadId, "dev-c"))
        }
        val forB = dec.decode(req.wrappedKeys.getValue("dev-b"))
        assertThrows(GeneralSecurityException::class.java) {
            KeyWrap.unwrapBundle(forB, b, KeyWrap.context("0".repeat(32), "dev-b"))
        }
    }

    @Test
    fun noPeersMeansNoPreload() {
        val port = FakePort()
        assertNull(PreloadSender(port).start(photo(), emptyList()))
        assertNull(port.request)
    }

    @Test
    fun failedUploadDiscardsAndRethrows() {
        val port = FakePort(failOn = PreloadSender.FULL)
        assertThrows(IOException::class.java) { PreloadSender(port).start(photo(), peers()) }
        assertEquals(listOf(port.request!!.preloadId), port.discarded)
    }

    @Test
    fun wrongDeclaredSizeIsRefusedBeforeCreate() {
        val port = FakePort()
        assertThrows(IllegalStateException::class.java) {
            PreloadSender(port).start(photo(full.size + 1L), peers())
        }
        assertNull(port.request)
    }

    @Test
    fun everyGrabGetsAFreshIdAndKey() {
        val p1 = FakePort()
        val p2 = FakePort()
        PreloadSender(p1).start(photo(), peers())
        PreloadSender(p2).start(photo(), peers())
        assertNotEquals(p1.request!!.preloadId, p2.request!!.preloadId)
        assertNotEquals(p1.request!!.wrappedKeys, p2.request!!.wrappedKeys)
        assertTrue(!p1.parts.getValue("full").contentEquals(p2.parts.getValue("full")))
    }
}
