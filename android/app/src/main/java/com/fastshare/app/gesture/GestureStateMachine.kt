package com.fastshare.app.gesture

/**
 * Gesture state machine for Hand Transfer Mode.
 *
 * Pure Kotlin with no Android, CameraX or MediaPipe types, so every rule is
 * unit-testable with synthetic observations.
 *
 * Safety rules enforced by the transition table:
 * - Low confidence is treated exactly like a missing hand.
 * - Losing the hand while a photo is held times out to CANCELLED and clears the
 *   photo. It never falls through to a release.
 * - Grab and release each need a configured number of consecutive stable frames.
 * - Duplicate and backwards timestamps are dropped and never restart a timeout.
 * - RELEASED and CANCELLED are terminal; only [GestureStateMachine.reset] leaves them.
 */
enum class GestureState {
    IDLE,
    HAND_DETECTED,
    APPROACHING_PHOTO,
    GRAB_CONFIRMING,
    HOLDING,
    NEAR_RECEIVER,
    RELEASE_CONFIRMING,
    RELEASED,
    CANCELLED,
    TRACKING_LOST;

    val isTerminal: Boolean get() = this == RELEASED || this == CANCELLED

    val carriesPhoto: Boolean
        get() = this == HOLDING || this == NEAR_RECEIVER || this == RELEASE_CONFIRMING
}

/** One observation of the hand. Scores are 0f..1f; timestamps must be monotonic. */
data class HandObservation(
    val timestampMs: Long,
    val isHandPresent: Boolean,
    val confidence: Float,
    val openPalmScore: Float,
    val closedFistScore: Float,
    val fingerCountEstimate: Int,
    val handCenterX: Float,
    val handCenterY: Float,
    val nearPhotoId: String? = null,
    val nearReceiverId: String? = null,
    /** Filtered, latency-compensated palm pose in view coordinates; null when no hand is tracked. */
    val pose: HandPoseSample? = null
)

sealed interface GestureEvent {
    data class Observation(val observation: HandObservation) : GestureEvent

    /** Clock tick with no frame, so a stalled camera is still detected. */
    data class Tick(val timestampMs: Long) : GestureEvent

    /** Explicit user cancellation (mode off, back pressed). */
    data object Cancel : GestureEvent
}

/** Thresholds. Hysteresis is subtracted from an entry threshold to get its exit threshold. */
data class GestureConfig(
    val minConfidence: Float = 0.65f,
    val grabClosedThreshold: Float = 0.55f,
    val grabHysteresis: Float = 0.10f,
    val releaseOpenThreshold: Float = 0.60f,
    val releaseHysteresis: Float = 0.10f,
    val minFramesForGrab: Int = 4,
    val minFramesForRelease: Int = 3,
    val minFramesForReceiverLoss: Int = 2,
    val minFramesForPhotoLoss: Int = 2,
    val trackingLostTimeoutMs: Long = 800L,
    val edgeExitMargin: Float = 0.25f
) {
    init {
        require(minConfidence in 0f..1f) { "minConfidence must be in 0..1" }
        require(grabClosedThreshold in 0f..1f) { "grabClosedThreshold must be in 0..1" }
        require(releaseOpenThreshold in 0f..1f) { "releaseOpenThreshold must be in 0..1" }
        require(grabHysteresis >= 0f && releaseHysteresis >= 0f) { "hysteresis must be >= 0" }
        require(minFramesForGrab >= 1 && minFramesForRelease >= 1) { "frame counts must be >= 1" }
        require(minFramesForReceiverLoss >= 1 && minFramesForPhotoLoss >= 1) { "loss counts must be >= 1" }
        require(edgeExitMargin in 0f..0.5f) { "edgeExitMargin must be in 0..0.5" }
        require(trackingLostTimeoutMs > 0L) { "trackingLostTimeoutMs must be > 0" }
    }

    val grabExitThreshold: Float get() = (grabClosedThreshold - grabHysteresis).coerceAtLeast(0f)
    val releaseExitThreshold: Float get() = (releaseOpenThreshold - releaseHysteresis).coerceAtLeast(0f)
}

enum class DroppedFrameReason { DUPLICATE_TIMESTAMP, BACKWARDS_TIMESTAMP, TERMINAL_STATE }

