package com.fastshare.app.ui

import androidx.annotation.StringRes
import com.fastshare.app.R
import com.fastshare.app.transfer.TransferFailure

/** One message per transfer failure kind (values/ and values-uz/). */
@StringRes
fun TransferFailure.messageRes(): Int = when (this) {
    TransferFailure.TOO_LARGE -> R.string.gallery_too_large
    TransferFailure.STORAGE_FULL -> R.string.transfer_error_storage_full
    TransferFailure.INTEGRITY -> R.string.transfer_error_integrity
    TransferFailure.NETWORK -> R.string.error_network
    TransferFailure.PEER_OFFLINE -> R.string.error_peer_offline
    TransferFailure.UNSUPPORTED_FORMAT -> R.string.transfer_error_unsupported_format
    TransferFailure.OTHER -> R.string.transfer_failed
}
