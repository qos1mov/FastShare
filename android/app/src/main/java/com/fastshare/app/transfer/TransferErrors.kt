package com.fastshare.app.transfer

import com.fastshare.app.device.SessionUnavailableException
import java.io.IOException
import retrofit2.HttpException

/** Why a transfer failed; the UI shows one message per kind. */
enum class TransferFailure {
    TOO_LARGE,
    STORAGE_FULL,
    INTEGRITY,
    NETWORK,
    RATE_LIMITED,
    SERVER,
    NOT_FOUND,
    SESSION,
    UNSUPPORTED_FORMAT,
    OTHER
}

/** Maps any transfer error (and its causes) to a [TransferFailure]. Pure Kotlin for tests. */
object TransferErrors {
    private const val MAX_DEPTH = 8
    private const val HTTP_NOT_FOUND = 404
    private const val HTTP_GONE = 410
    private const val HTTP_TOO_MANY_REQUESTS = 429
    private const val HTTP_UNSUPPORTED_MEDIA_TYPE = 415
    private const val HTTP_SERVER_ERROR = 500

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
        is SessionUnavailableException -> TransferFailure.SESSION
        is HttpException -> ofHttp(e.code())
        else -> null
    }

    private fun ofHttp(code: Int): TransferFailure = when {
        code == HTTP_NOT_FOUND || code == HTTP_GONE -> TransferFailure.NOT_FOUND
        code == HTTP_TOO_MANY_REQUESTS -> TransferFailure.RATE_LIMITED
        code == HTTP_UNSUPPORTED_MEDIA_TYPE -> TransferFailure.UNSUPPORTED_FORMAT
        code >= HTTP_SERVER_ERROR -> TransferFailure.SERVER
        else -> TransferFailure.OTHER
    }

    /** ENOSPC reaches Kotlin as an IOException whose message names the errno. */
    private fun isStorageFull(e: Throwable): Boolean {
        val message = e.message ?: return false
        return message.contains("ENOSPC") || message.contains("No space left", ignoreCase = true)
    }
}
