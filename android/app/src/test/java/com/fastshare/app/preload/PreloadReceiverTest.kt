package com.fastshare.app.preload

import com.fastshare.app.transfer.PendingMediaEntry
import com.fastshare.app.transfer.PendingMediaWriter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PreloadReceiverTest {
    @get:Rule val tmp = TemporaryFolder()
    private val id = "c".repeat(32)
    private val me = "dev-b"
    private val keyset = KeyWrap.newKeyPair()
    private val photo = ByteArray(100) { it.toByte() }
    private val preview = ByteArray(10) { 7 }

    private class FakeEntry : PendingMediaEntry {
        val bytes = ByteArrayOutputStream()
        var published = false
        var discarded = false

        override fun openOutput(): OutputStream = bytes

        override fun publish(): String {
            published = true
            return "content://saved"
        }

        override fun discard() {
            discarded = true
        }
    }

    private inner class Fixture(tamper: Boolean = false, wrongHash: Boolean = false, sealedFor: String = me) : PreloadReceiver.Port {
        val key = ContentCipher.newKey()
        val parts = mutableMapOf<String, ByteArray>()
        val results = mutableListOf<Boolean>()
        var claims = 0
        val entry = FakeEntry()
        val wrapped: String

        init {
            parts[PreloadCache.PREVIEW] = seal(preview)
            parts[PreloadCache.FULL] = seal(photo).also { if (tamper) it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
            val hash = MessageDigest.getInstance("SHA-256").digest(if (wrongHash) preview else photo)
            val bundle = KeyBundle(key, hash, MessageDigest.getInstance("SHA-256").digest(preview))
            val sealed = KeyWrap.wrapBundle(bundle, KeyWrap.publicKey(keyset), KeyWrap.context(id, sealedFor))
            wrapped = Base64.getUrlEncoder().encodeToString(sealed)
        }

        private fun seal(plain: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            ContentCipher.encrypt(key, ByteArrayInputStream(plain), out, chunkSize = 16)
            return out.toByteArray()
        }

        override fun openPart(preloadId: String, part: String): InputStream = ByteArrayInputStream(parts.getValue(part))

        override fun claim(preloadId: String): PreloadReceiver.Claimed {
            claims++
            return PreloadReceiver.Claimed("dev-a", wrapped)
        }

        override fun reportResult(preloadId: String, saved: Boolean) {
            results += saved
        }

        val cache = PreloadCache(tmp.root)
        val receiver = PreloadReceiver(me, keyset, cache, PendingMediaWriter { _, _ -> entry }, this)
    }

    @Test fun verifiedPhotoIsSavedAndTheCacheIsWiped() {
        val f = Fixture()
        f.receiver.onOffer(id, "image/jpeg")
        assertTrue(f.cache.has(id, PreloadCache.FULL))
        assertEquals(PreloadReceiver.Outcome.Saved("content://saved"), f.receiver.onDrop(id))
        assertArrayEquals(photo, f.entry.bytes.toByteArray())
        assertTrue(f.entry.published)
        assertEquals(listOf(true), f.results)
        assertFalse(f.cache.has(id, PreloadCache.FULL))
    }

    @Test fun tamperedCiphertextIsNeverSavedAndBoomerangs() {
        val f = Fixture(tamper = true)
        f.receiver.onOffer(id, "image/jpeg")
        assertEquals(PreloadReceiver.Outcome.Failed, f.receiver.onDrop(id))
        assertFalse(f.entry.published)
        assertTrue(f.entry.discarded)
        assertEquals(listOf(false), f.results)
        assertFalse(f.cache.has(id, PreloadCache.FULL))
    }

    @Test fun hashMismatchIsNeverSaved() {
        val f = Fixture(wrongHash = true)
        f.receiver.onOffer(id, "image/jpeg")
        assertEquals(PreloadReceiver.Outcome.Failed, f.receiver.onDrop(id))
        assertFalse(f.entry.published)
        assertEquals(listOf(false), f.results)
    }

    @Test fun keySealedForAnotherDeviceDoesNotOpen() {
        val f = Fixture(sealedFor = "dev-c")
        f.receiver.onOffer(id, "image/jpeg")
        assertEquals(PreloadReceiver.Outcome.Failed, f.receiver.onDrop(id))
        assertFalse(f.entry.published)
    }

    @Test fun discardWipesTheCopyAndNeverClaims() {
        val f = Fixture()
        f.receiver.onOffer(id, "image/jpeg")
        f.receiver.onDiscard(id)
        assertFalse(f.cache.has(id, PreloadCache.FULL))
        assertFalse(f.cache.has(id, PreloadCache.PREVIEW))
        assertEquals(PreloadReceiver.Outcome.NotPreloaded, f.receiver.onDrop(id))
        assertEquals(0, f.claims)
        assertTrue(f.results.isEmpty())
    }
}
