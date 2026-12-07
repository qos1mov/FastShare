package com.fastshare.app.transfer

import java.io.ByteArrayInputStream
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ImageMimeTest {
    private fun bytes(vararg b: Int): ByteArray = ByteArray(b.size) { b[it].toByte() } + ByteArray(8)

    private fun ftyp(brand: String): ByteArray = byteArrayOf(0, 0, 0, 0x18) + "ftyp".toByteArray() + brand.toByteArray() + ByteArray(4)

    private val png = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    @Test
    fun detectsEveryFormatTheServerAccepts() {
        assertEquals("image/jpeg", ImageMime.detect(bytes(0xFF, 0xD8, 0xFF, 0xE1)))
        assertEquals("image/png", ImageMime.detect(png))
        assertEquals("image/webp", ImageMime.detect("RIFF".toByteArray() + ByteArray(4) + "WEBPVP8 ".toByteArray()))
        assertEquals("image/heic", ImageMime.detect(ftyp("heic")))
        assertEquals("image/heic", ImageMime.detect(ftyp("hevx")))
        assertEquals("image/heif", ImageMime.detect(ftyp("mif1")))
        assertEquals("image/heif", ImageMime.detect(ftyp("msf1")))
    }

    @Test
    fun unknownOrTruncatedHeadsAreNotGuessed() {
        assertNull(ImageMime.detect("GIF89a".toByteArray() + ByteArray(10)))
        assertNull(ImageMime.detect(ftyp("avif")))
        assertNull(ImageMime.detect(ByteArray(0)))
        assertNull(ImageMime.detect(byteArrayOf(0x89.toByte(), 0x50, 0x4E)))
        assertNull(ImageMime.detect("RIFF".toByteArray() + ByteArray(4) + "WAVE".toByteArray()))
    }

    @Test
    fun aMislabelledPhotoDeclaresWhatItReallyIs() {
        assertEquals("image/png", ImageMime.resolve(png, "image/jpeg"))
        assertEquals("image/heic", ImageMime.resolve(ftyp("heic"), "image/jpeg"))
    }

    @Test
    fun anUnsupportedFormatFailsBeforeAnyUploadWithItsOwnKind() {
        val e = assertThrows(UnsupportedImageFormatException::class.java) {
            ImageMime.resolve("GIF89a".toByteArray() + ByteArray(10), "image/gif")
        }
        assertEquals("image/gif", e.label)
        assertEquals(TransferFailure.UNSUPPORTED_FORMAT, TransferErrors.classify(e))
        assertEquals(TransferFailure.UNSUPPORTED_FORMAT, TransferErrors.classify(RuntimeException("send", e)))
    }

    @Test
    fun readHeadCollectsSixteenBytesFromAOneByteAtATimeStream() {
        val data = ByteArray(40) { it.toByte() }
        val head = ImageMime.readHead(OneByteStream(data))
        assertArrayEquals(data.copyOf(ImageMime.SNIFF_BYTES), head)
    }

    @Test
    fun readHeadStopsAtTheEndOfAShortFile() {
        assertEquals(5, ImageMime.readHead(ByteArrayInputStream(ByteArray(5))).size)
        assertEquals(0, ImageMime.readHead(ByteArrayInputStream(ByteArray(0))).size)
    }

    private class OneByteStream(private val data: ByteArray) : InputStream() {
        private var pos = 0

        override fun read(): Int = if (pos < data.size) data[pos++].toInt() and 0xFF else -1

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            val c = read()
            if (c < 0) return -1
            b[off] = c.toByte()
            return 1
        }
    }
}
