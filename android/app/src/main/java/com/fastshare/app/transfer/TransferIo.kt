package com.fastshare.app.transfer

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale

/** Pure JVM helpers for transfers: bounded buffers, streaming SHA-256, no full-file byte arrays. */
object TransferIo {
    const val BUFFER_BYTES = 64 * 1024

    data class Measured(val sizeBytes: Long, val sha256: String)

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { String.format(Locale.ROOT, "%02x", it) }

    /** Reads [input] to the end in 64 KB chunks and returns its size and SHA-256. */
    fun measure(input: InputStream, maxBytes: Long = Long.MAX_VALUE): Measured {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > maxBytes) throw FileTooLargeException(maxBytes)
            digest.update(buffer, 0, n)
        }
        return Measured(total, hex(digest.digest()))
    }

    /**
     * Copies [input] to [output] in 64 KB chunks while hashing, reporting progress.
     * Throws [ChecksumMismatchException] when the result differs from [expectedSha256]
     * and [SizeMismatchException] when more than [expectedSize] bytes arrive.
     * The caller deletes the destination on any exception.
     */
    fun copyVerifying(
        input: InputStream,
        output: OutputStream,
        expectedSha256: String,
        expectedSize: Long,
        isCancelled: () -> Boolean = { false },
        onProgress: (Long) -> Unit = {},
    ): Measured {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        while (true) {
            if (isCancelled()) throw TransferCancelledException()
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > expectedSize) throw SizeMismatchException(expectedSize, total)
            digest.update(buffer, 0, n)
            output.write(buffer, 0, n)
            onProgress(total)
        }
        output.flush()
        val actual = hex(digest.digest())
        if (total != expectedSize) throw SizeMismatchException(expectedSize, total)
        if (!actual.equals(expectedSha256, ignoreCase = true)) throw ChecksumMismatchException(expectedSha256, actual)
        return Measured(total, actual)
    }

    /** Display-only name: no path separators, no control characters, bounded length. */
    fun sanitizeDisplayName(raw: String, fallback: String = "photo"): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = base.filter { it >= ' ' && it != '\u007f' }
            .replace(Regex("[^A-Za-z0-9._ -]"), "_")
            .trim('.', ' ')
            .take(120)
        return cleaned.ifEmpty { fallback }
    }
}

class FileTooLargeException(val limit: Long) : Exception("file exceeds $limit bytes")

class SizeMismatchException(val expected: Long, val actual: Long) : Exception("expected $expected bytes, got $actual")

class ChecksumMismatchException(val expected: String, val actual: String) : Exception("checksum mismatch")

class TransferCancelledException : Exception("transfer cancelled")
