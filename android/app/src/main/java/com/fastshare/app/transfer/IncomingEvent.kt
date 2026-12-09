package com.fastshare.app.transfer

import com.fastshare.app.nearby.TransferView

/** What the gallery shows about a photo sent straight to this phone. */
sealed interface IncomingEvent {
    val offer: TransferView

    data class Receiving(override val offer: TransferView) : IncomingEvent

    data class Saved(override val offer: TransferView, val uri: String) : IncomingEvent

    data class Failed(override val offer: TransferView, val error: Throwable) : IncomingEvent
}
