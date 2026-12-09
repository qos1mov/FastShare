package com.fastshare.app.drop

import com.fastshare.app.gesture.GestureConfig
import com.fastshare.app.gesture.GestureState
import com.fastshare.app.gesture.HandObservation

/** Maps a hand observation to the coarse pose the receiver's release detector needs. Pure. */
object HandPoseMapper {
    fun poseOf(obs: HandObservation, config: GestureConfig = GestureConfig()): HandPose = when {
        !obs.isHandPresent || obs.confidence < config.minConfidence -> HandPose.NONE
        obs.closedFistScore >= config.grabClosedThreshold -> HandPose.CLOSED
        obs.openPalmScore >= config.releaseOpenThreshold -> HandPose.OPEN
        else -> HandPose.OTHER
    }
}

/** Short tactile cues for the sender and receiver. The UI turns them into View.performHapticFeedback. */
enum class HapticCue { NONE, PRIME, GRAB, RELEASE, LAND, CANCEL }

object HapticCues {
    fun forTransition(previous: GestureState, next: GestureState): HapticCue = when {
        previous == next -> HapticCue.NONE
        !previous.carriesPhoto && previous != GestureState.GRAB_CONFIRMING && next == GestureState.GRAB_CONFIRMING ->
            HapticCue.PRIME
        !previous.carriesPhoto && next == GestureState.HOLDING -> HapticCue.GRAB
        previous.carriesPhoto && next == GestureState.RELEASED -> HapticCue.RELEASE
        previous.carriesPhoto && next == GestureState.CANCELLED -> HapticCue.CANCEL
        else -> HapticCue.NONE
    }
}

/** What the drop status line should say; the UI maps each kind to a string resource. */
enum class DropStatusKind { NONE, UPLOADING, WINDOW_OPEN, CANCELLED, FAILED, RECEIVED, NOTHING_TO_RECEIVE, SAVED, NO_RECEIVER }

object DropStatus {
    fun of(event: DropEvent): DropStatusKind = when (event) {
        is DropEvent.Holding -> DropStatusKind.UPLOADING
        is DropEvent.WindowOpened -> DropStatusKind.WINDOW_OPEN
        is DropEvent.Received -> DropStatusKind.RECEIVED
        DropEvent.NothingToReceive -> DropStatusKind.NOTHING_TO_RECEIVE
        is DropEvent.Cancelled -> DropStatusKind.CANCELLED
        is DropEvent.Failed -> DropStatusKind.FAILED
        is DropEvent.PreloadSaved -> DropStatusKind.SAVED
    }
}
