package com.fastshare.app.drop

import com.fastshare.app.gesture.GestureState
import com.fastshare.app.gesture.HandObservation
import com.fastshare.app.network.ReleaseResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

/**
 * Glue between the gesture state and the drop. All calls come from the main thread and the scope is
 * the main scope, so the callbacks run on the main thread too.
 * - Sender: a grab creates one held transfer; a release opens the window. A direct cancel, or a hand
 *   lost while it holds the photo (GestureStateMachine turns that into CANCELLED), withdraws it.
 *   The sender never completes anything.
 * - Receiver: a closed-then-open hand calls release once; the claim is downloaded, SHA-256 verified
 *   and saved by [save], which publishes only on a checksum match.
 */
class HandDropSession(
    private val scope: CoroutineScope,
    private val port: DropPort,
    private val takeClaim: (String) -> ReleaseResponse?,
    private val save: suspend (ReleaseResponse) -> String,
    private val onStatus: (DropStatusKind) -> Unit,
    private val onHaptic: (HapticCue) -> Unit,
    private val onSaved: (String) -> Unit,
    private val onFailure: (Throwable) -> Unit = {},
    /** A preload was skipped or failed while the held transfer still runs; never dropped. */
    private val onPreloadFallback: (Throwable) -> Unit = onFailure
) {
    /** The paired phone the photo is bound to; null until the Devices list has one. */
    @Volatile
    var receiverId: String? = null

    /** Grab-time encrypted preload; null keeps the held transfer only (also the fallback). */
    @Volatile
    var preloadHook: PreloadHook? = null

    /** Receiver side: the hidden preload cache tried before the held transfer. */
    @Volatile
    var receiverPreload: ReceiverPreload? = null

    private var source: SourceDropCoordinator? = null
    private var sourceFor: String? = null
    private val receiver = ReceiverDropCoordinator(scope, port, ::onEvent)
    private val detector = ReceiverReleaseDetector()
    private val saves = mutableListOf<Job>()
    private var previous = GestureState.IDLE

    fun reset() {
        previous = GestureState.IDLE
        detector.reset()
        source?.reset()
    }

    /** Sender: feed every gesture state; [heldPhotoId] is the photo the state machine holds. */
    fun onSenderState(next: GestureState, heldPhotoId: String?) {
        val before = previous
        previous = next
        onHaptic(HapticCues.forTransition(before, next))
        if (before == next) return
        if (!before.carriesPhoto && next == GestureState.HOLDING && receiverId == null) {
            onStatus(DropStatusKind.NO_RECEIVER)
            return
        }
        val coordinator = coordinator() ?: return
        coordinator.onTransition(before, next, heldPhotoId)
        if (before.carriesPhoto && next == GestureState.CANCELLED) coordinator.userCancel()
        // The released transfer stays claimable on the server; the next grab starts a new one (audit B-8).
        if (before.carriesPhoto && next == GestureState.RELEASED) coordinator.reset()
        // The window is open on the server; the next grab starts a new transfer.
        if (before.carriesPhoto && next == GestureState.TRACKING_LOST) coordinator.reset()
    }

    /** Receiver: feed every observation; the release call fires once per closed-then-open gesture. */
    fun onReceiverObservation(obs: HandObservation) {
        if (!detector.onFrame(obs.timestampMs, HandPoseMapper.poseOf(obs))) return
        receiver.preload = receiverPreload
        receiver.onPreloadFallback = onPreloadFallback
        receiver.onReleaseGesture()
    }

    /** Mode switched off or screen left: withdraw a held transfer that nobody claimed. */
    fun cancelHeld() {
        if (previous.carriesPhoto) source?.userCancel()
    }

    suspend fun awaitIdle() {
        source?.awaitIdle()
        receiver.awaitIdle()
        saves.toList().joinAll()
    }

    private fun coordinator(): SourceDropCoordinator? {
        val id = receiverId ?: return null
        if (source == null || sourceFor != id) {
            source = SourceDropCoordinator(scope, port, id, ::onEvent)
            sourceFor = id
        }
        source?.preload = preloadHook
        source?.onPreloadFailure = onPreloadFallback
        return source
    }

    private fun onEvent(event: DropEvent) {
        onStatus(DropStatus.of(event))
        if (event is DropEvent.Failed) onFailure(event.error)
        if (event is DropEvent.PreloadSaved) onSaved(event.location)
        if (event !is DropEvent.Received) return
        val claim = takeClaim(event.transferId) ?: return
        saves += scope.launch {
            try {
                onSaved(save(claim))
                onStatus(DropStatusKind.SAVED)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onFailure(e)
                onStatus(DropStatusKind.FAILED)
            }
        }
    }
}
