package com.fastshare.app.drop

import com.fastshare.app.gesture.GestureState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

/**
 * Network side of the paired cross-device drop. The real implementation calls
 * POST /transfers (held=true) plus the streamed upload, /hand-left, /cancel and
 * /release; tests use a fake.
 */
interface DropPort {
    /** Creates a held transfer for [photoId] bound to [receiverId] and starts its upload. Returns the transfer id. */
    suspend fun createHeld(photoId: String, receiverId: String): String

    suspend fun handLeft(transferId: String)

    suspend fun cancel(transferId: String)

    /** Receiver side. Returns the claimed transfer id, or null when nothing matched the window. */
    suspend fun release(): String?
}

/**
 * Speculative encrypted preload started at grab, before the target is known. The receiver that
 * claims it gets the key; a failure here never blocks the held-transfer fallback.
 */
interface PreloadHook {
    /** Encrypts and pushes the photo to every online paired peer; null when no peer can take one. */
    suspend fun start(photoId: String): String?

    suspend fun discard(preloadId: String)
}

sealed interface DropEvent {
    enum class Stage { CREATE, HAND_LEFT, CANCEL, RELEASE }

    data class Holding(val photoId: String) : DropEvent

    data class WindowOpened(val transferId: String) : DropEvent

    data class Received(val transferId: String) : DropEvent

    data object NothingToReceive : DropEvent

    data class Cancelled(val transferId: String?) : DropEvent

    data class Failed(val stage: Stage, val error: Throwable) : DropEvent
}

/**
 * Source phone. It never sends on its own: the photo is only offered when the paired
 * receiver's explicit release gesture claims it on the server inside the window.
 * Local tracking loss therefore only opens that window; it never completes a transfer.
 */
class SourceDropCoordinator(
    private val scope: CoroutineScope,
    private val port: DropPort,
    private val receiverId: String,
    private val emit: (DropEvent) -> Unit
) {
    private var held: Deferred<String?>? = null

    /** Set by the session; null keeps the held-transfer flow only. */
    var preload: PreloadHook? = null

    /** Preload errors are reported here; the held transfer still runs (fallback). */
    var onPreloadFailure: (Throwable) -> Unit = {}
    private var preloading: Deferred<String?>? = null
    private val jobs = mutableListOf<Job>()

    fun onTransition(previous: GestureState, next: GestureState, heldPhotoId: String?) {
        if (!previous.carriesPhoto && next == GestureState.HOLDING && heldPhotoId != null && held == null) {
            emit(DropEvent.Holding(heldPhotoId))
            held = scope.async {
                try {
                    port.createHeld(heldPhotoId, receiverId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emit(DropEvent.Failed(DropEvent.Stage.CREATE, e))
                    null
                }
            }
            startPreload(heldPhotoId)
            return
        }
        if (previous.carriesPhoto && (next == GestureState.TRACKING_LOST || next == GestureState.RELEASED)) {
            val pending = held ?: return
            jobs += scope.launch {
                val id = pending.await() ?: return@launch
                try {
                    port.handLeft(id)
                    emit(DropEvent.WindowOpened(id))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emit(DropEvent.Failed(DropEvent.Stage.HAND_LEFT, e))
                }
            }
        }
    }

    /** Explicit cancel (mode off, cancel button): withdraws the held transfer on the server. */
    fun userCancel() {
        cancelPreload()
        val pending = held
        held = null
        if (pending == null) {
            emit(DropEvent.Cancelled(null))
            return
        }
        jobs += scope.launch {
            val id = pending.await()
            if (id != null) {
                try {
                    port.cancel(id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emit(DropEvent.Failed(DropEvent.Stage.CANCEL, e))
                    return@launch
                }
            }
            emit(DropEvent.Cancelled(id))
        }
    }

    /** Starts a new gesture. The previous held transfer stays claimable until its window or expiry ends. */
    fun reset() {
        held = null
        // A released preload stays claimable; the server closes it by claim, discard or TTL.
        preloading = null
    }

    private fun startPreload(photoId: String) {
        val hook = preload ?: return
        preloading = scope.async {
            try {
                hook.start(photoId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onPreloadFailure(e)
                null
            }
        }
    }

    /** Waits for a running upload, then discards, so no receiver keeps a copy. */
    private fun cancelPreload() {
        val pending = preloading ?: return
        val hook = preload ?: return
        preloading = null
        jobs += scope.launch {
            val id = pending.await() ?: return@launch
            try {
                hook.discard(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onPreloadFailure(e)
            }
        }
    }

    suspend fun awaitIdle() {
        held?.join()
        preloading?.join()
        jobs.toList().joinAll()
    }
}

/** Receiver phone: one release call per detected gesture, never two at once. */
class ReceiverDropCoordinator(private val scope: CoroutineScope, private val port: DropPort, private val emit: (DropEvent) -> Unit) {
    private var inFlight: Job? = null

    fun onReleaseGesture() {
        if (inFlight?.isActive == true) return
        inFlight = scope.launch {
            try {
                val id = port.release()
                emit(if (id != null) DropEvent.Received(id) else DropEvent.NothingToReceive)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emit(DropEvent.Failed(DropEvent.Stage.RELEASE, e))
            }
        }
    }

    suspend fun awaitIdle() {
        inFlight?.join()
    }
}