class GestureStateMachine(private val config: GestureConfig = GestureConfig()) {

    var state: GestureState = GestureState.IDLE
        private set

    private var heldPhotoId: String? = null
    private var candidatePhotoId: String? = null
    private var receiverId: String? = null

    private var grabFrames = 0
    private var releaseFrames = 0
    private var receiverLossFrames = 0
    private var photoLossFrames = 0

    private var lastObservationTimeMs: Long? = null
    private var lastHandPresentTimeMs: Long? = null

    private var droppedFrames = 0
    private var lastDropReason: DroppedFrameReason? = null

    fun heldPhotoId(): String? = heldPhotoId

    fun receiverId(): String? = receiverId

    fun droppedFrameCount(): Int = droppedFrames

    fun lastDropReason(): DroppedFrameReason? = lastDropReason

    private var lastHandX = 0.5f
    private var lastHandY = 0.5f

    fun onObservation(observation: HandObservation): GestureState = onEvent(GestureEvent.Observation(observation))

    fun onTick(timestampMs: Long): GestureState = onEvent(GestureEvent.Tick(timestampMs))

    fun onEvent(event: GestureEvent): GestureState {
        if (state.isTerminal && event !is GestureEvent.Cancel) {
            drop(DroppedFrameReason.TERMINAL_STATE)
            return state
        }
        return when (event) {
            is GestureEvent.Cancel -> cancel()
            is GestureEvent.Tick -> onTimestamp(event.timestampMs, null)
            is GestureEvent.Observation -> onTimestamp(event.observation.timestampMs, event.observation)
        }
    }

    fun reset() {
        state = GestureState.IDLE
        heldPhotoId = null
        receiverId = null
        clearProgress()
        lastObservationTimeMs = null
        lastHandPresentTimeMs = null
        lastHandX = 0.5f
        lastHandY = 0.5f
        droppedFrames = 0
        lastDropReason = null
    }

    private fun drop(reason: DroppedFrameReason) {
        droppedFrames++
        lastDropReason = reason
    }

    private fun cancel(): GestureState {
        if (state.isTerminal || state == GestureState.IDLE) return state
        clearProgress()
        heldPhotoId = null
        receiverId = null
        return transitionTo(GestureState.CANCELLED)
    }

    private fun onTimestamp(timestampMs: Long, observation: HandObservation?): GestureState {
        val previous = lastObservationTimeMs
        if (previous != null) {
            if (timestampMs == previous) {
                drop(DroppedFrameReason.DUPLICATE_TIMESTAMP)
                return state
            }
            if (timestampMs < previous) {
                drop(DroppedFrameReason.BACKWARDS_TIMESTAMP)
                return state
            }
        }
        // Read the last time a hand was seen before advancing the clock (audit G1).
        val lastHandSeen = lastHandPresentTimeMs
        lastObservationTimeMs = timestampMs

        val confident = observation != null &&
            observation.isHandPresent &&
            observation.confidence >= config.minConfidence
        if (!confident) return onMissingHand(timestampMs, lastHandSeen, fromFrame = observation != null)

        val seen = requireNotNull(observation)
        lastHandPresentTimeMs = timestampMs
        lastHandX = seen.handCenterX
        lastHandY = seen.handCenterY
        return onHand(seen)
    }

    private fun onMissingHand(nowMs: Long, lastHandSeenMs: Long?, fromFrame: Boolean): GestureState {
        grabFrames = 0
        releaseFrames = 0
        if (state == GestureState.IDLE || state == GestureState.TRACKING_LOST) return state
        val elapsed = if (lastHandSeenMs == null) Long.MAX_VALUE else nowMs - lastHandSeenMs
        if (elapsed <= config.trackingLostTimeoutMs) return state

        clearProgress()
        receiverId = null
        return if (state.carriesPhoto && fromFrame && leftNearEdge()) {
            // The hand carried the photo out of the frame toward the other phone: open the window.
            // A stalled camera (tick) or a hand lost mid-frame still cancels.
            transitionTo(GestureState.TRACKING_LOST)
        } else if (state.carriesPhoto) {
            heldPhotoId = null
            transitionTo(GestureState.CANCELLED)
        } else {
            transitionTo(GestureState.TRACKING_LOST)
        }
    }

