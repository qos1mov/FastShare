package com.fastshare.app.lan

import com.fastshare.app.preload.PreloadCache
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanServedPartsTest {
    private val root = Files.createTempDirectory("served").toFile()
    private val cache = PreloadCache(root)
    private val served = LanServedParts(cache)
    private val id = "0123456789abcdef0123456789abcdef"

    /** The bytes a peer fetches are byte-for-byte the ciphertext that went to the relay. */
    @Test
    fun theKeptCopyIsExactlyWhatTheUploadStreamed() {
        val ciphertext = ByteArray(4096) { (it * 31).toByte() }
        val uploaded = ByteArrayOutputStream()

        val kept = served.keep(id, PreloadCache.FULL) { out: OutputStream ->
            // The real port writes the same bytes to the relay sink and to the cache.
            out.write(ciphertext)
            uploaded.write(ciphertext)
        }

        assertTrue(kept)
        val file = served.open(id, LanPartProtocol.Part.FULL)
        assertArrayEquals(ciphertext, file!!.readBytes())
        assertArrayEquals(uploaded.toByteArray(), file.readBytes())
    }

    /** A part this device never held is not offered, so a peer gets a clean "no" and uses the relay. */
    @Test
    fun aPartThatWasNeverKeptIsNotOffered() {
        assertNull(served.open(id, LanPartProtocol.Part.FULL))

        served.keep(id, PreloadCache.PREVIEW) { it.write(ByteArray(8) { 7 }) }

        assertNull(served.open(id, LanPartProtocol.Part.FULL))
        assertTrue(served.open(id, LanPartProtocol.Part.PREVIEW) != null)
    }

    /** An empty file (a write that died at the first byte) counts as not held, never as a valid part. */
    @Test
    fun anEmptyFileIsNotOffered() {
        served.keep(id, PreloadCache.FULL) { }

        assertNull(served.open(id, LanPartProtocol.Part.FULL))
    }

    /** A failed write never propagates: the relay upload must not break because the copy failed. */
    @Test
    fun aFailedCopyIsReportedWithoutThrowing() {
        val kept = served.keep(id, PreloadCache.FULL) { throw IOException("disk full") }

        assertFalse(kept)
    }

    /** A bad id cannot walk out of the cache directory, on either side. */
    @Test
    fun badIdsAreRefusedAndNeverEscapeTheCache() {
        assertFalse(served.keep("../../etc", PreloadCache.FULL) { it.write(1) })
        assertNull(served.open("../../etc", LanPartProtocol.Part.FULL))
    }

    /** Discard removes the served copy, so a cancelled grab leaves nothing fetchable. */
    @Test
    fun discardRemovesWhatWasServed() {
        served.keep(id, PreloadCache.FULL) { it.write(ByteArray(64)) }
        assertTrue(served.open(id, LanPartProtocol.Part.FULL) != null)

        cache.discard(id)

        assertNull(served.open(id, LanPartProtocol.Part.FULL))
    }
}
