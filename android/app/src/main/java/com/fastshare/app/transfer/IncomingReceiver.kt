package com.fastshare.app.transfer

import com.fastshare.app.network.TransferView
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Remembers which offers this process already took, so a resync never receives one twice. */
class OfferInbox {
    private val seen = mutableSetOf<String>()

    @Synchronized
    fun fresh(items: List<TransferView>): List<TransferView> = items.filter { seen.add(it.transferId) }
}

sealed interface IncomingEvent {
    val offer: TransferView

    data class Receiving(override val offer: TransferView) : IncomingEvent

    data class Saved(override val offer: TransferView, val uri: String) : IncomingEvent

    data class Failed(override val offer: TransferView, val error: Throwable) : IncomingEvent
}

/**
 * Receiver side of a non-gesture send. Every resync lists the waiting offers and receives the
 * new ones one at a time: accept, download, SHA-256 check and save (see [TransferRepository.receive]).
 * Only paired phones can address this device, so offers are taken without a prompt.
 */
class IncomingReceiver(
    private val scope: CoroutineScope,
    private val fetch: suspend () -> List<TransferView>,
    private val receive: suspend (TransferView) -> String
) {
    private val inbox = OfferInbox()
    private val mutex = Mutex()
    private val state = MutableStateFlow<IncomingEvent?>(null)
    val events: StateFlow<IncomingEvent?> = state

    fun resync(): Job = scope.launch {
        mutex.withLock {
            val items = try {
                fetch()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            for (offer in inbox.fresh(items)) {
                state.value = IncomingEvent.Receiving(offer)
                state.value = try {
                    IncomingEvent.Saved(offer, receive(offer))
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
