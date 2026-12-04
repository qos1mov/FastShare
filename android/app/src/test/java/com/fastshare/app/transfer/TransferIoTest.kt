package com.fastshare.app.transfer

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class TransferIoTest {
    private val data = ByteArray(300_000) { (it % 251).toByte() }
    private val sha = TransferIo.hex(MessageDigest.getInstance("SHA-256").digest(data))

    @Test
    fun measureReturnsSizeAndSha() {
        val m = TransferIo.measure(ByteArrayInputStream(data))
        assertEquals(data.size.toLong(), m.sizeBytes)
        assertEquals(sha, m.sha256)
    }

    @Test(expected = FileTooLargeException::class)
    fun measureRejectsOversize() {
        TransferIo.measure(ByteArrayInputStream(data), maxBytes = 1000)
    }

    @Test
    fun copyVerifyingCopiesExactBytesAndReportsProgress() {
        val out = ByteArrayOutputStream()
        var last = 0L
        TransferIo.copyVerifying(ByteArrayInputStream(data), out, sha, data.size.toLong(), onProgress = { last = it })
        assertArrayEquals(data, out.toByteArray())
        assertEquals(data.size.toLong(), last)
    }

    @Test(expected = ChecksumMismatchException::class)
    fun copyVerifyingRejectsWrongSha() {
        TransferIo.copyVerifying(ByteArrayInputStream(data), ByteArrayOutputStream(), "0".repeat(64), data.size.toLong())
    }

    @Test(expected = SizeMismatchException::class)
    fun copyVerifyingRejectsShortBody() {
        TransferIo.copyVerifying(ByteArrayInputStream(data), ByteArrayOutputStream(), sha, data.size + 1L)
    }

    @Test(expected = SizeMismatchException::class)
    fun copyVerifyingRejectsLongBody() {
        TransferIo.copyVerifying(ByteArrayInputStream(data), ByteArrayOutputStream(), sha, data.size - 1L)
    }

    @Test(expected = TransferCancelledException::class)
    fun copyVerifyingStopsOnCancel() {
        TransferIo.copyVerifying(ByteArrayInputStream(data), ByteArrayOutputStream(), sha, data.size.toLong(), isCancelled = { true })
    }

    @Test
    fun sanitizeStripsPathsAndControlChars() {
        assertEquals("passwd", TransferIo.sanitizeDisplayName("../../etc/passwd"))
        assertEquals("a.jpg", TransferIo.sanitizeDisplayName("..\\dir\\a.jpg"))
        assertEquals("x_y.png", TransferIo.sanitizeDisplayName("x\u0000?y.png".replace("\u0000", "")))
        assertEquals("photo", TransferIo.sanitizeDisplayName("..."))
        assertEquals(120, TransferIo.sanitizeDisplayName("a".repeat(500)).length)
    }
}
