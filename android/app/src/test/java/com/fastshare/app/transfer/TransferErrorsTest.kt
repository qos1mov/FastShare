package com.fastshare.app.transfer

import com.fastshare.app.device.SessionUnavailableException
import java.io.IOException
import java.net.SocketTimeoutException
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class TransferErrorsTest {
    private fun http(code: Int) = HttpException(Response.error<Any>(code, "".toResponseBody(null)))

    @Test
    fun everyKindIsReachable() {
        val table = listOf(
            FileTooLargeException(10) to TransferFailure.TOO_LARGE,
            UnsupportedImageFormatException("image/gif") to TransferFailure.UNSUPPORTED_FORMAT,
            http(415) to TransferFailure.UNSUPPORTED_FORMAT,
            ChecksumMismatchException("a", "b") to TransferFailure.INTEGRITY,
            SizeMismatchException(1, 2) to TransferFailure.INTEGRITY,
            SessionUnavailableException(http(401)) to TransferFailure.SESSION,
            http(404) to TransferFailure.NOT_FOUND,
            http(410) to TransferFailure.NOT_FOUND,
            http(429) to TransferFailure.RATE_LIMITED,
            http(500) to TransferFailure.SERVER,
            http(503) to TransferFailure.SERVER,
            http(400) to TransferFailure.OTHER,
            IOException("write failed: ENOSPC (No space left on device)") to TransferFailure.STORAGE_FULL,
            SocketTimeoutException("timeout") to TransferFailure.NETWORK,
            IOException("unexpected end of stream") to TransferFailure.NETWORK,
            IllegalStateException("MediaStore insert failed") to TransferFailure.OTHER,
            TransferCancelledException() to TransferFailure.OTHER
        )
        for ((error, expected) in table) {
            assertEquals(error.toString(), expected, TransferErrors.classify(error))
        }
        assertEquals(TransferFailure.entries.toSet(), table.map { it.second }.toSet())
    }

    @Test
    fun causesAreFollowedAndSpecificKindsWin() {
        assertEquals(
            TransferFailure.STORAGE_FULL,
            TransferErrors.classify(IllegalStateException("copy", IOException("No space left on device")))
        )
        assertEquals(TransferFailure.INTEGRITY, TransferErrors.classify(IOException("wrapped", ChecksumMismatchException("a", "b"))))
        assertEquals(TransferFailure.RATE_LIMITED, TransferErrors.classify(RuntimeException(http(429))))
    }
}