    private fun onHand(obs: HandObservation): GestureState = when (state) {
        GestureState.IDLE, GestureState.TRACKING_LOST -> onAcquired(obs)
        GestureState.HAND_DETECTED -> onAcquired(obs)
        GestureState.APPROACHING_PHOTO -> onApproachingPhoto(obs)
        GestureState.GRAB_CONFIRMING -> onGrabConfirming(obs)
        GestureState.HOLDING -> onHolding(obs)
        GestureState.NEAR_RECEIVER -> onNearReceiver(obs)
        GestureState.RELEASE_CONFIRMING -> onReleaseConfirming(obs)
        GestureState.RELEASED, GestureState.CANCELLED -> state
    }

    private fun onAcquired(obs: HandObservation): GestureState {
        // A photo is only ever picked up by a fresh grab, so nothing is held here.
        heldPhotoId = null
        receiverId = null
        val photo = obs.nearPhotoId
        if (photo == null) {
            candidatePhotoId = null
            return transitionTo(GestureState.HAND_DETECTED)
        }
        candidatePhotoId = photo
        photoLossFrames = 0
        transitionTo(GestureState.APPROACHING_PHOTO)
        // The first closed frame over a photo already counts toward the grab (audit G2).
        return onApproachingPhoto(obs)
    }

    private fun onPhotoLost(fallback: GestureState): GestureState {
        photoLossFrames++
        grabFrames = 0
        if (photoLossFrames < config.minFramesForPhotoLoss) return transitionTo(fallback)
        candidatePhotoId = null
        photoLossFrames = 0
        return transitionTo(GestureState.HAND_DETECTED)
    }

    private fun onApproachingPhoto(obs: HandObservation): GestureState {
        val photo = obs.nearPhotoId ?: return onPhotoLost(GestureState.APPROACHING_PHOTO)
        photoLossFrames = 0
        candidatePhotoId = photo
        if (obs.closedFistScore < config.grabClosedThreshold) {
            grabFrames = 0
            return state
        }
        grabFrames = 1
        return if (grabFrames >= config.minFramesForGrab) confirmGrab(photo) else transitionTo(GestureState.GRAB_CONFIRMING)
    }

    private fun onGrabConfirming(obs: HandObservation): GestureState {
        val photo = obs.nearPhotoId ?: return onPhotoLost(GestureState.APPROACHING_PHOTO)
        photoLossFrames = 0
        if (photo != candidatePhotoId) {
            // Moving onto another photo restarts the grab.
            candidatePhotoId = photo
            grabFrames = 0
            return transitionTo(GestureState.APPROACHING_PHOTO)
        }
        if (obs.closedFistScore < config.grabExitThreshold) {
            grabFrames = 0
            return transitionTo(GestureState.APPROACHING_PHOTO)
        }
        grabFrames++
        // HOLDING is reached on the frame that completes the count (audit G3).
        return if (grabFrames >= config.minFramesForGrab) confirmGrab(photo) else state
    }

    private fun confirmGrab(photoId: String): GestureState {
        heldPhotoId = photoId
        clearProgress()
        return transitionTo(GestureState.HOLDING)
    }

    private fun onHolding(obs: HandObservation): GestureState {
        val receiver = obs.nearReceiverId
        if (receiver != null) {
            receiverId = receiver
            receiverLossFrames = 0
            releaseFrames = 0
            transitionTo(GestureState.NEAR_RECEIVER)
            return onNearReceiver(obs)
        }
        receiverId = null
        if (obs.openPalmScore < config.releaseOpenThreshold) {
            releaseFrames = 0
            return state
        }
        // A closed hand that opens is a drop, wherever it happens. Nothing is sent by this alone: the
        // paired phone's own open hand must claim the photo inside the window, so a wrong drop sends nothing.
        releaseFrames++
        if (releaseFrames < config.minFramesForRelease) return state
        return confirmRelease()
    }

    private fun onReceiverLost(fallback: GestureState): GestureState {
        receiverLossFrames++
        releaseFrames = 0
        if (receiverLossFrames < config.minFramesForReceiverLoss) return transitionTo(fallback)
        receiverId = null
        receiverLossFrames = 0
        return transitionTo(GestureState.HOLDING)
    }

