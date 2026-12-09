package com.fastshare.app.transfer

import com.fastshare.app.nearby.PeerOfflineException
import com.fastshare.app.nearby.TransferIncompleteException
import java.io.IOException
import java.net.SocketTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Test

class TransferErrorsTest {
    @Test
    fun everyKindIsReachable() {
        val table = listOf(
            FileTooLargeException(10) to TransferFailure.TOO_LARGE,
            UnsupportedImageFormatException("image/gif") to TransferFailure.UNSUPPORTED_FORMAT,
            ChecksumMismatchException("a", "b") to TransferFailure.INTEGRITY,
            SizeMismatchException(1, 2) to TransferFailure.INTEGRITY,
            PeerOfflineException("B") to TransferFailure.PEER_OFFLINE,
            TransferIncompleteException() to TransferFailure.NETWORK,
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
        assertEquals(TransferFailure.PEER_OFFLINE, TransferErrors.classify(RuntimeException(PeerOfflineException("B"))))
    }
}
