package com.fastshare.app.preload

import com.fastshare.app.network.WsServerFrame
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch

/** Where preload ciphertext lands on a receiver; implemented by [PreloadReceiver]. */
interface PreloadSink {
    fun onOffer(preloadId: String, mimeType: String)

    fun onDiscard(preloadId: String)
}

/**
 * Turns preload_* socket frames into cache work on [scope] (an IO scope). An offer pulls
 * the ciphertext in the background; a discard stops that pull first, then wipes the copy,
 * so nothing is written back after the wipe. Failures go to [onFailure], never dropped.
 */
class PreloadInbox(
    private val scope: CoroutineScope,
    private val sink: () -> PreloadSink,
    private val onFailure: (preloadId: String, error: Throwable) -> Unit
) {
    private val pulls = ConcurrentHashMap<String, Job>()

    fun onFrame(frame: WsServerFrame) {
        val id = frame.preloadId ?: return
        when (frame.type) {
            "preload_offer" -> {
                val mime = frame.mimeType ?: return
                // A repeated offer (socket replay) must not start a second pull that rewrites a
                // finished copy; the entry is dropped only by discard and ids are never reused.
                if (pulls.containsKey(id)) return
                pulls[id] = scope.launch {
                    try {
                        sink().onOffer(id, mime)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        onFailure(id, e)
                    }
                }
            }
            "preload_discard" -> scope.launch {
                pulls.remove(id)?.cancelAndJoin()
                sink().onDiscard(id)
            }
        }
    }
}