    private fun onNearReceiver(obs: HandObservation): GestureState {
        val receiver = obs.nearReceiverId ?: return onReceiverLost(GestureState.NEAR_RECEIVER)
        receiverLossFrames = 0
        receiverId = receiver
        if (obs.openPalmScore < config.releaseOpenThreshold) {
            releaseFrames = 0
            return state
        }
        releaseFrames = 1
        return if (releaseFrames >= config.minFramesForRelease) confirmRelease() else transitionTo(GestureState.RELEASE_CONFIRMING)
    }

    private fun onReleaseConfirming(obs: HandObservation): GestureState {
        val receiver = obs.nearReceiverId ?: return onReceiverLost(GestureState.NEAR_RECEIVER)
        receiverLossFrames = 0
        if (receiver != receiverId) {
            // A release must finish over the receiver it started on.
            receiverId = receiver
            releaseFrames = 0
            return transitionTo(GestureState.NEAR_RECEIVER)
        }
        if (obs.openPalmScore < config.releaseExitThreshold) {
            releaseFrames = 0
            return transitionTo(GestureState.NEAR_RECEIVER)
        }
        releaseFrames++
        return if (releaseFrames >= config.minFramesForRelease) confirmRelease() else state
    }

    private fun confirmRelease(): GestureState {
        clearProgress()
        // heldPhotoId and receiverId stay set so the caller can read what was released and where.
        return transitionTo(GestureState.RELEASED)
    }

    private fun leftNearEdge(): Boolean {
        val m = config.edgeExitMargin
        return lastHandX <= m || lastHandX >= 1f - m || lastHandY <= m || lastHandY >= 1f - m
    }

    private fun clearProgress() {
        grabFrames = 0
        releaseFrames = 0
        receiverLossFrames = 0
        photoLossFrames = 0
        candidatePhotoId = null
    }

    private fun transitionTo(newState: GestureState): GestureState {
        if (newState == state) return state
        check(newState in LEGAL_TRANSITIONS.getValue(state)) { "Illegal gesture transition: $state -> $newState" }
        state = newState
        return state
    }

    companion object {
        /** The complete transition table; any other move fails loudly. */
        val LEGAL_TRANSITIONS: Map<GestureState, Set<GestureState>> = mapOf(
            GestureState.IDLE to setOf(GestureState.HAND_DETECTED, GestureState.APPROACHING_PHOTO),
            GestureState.HAND_DETECTED to setOf(
                GestureState.APPROACHING_PHOTO,
                GestureState.TRACKING_LOST,
                GestureState.CANCELLED
            ),
            GestureState.APPROACHING_PHOTO to setOf(
                GestureState.HAND_DETECTED,
                GestureState.GRAB_CONFIRMING,
                GestureState.HOLDING,
                GestureState.TRACKING_LOST,
                GestureState.CANCELLED
            ),
            GestureState.GRAB_CONFIRMING to setOf(
                GestureState.APPROACHING_PHOTO,
                GestureState.HAND_DETECTED,
                GestureState.HOLDING,
                GestureState.TRACKING_LOST,
                GestureState.CANCELLED
            ),
            GestureState.HOLDING to
                setOf(GestureState.NEAR_RECEIVER, GestureState.RELEASED, GestureState.TRACKING_LOST, GestureState.CANCELLED),
            GestureState.NEAR_RECEIVER to setOf(
                GestureState.HOLDING,
                GestureState.RELEASE_CONFIRMING,
                GestureState.RELEASED,
                GestureState.TRACKING_LOST,
                GestureState.CANCELLED
            ),
            GestureState.RELEASE_CONFIRMING to setOf(
                GestureState.NEAR_RECEIVER,
                GestureState.HOLDING,
                GestureState.RELEASED,
                GestureState.TRACKING_LOST,
                GestureState.CANCELLED
            ),
            GestureState.RELEASED to emptySet(),
            GestureState.CANCELLED to emptySet(),
            GestureState.TRACKING_LOST to setOf(
                GestureState.HAND_DETECTED,
                GestureState.APPROACHING_PHOTO,
                GestureState.CANCELLED
            )
        )
    }
}
