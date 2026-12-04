package com.fastshare.app.gesture

/**
 * Core gesture state machine for Hand Transfer Mode.
 *
 * This class is pure Kotlin and fully unit-testable.
 * It does not depend on Android or MediaPipe APIs.
 *
 * Design principles:
 * - Explicit states
 * - Hysteresis and confidence thresholds to reduce false positives
 * - Clear transitions only on intentional signals
 * - Recovery path when tracking is lost
 */
enum class GestureState {
    IDLE,
    HAND_DETECTED,
    APPROACHING_PHOTO,
    GRABBING,
    HOLDING,
    MOVING,
    APPROACHING_RECEIVER,
    RELEASING,
    TRANSFER_INITIATED,
    CANCELLED,
    TRACKING_LOST
}

data class HandObservation(
    val timestampMs: Long,
    val isHandPresent: Boolean,
    val confidence: Float,          // 0f..1f
    val openPalmScore: Float,       // higher = more open
    val closedFistScore: Float,     // higher = more closed / pinch
    val fingerCountEstimate: Int,   // 0..5
    val handCenterX: Float,         // normalized 0..1
    val handCenterY: Float,
    val nearPhotoId: String? = null,
    val nearReceiverId: String? = null
)

data class GestureConfig(
    val minConfidence: Float = 0.65f,
    val grabClosedThreshold: Float = 0.55f,
    val releaseOpenThreshold: Float = 0.60f,
    val minFramesForGrab: Int = 4,
    val minFramesForRelease: Int = 3,
    val trackingLostTimeoutMs: Long = 800L
)

class GestureStateMachine(
    private val config: GestureConfig = GestureConfig()
) {
    var state: GestureState = GestureState.IDLE
        private set

    private var consecutiveGrabFrames = 0
    private var consecutiveReleaseFrames = 0
    private var lastObservationTimeMs: Long = 0L
    private var heldPhotoId: String? = null

    fun heldPhotoId(): String? = heldPhotoId

    /**
     * Feed a new observation from the hand-tracking pipeline.
     * Returns the new state after applying transition rules.
     */
    fun onObservation(obs: HandObservation): GestureState {
        lastObservationTimeMs = obs.timestampMs

        if (!obs.isHandPresent || obs.confidence < config.minConfidence) {
            return handleTrackingLoss(obs.timestampMs)
        }

        return when (state) {
            GestureState.IDLE,
            GestureState.TRACKING_LOST,
            GestureState.CANCELLED -> {
                if (obs.isHandPresent) transitionTo(GestureState.HAND_DETECTED)
                else state
            }

            GestureState.HAND_DETECTED -> {
                when {
                    obs.nearPhotoId != null -> transitionTo(GestureState.APPROACHING_PHOTO)
                    else -> state
                }
            }

            GestureState.APPROACHING_PHOTO -> {
                if (obs.closedFistScore >= config.grabClosedThreshold) {
                    consecutiveGrabFrames++
                    if (consecutiveGrabFrames >= config.minFramesForGrab) {
                        heldPhotoId = obs.nearPhotoId
                        consecutiveGrabFrames = 0
                        transitionTo(GestureState.GRABBING)
                    } else state
                } else {
                    consecutiveGrabFrames = 0
                    if (obs.nearPhotoId == null) transitionTo(GestureState.HAND_DETECTED)
                    else state
                }
            }

            GestureState.GRABBING -> transitionTo(GestureState.HOLDING)

            GestureState.HOLDING,
            GestureState.MOVING -> {
                if (obs.nearReceiverId != null) {
                    transitionTo(GestureState.APPROACHING_RECEIVER)
                } else if (obs.openPalmScore >= config.releaseOpenThreshold) {
                    // User opened hand away from receiver → cancel
                    consecutiveReleaseFrames++
                    if (consecutiveReleaseFrames >= config.minFramesForRelease) {
                        heldPhotoId = null
                        consecutiveReleaseFrames = 0
                        transitionTo(GestureState.CANCELLED)
                    } else state
                } else {
                    consecutiveReleaseFrames = 0
                    if (state == GestureState.HOLDING) transitionTo(GestureState.MOVING)
                    else state
                }
            }

            GestureState.APPROACHING_RECEIVER -> {
                if (obs.openPalmScore >= config.releaseOpenThreshold) {
                    consecutiveReleaseFrames++
                    if (consecutiveReleaseFrames >= config.minFramesForRelease) {
                        consecutiveReleaseFrames = 0
                        transitionTo(GestureState.RELEASING)
                    } else state
                } else {
                    consecutiveReleaseFrames = 0
                    if (obs.nearReceiverId == null) transitionTo(GestureState.MOVING)
                    else state
                }
            }

            GestureState.RELEASING -> {
                // External system should start transfer; we move to TRANSFER_INITIATED
                transitionTo(GestureState.TRANSFER_INITIATED)
            }

            GestureState.TRANSFER_INITIATED -> state // terminal until reset
        }
    }

    fun reset() {
        state = GestureState.IDLE
        consecutiveGrabFrames = 0
        consecutiveReleaseFrames = 0
        heldPhotoId = null
    }

    private fun handleTrackingLoss(nowMs: Long): GestureState {
        if (state == GestureState.IDLE || state == GestureState.CANCELLED ||
            state == GestureState.TRANSFER_INITIATED) {
            return state
        }
        // Allow short gaps; only mark lost after timeout
        if (nowMs - lastObservationTimeMs > config.trackingLostTimeoutMs) {
            heldPhotoId = null
            consecutiveGrabFrames = 0
            consecutiveReleaseFrames = 0
            return transitionTo(GestureState.TRACKING_LOST)
        }
        return state
    }

    private fun transitionTo(newState: GestureState): GestureState {
        state = newState
        return state
    }
}
