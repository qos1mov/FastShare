package com.fastshare.app.preload

import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Chunked AES-256-GCM (the STREAM construction) for speculative preloads.
 *
 * Every chunk is sealed on its own, so a receiver decrypts while bytes still arrive. The
 * 12-byte nonce is a random 7-byte prefix, a 4-byte chunk counter and a final-chunk flag;
 * the header is the associated data of every chunk. Reordered, dropped, truncated or
 * appended chunks therefore fail to open.
 *
 * [decrypt] writes plaintext as chunks verify, so a caller must write into a private
 * temporary file and publish it only after [decrypt] returns and the SHA-256 matches.
 */
object ContentCipher {
    const val KEY_BYTES = 32
    const val DEFAULT_CHUNK_BYTES = 64 * 1024
    const val MAX_CHUNK_BYTES = 1024 * 1024
    private const val TAG_BYTES = 16
    private const val TAG_BITS = TAG_BYTES * 8
    private const val PREFIX_BYTES = 7
    private const val MAGIC_BYTES = 4
    const val HEADER_BYTES = MAGIC_BYTES + PREFIX_BYTES + 4
    private val MAGIC = byteArrayOf(0x46, 0x53, 0x50, 0x31)
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    /** A fresh random content key; one per grab, never reused. */
    fun newKey(random: SecureRandom = SecureRandom()): ByteArray = ByteArray(KEY_BYTES).also { random.nextBytes(it) }

    /**
     * Exact ciphertext length [encrypt] produces for [plainBytes] of plaintext: the header, the
     * plaintext and one tag per chunk. An empty input is still one (final) chunk. The server relays
     * exactly this many bytes, so the source declares it before the upload starts.
     */
    fun sealedSize(plainBytes: Long, chunkBytes: Int = DEFAULT_CHUNK_BYTES): Long {
        require(plainBytes >= 0) { "negative size" }
        require(chunkBytes in 1..MAX_CHUNK_BYTES) { "bad chunk size" }
        val chunks = if (plainBytes == 0L) 1L else (plainBytes + chunkBytes - 1) / chunkBytes
        return HEADER_BYTES + plainBytes + chunks * TAG_BYTES
    }

    /** Encrypts [input] into [output]; returns the number of ciphertext bytes written. */
    fun encrypt(
        key: ByteArray,
        input: InputStream,
        output: OutputStream,
        chunkSize: Int = DEFAULT_CHUNK_BYTES,
        random: SecureRandom = SecureRandom()
    ): Long {
        requireKey(key)
        require(chunkSize in 1..MAX_CHUNK_BYTES) { "chunk size out of range" }
        val prefix = ByteArray(PREFIX_BYTES).also { random.nextBytes(it) }
        val header = ByteBuffer.allocate(HEADER_BYTES).put(MAGIC).put(prefix).putInt(chunkSize).array()
        output.write(header)
        var written = HEADER_BYTES.toLong()
        var current = ByteArray(chunkSize)
        var ahead = ByteArray(chunkSize)
        var n = readUpTo(input, current, chunkSize)
        var counter = 0
        while (true) {
            val m = if (n == chunkSize) readUpTo(input, ahead, chunkSize) else 0
            val last = m == 0
            val sealed = crypt(Cipher.ENCRYPT_MODE, key, header, prefix, counter, last, current, n)
            output.write(sealed)
            written += sealed.size
            if (last) return written
            if (counter == Int.MAX_VALUE) throw GeneralSecurityException("too many chunks")
            counter++
            val swap = current
            current = ahead
            ahead = swap
            n = m
        }
    }

    /**
     * Decrypts [input] into [output]; returns the number of plaintext bytes written.
     * Throws [GeneralSecurityException] on a wrong key or any tampering.
     */
    fun decrypt(key: ByteArray, input: InputStream, output: OutputStream): Long {
        requireKey(key)
        val header = ByteArray(HEADER_BYTES)
        if (readUpTo(input, header, HEADER_BYTES) != HEADER_BYTES) {
            throw GeneralSecurityException("truncated header")
        }
        if (!header.copyOfRange(0, MAGIC_BYTES).contentEquals(MAGIC)) {
            throw GeneralSecurityException("not a preload stream")
        }
        val prefix = header.copyOfRange(MAGIC_BYTES, MAGIC_BYTES + PREFIX_BYTES)
        val chunkSize = ByteBuffer.wrap(header, MAGIC_BYTES + PREFIX_BYTES, 4).int
        if (chunkSize !in 1..MAX_CHUNK_BYTES) throw GeneralSecurityException("bad chunk size")
        val sealedSize = chunkSize + TAG_BYTES
        var current = ByteArray(sealedSize)
        var ahead = ByteArray(sealedSize)
        var n = readUpTo(input, current, sealedSize)
        var counter = 0
        var plain = 0L
        while (true) {
            if (n < TAG_BYTES) throw GeneralSecurityException("truncated chunk")
            val m = if (n == sealedSize) readUpTo(input, ahead, sealedSize) else 0
            val last = m == 0
            val opened = crypt(Cipher.DECRYPT_MODE, key, header, prefix, counter, last, current, n)
            output.write(opened)
            plain += opened.size
            if (last) return plain
            if (counter == Int.MAX_VALUE) throw GeneralSecurityException("too many chunks")
            counter++
            val swap = current
            current = ahead
            ahead = swap
            n = m
        }
    }

    private fun requireKey(key: ByteArray) {
        require(key.size == KEY_BYTES) { "content key must be $KEY_BYTES bytes" }
    }

    private fun nonce(prefix: ByteArray, counter: Int, last: Boolean): ByteArray = ByteBuffer
        .allocate(PREFIX_BYTES + 5)
        .put(prefix)
        .putInt(counter)
        .put(if (last) 1.toByte() else 0.toByte())
        .array()

    private fun crypt(
        mode: Int,
        key: ByteArray,
        header: ByteArray,
        prefix: ByteArray,
        counter: Int,
        last: Boolean,
        data: ByteArray,
        length: Int
    ): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce(prefix, counter, last)))
        cipher.updateAAD(header)
        return cipher.doFinal(data, 0, length)
    }

    private fun readUpTo(input: InputStream, buffer: ByteArray, length: Int): Int {
        var total = 0
        while (total < length) {
            val read = input.read(buffer, total, length - total)
            if (read < 0) break
            total += read
        }
        return total
    }
}
