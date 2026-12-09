package com.fastshare.app.nearby

import com.fastshare.app.transfer.IncomingEvent
import com.fastshare.app.transfer.PendingMediaWriter
import com.fastshare.app.transfer.TransferIo
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Saves a received photo into the gallery. The bytes are hashed while they are copied; the entry is
 * published only when size and SHA-256 match what the source announced, and the radio copy is deleted.
 */
class ReceivedSaver(private val media: PendingMediaWriter) {
    suspend fun save(r: Received): String = withContext(Dispatchers.IO) {
        val entry = media.begin(TransferIo.sanitizeDisplayName(r.name), r.mime)
        try {
            r.open().use { input ->
                entry.openOutput().use { out ->
                    TransferIo.copyVerifying(input, out, expectedSha256 = r.sha256, expectedSize = r.size)
                }
            }
            entry.publish()
        } catch (e: Throwable) {
            runCatching { entry.discard() }
            throw e
        } finally {
            runCatching { r.delete() }
        }
    }
}

/** Direct sends pushed to this phone: save each one and expose it like the old server inbox did. */
class NearbyIncoming(scope: CoroutineScope, engine: NearbyEngine, private val saver: ReceivedSaver) {
    private val state = MutableStateFlow<IncomingEvent?>(null)
    val events: StateFlow<IncomingEvent?> = state

    init {
        scope.launch {
            engine.incoming.collect { r ->
                val offer = viewOf(r)
                state.value = IncomingEvent.Receiving(offer)
                state.value = try {
                    IncomingEvent.Saved(offer, saver.save(r))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    IncomingEvent.Failed(offer, e)
                }
            }
        }
    }

    fun dismiss() {
        state.value = null
    }
}

/**
 * Receiver half of the gesture drop. [release] asks the source phones; the claim it returns is kept until
 * [takeClaim] hands it to the session, which saves it with [save].
 */
class NearbyClaims(private val engine: NearbyEngine, private val saver: ReceivedSaver) {
    private val claims = ConcurrentHashMap<String, Received>()

    suspend fun release(): String? {
        val r = engine.release() ?: return null
        claims.put(r.transferId, r)?.delete?.invoke()
        return r.transferId
    }

    fun takeClaim(transferId: String): ReleaseResponse? {
        val r = claims[transferId] ?: return null
        return ReleaseResponse(viewOf(r), grant = r.transferId, expiresAt = "")
    }

    suspend fun save(claim: ReleaseResponse): String {
        val r = claims.remove(claim.grant) ?: throw IllegalStateException("the photo is no longer available")
        return saver.save(r)
    }
}

internal fun viewOf(r: Received) = TransferView(
    transferId = r.transferId,
    sourceDeviceId = r.fromDeviceId,
    targetDeviceId = "",
    displayName = r.name,
    mimeType = r.mime,
    sizeBytes = r.size,
    sha256 = r.sha256,
    state = "completed",
    createdAt = "",
    expiresAt = ""
)
