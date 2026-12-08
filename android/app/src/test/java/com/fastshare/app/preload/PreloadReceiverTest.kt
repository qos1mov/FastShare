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

    private inner class Fixture(
        tamper: Boolean = false,
        wrongHash: Boolean = false,
        sealedFor: String = me,
        private val midFull: ((PreloadReceiver) -> Unit)? = null,
        private val claimError: Exception? = null
    ) : PreloadReceiver.Port {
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

        override fun openPart(preloadId: String, part: String): InputStream {
            val data = ByteArrayInputStream(parts.getValue(part))
            val hook = midFull ?: return data
            if (part != PreloadCache.FULL) return data
            return object : InputStream() {
                private var fired = false

                private fun fire() {
                    if (!fired) {
                        fired = true
                        hook(receiver)
                    }
                }

                override fun read(): Int {
                    fire()
                    return data.read()
                }

                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    fire()
                    return data.read(b, off, len)
                }
            }
        }

        override fun claim(preloadId: String): PreloadReceiver.Claimed {
            claims++
            claimError?.let { throw it }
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

    @Test fun dropDuringTheFullDownloadNeverClaims() {
        val outcomes = mutableListOf<PreloadReceiver.Outcome>()
        val f = Fixture(midFull = { outcomes += it.onDrop(id) })
        f.receiver.onOffer(id, "image/jpeg")
        assertEquals(listOf<PreloadReceiver.Outcome>(PreloadReceiver.Outcome.NotPreloaded), outcomes)
        assertEquals(0, f.claims)
        assertTrue(f.results.isEmpty())
        assertFalse(f.entry.published)
        assertEquals(PreloadReceiver.Outcome.Saved("content://saved"), f.receiver.onDrop(id))
        assertEquals(1, f.claims)
    }

    @Test fun failedClaimFallsBackWithoutTouchingMedia() {
        val f = Fixture(claimError = java.io.IOException("offline"))
        f.receiver.onOffer(id, "image/jpeg")
        val out = f.receiver.onDrop(id)
        assertTrue(out is PreloadReceiver.Outcome.NotClaimed)
        assertEquals(1, f.claims)
        assertEquals(emptyList<Boolean>(), f.results)
        assertFalse(f.entry.published)
        assertFalse(f.entry.discarded)
        assertFalse(f.cache.has(id, PreloadCache.FULL))
    }

    @Test fun cancelledClaimIsRethrown() {
        val f = Fixture(claimError = kotlinx.coroutines.CancellationException("left screen"))
        f.receiver.onOffer(id, "image/jpeg")
        org.junit.Assert.assertThrows(kotlinx.coroutines.CancellationException::class.java) { f.receiver.onDrop(id) }
        assertEquals(emptyList<Boolean>(), f.results)
        assertFalse(f.cache.has(id, PreloadCache.FULL))
    }

    private fun cached(f: Fixture, make: () -> PreloadReceiver = { f.receiver }) =
        CachedReceiverPreload(f.cache, make, kotlinx.coroutines.Dispatchers.Unconfined)

    @Test fun cachedDropWithoutACompletePreloadFallsBackWithoutClaiming() {
        val f = Fixture()
        val r = kotlinx.coroutines.runBlocking { cached(f).drop() }
        assertEquals(com.fastshare.app.drop.PreloadDrop.Fallback(null), r)
        assertEquals(0, f.claims)
    }

    @Test fun cachedDropSavesTheVerifiedPhoto() {
        val f = Fixture()
        f.receiver.onOffer(id, "image/jpeg")
        val r = kotlinx.coroutines.runBlocking { cached(f).drop() }
        assertEquals(com.fastshare.app.drop.PreloadDrop.Saved("content://saved"), r)
        assertEquals(listOf(true), f.results)
    }

    @Test fun cachedDropOfTamperedDataIsAFailureNotAFallback() {
        val f = Fixture(tamper = true)
        f.receiver.onOffer(id, "image/jpeg")
        val r = kotlinx.coroutines.runBlocking { cached(f).drop() }
        assertTrue(r is com.fastshare.app.drop.PreloadDrop.Failed)
        assertFalse(f.entry.published)
        assertEquals(listOf(false), f.results)
    }

    @Test fun cachedDropWithAnOfflineClaimFallsBack() {
        val err = java.io.IOException("offline")
        val f = Fixture(claimError = err)
        f.receiver.onOffer(id, "image/jpeg")
        val r = kotlinx.coroutines.runBlocking { cached(f).drop() }
        assertEquals(com.fastshare.app.drop.PreloadDrop.Fallback(err), r)
        assertEquals(emptyList<Boolean>(), f.results)
    }

    @Test fun cachedDropFallsBackWhenTheReceiverCannotBeBuilt() {
        val f = Fixture()
        f.receiver.onOffer(id, "image/jpeg")
        val err = IllegalStateException("no device id")
        val r = kotlinx.coroutines.runBlocking { cached(f) { throw err }.drop() }
        assertEquals(com.fastshare.app.drop.PreloadDrop.Fallback(err), r)
        assertEquals(0, f.claims)
    }
}
