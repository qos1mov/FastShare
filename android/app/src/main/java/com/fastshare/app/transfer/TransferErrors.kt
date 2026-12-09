package com.fastshare.app.transfer

import com.fastshare.app.nearby.PeerOfflineException
import com.fastshare.app.nearby.TransferIncompleteException
import java.io.IOException

/** Why a transfer failed; the UI shows one message per kind. */
enum class TransferFailure {
    TOO_LARGE,
    STORAGE_FULL,
    INTEGRITY,
    NETWORK,
    PEER_OFFLINE,
    UNSUPPORTED_FORMAT,
    OTHER
}

/** Maps any transfer error (and its causes) to a [TransferFailure]. Pure Kotlin for tests. */
object TransferErrors {
    private const val MAX_DEPTH = 8

    fun classify(error: Throwable): TransferFailure {
        val chain = generateSequence(error) { it.cause }.take(MAX_DEPTH).toList()
        for (e in chain) {
            specific(e)?.let { return it }
        }
        if (chain.any(::isStorageFull)) return TransferFailure.STORAGE_FULL
        if (chain.any { it is IOException }) return TransferFailure.NETWORK
        return TransferFailure.OTHER
    }

    private fun specific(e: Throwable): TransferFailure? = when (e) {
        is FileTooLargeException -> TransferFailure.TOO_LARGE
        is UnsupportedImageFormatException -> TransferFailure.UNSUPPORTED_FORMAT
        is ChecksumMismatchException, is SizeMismatchException -> TransferFailure.INTEGRITY
        is PeerOfflineException -> TransferFailure.PEER_OFFLINE
        is TransferIncompleteException -> TransferFailure.NETWORK
        else -> null
    }

    /** ENOSPC reaches Kotlin as an IOException whose message names the errno. */
    private fun isStorageFull(e: Throwable): Boolean {
        val message = e.message ?: return false
        return message.contains("ENOSPC") || message.contains("No space left", ignoreCase = true)
    }
}
