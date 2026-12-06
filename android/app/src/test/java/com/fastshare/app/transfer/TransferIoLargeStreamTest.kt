package com.fastshare.app.transfer

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 50 MB through TransferIo from a generated stream: the file is never held in memory,
 * every read and write stays within one 64 KB buffer, and size and SHA-256 are exact.
 */
class TransferIoLargeStreamTest {

    private class GeneratedStream(private val size: Long) : InputStream() {
        var pos = 0L
        var reads = 0
        var maxRequest = 0

        override fun read(): Int {
            reads++
            check(reads < MAX_CALLS) { "read loop did not terminate" }
            return if (pos >= size) -1 else byteAt(pos++)
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            reads++
            check(reads < MAX_CALLS) { "read loop did not terminate" }
            maxRequest = maxOf(maxRequest, len)
            if (pos >= size) return -1
            val n = minOf(len.toLong(), size - pos).toInt()
            for (k in 0 until n) b[off + k] = byteAt(pos + k).toByte()
            pos += n
            return n
        }
    }

    private class CountingSink : OutputStream() {
        var total = 0L
        var maxWrite = 0
        val digest: MessageDigest = MessageDigest.getInstance("SHA-256")

        override fun write(b: Int) {
            total++
            maxWrite = maxOf(maxWrite, 1)
            digest.update(b.toByte())
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            total += len
            maxWrite = maxOf(maxWrite, len)
            digest.update(b, off, len)
        }
    }

    @Test
    fun measureStreams50MbInBoundedChunks() {
        val stream = GeneratedStream(SIZE)
        val measured = TransferIo.measure(stream)
        assertEquals(SIZE, measured.sizeBytes)
        assertEquals(expectedSha, measured.sha256)
        assertTrue("max read ${stream.maxRequest}", stream.maxRequest in 1..MAX_CHUNK)
        assertTrue("reads ${stream.reads}", stream.reads >= (SIZE / MAX_CHUNK).toInt())
    }

    @Test
    fun copyVerifyingStreams50MbInBoundedChunks() {
        val stream = GeneratedStream(SIZE)
        val sink = CountingSink()
        var last = 0L
        var monotonic = true
        val measured = TransferIo.copyVerifying(stream, sink, expectedSha, SIZE, onProgress = { done ->
            if (done < last) monotonic = false
            last = done
        })
        assertEquals(SIZE, measured.sizeBytes)
        assertEquals(expectedSha, measured.sha256)
        assertEquals(SIZE, sink.total)
        assertEquals(expectedSha, TransferIo.hex(sink.digest.digest()))
        assertEquals(SIZE, last)
        assertTrue("progress went backwards", monotonic)
        assertTrue("max read ${stream.maxRequest}", stream.maxRequest in 1..MAX_CHUNK)
        assertTrue("max write ${sink.maxWrite}", sink.maxWrite in 1..MAX_CHUNK)
    }

    @Test(expected = ChecksumMismatchException::class)
    fun copyVerifyingRejects50MbWithWrongSha() {
        TransferIo.copyVerifying(GeneratedStream(SIZE), CountingSink(), "0".repeat(64), SIZE)
    }

    companion object {
        private const val SIZE = 50L * 1024 * 1024
        private const val MAX_CALLS = 10_000_000

        /** Fixed on purpose: a larger TransferIo buffer must fail this test. */
        private const val MAX_CHUNK = 64 * 1024

        fun byteAt(i: Long): Int = ((i * 31) xor (i ushr 11)).toInt() and 0xff

        /** Reference digest computed independently of TransferIo, chunk by chunk. */
        val expectedSha: String by lazy {
            val digest = MessageDigest.getInstance("SHA-256")
            val chunk = ByteArray(8192)
            var pos = 0L
            while (pos < SIZE) {
                val n = minOf(chunk.size.toLong(), SIZE - pos).toInt()
                for (k in 0 until n) chunk[k] = byteAt(pos + k).toByte()
                digest.update(chunk, 0, n)
                pos += n
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
