package com.fastshare.app.nearby

import java.io.InputStream
import kotlinx.coroutines.flow.Flow

/** What the radio layer tells the engine. Everything is delivered in order on one flow. */
sealed interface LinkEvent {
    data class Found(val endpointId: String, val advertisedName: String) : LinkEvent

    data class Lost(val endpointId: String) : LinkEvent

    /** [digits] is the same 4-digit code on both screens; the user compares them when pairing. */
    data class Initiated(val endpointId: String, val advertisedName: String, val digits: String, val incoming: Boolean) : LinkEvent

    data class Result(val endpointId: String, val connected: Boolean) : LinkEvent

    data class Disconnected(val endpointId: String) : LinkEvent

    class Bytes(val endpointId: String, val data: ByteArray) : LinkEvent

    /** An incoming file payload finished. [open] reads it, [delete] removes the radio layer's copy. */
    class FileDone(val endpointId: String, val payloadId: Long, val ok: Boolean, val open: () -> InputStream, val delete: () -> Unit) :
        LinkEvent

    /** An outgoing file payload finished (sender side). */
    data class OutgoingDone(val endpointId: String, val payloadId: Long, val ok: Boolean) : LinkEvent
}

/**
 * Thin seam over the Nearby Connections client: Bluetooth discovery, Wi-Fi Direct for the bytes.
 * No server and no internet are involved. The engine only talks to this interface, so its
 * logic is unit-tested with a fake.
 */
interface NearbyLink {
    val events: Flow<LinkEvent>

    /** Starts advertising [advertisedName] and discovering other phones. Idempotent. */
    fun start(advertisedName: String)

    fun stop()

    fun requestConnection(endpointId: String, advertisedName: String)

    fun accept(endpointId: String)

    fun reject(endpointId: String)

    fun disconnect(endpointId: String)

    fun sendBytes(endpointId: String, data: ByteArray)

    /** Opens [contentUri] and wraps it as a file payload; returns its id. The bytes move on [sendFile]. */
    fun newFilePayload(contentUri: String): Long

    fun sendFile(endpointId: String, payloadId: Long)
}
