package com.fastshare.app.drop

import com.fastshare.app.gesture.GestureState
import com.fastshare.app.gesture.HandObservation
import org.junit.Assert.assertEquals
import org.junit.Test

class HandDropLogicTest {
    private fun obs(present: Boolean = true, conf: Float = 0.9f, open: Float = 0f, closed: Float = 0f) = HandObservation(
        timestampMs = 1L,
        isHandPresent = present,
        confidence = conf,
        openPalmScore = open,
        closedFistScore = closed,
        fingerCountEstimate = 0,
        handCenterX = 0.5f,
        handCenterY = 0.5f
    )

    @Test
    fun poseNoneWhenHandMissingOrUncertain() {
        assertEquals(HandPose.NONE, HandPoseMapper.poseOf(obs(present = false, closed = 1f)))
        assertEquals(HandPose.NONE, HandPoseMapper.poseOf(obs(conf = 0.3f, open = 1f)))
    }

    @Test
    fun poseClosedOpenAndOther() {
        assertEquals(HandPose.CLOSED, HandPoseMapper.poseOf(obs(closed = 0.8f, open = 0.2f)))
        assertEquals(HandPose.OPEN, HandPoseMapper.poseOf(obs(open = 0.9f, closed = 0.1f)))
        assertEquals(HandPose.OTHER, HandPoseMapper.poseOf(obs(open = 0.5f, closed = 0.5f).copy(closedFistScore = 0.4f)))
    }

    @Test
    fun closedThenOpenFiresTheReceiverDetectorOnce() {
        val d = ReceiverReleaseDetector()
        var fired = 0
        var t = 0L
        repeat(4) { if (d.onFrame(t, HandPoseMapper.poseOf(obs(closed = 0.9f))).also { t += 33 }) fired++ }
        repeat(5) { if (d.onFrame(t, HandPoseMapper.poseOf(obs(open = 0.9f))).also { t += 33 }) fired++ }
        assertEquals(1, fired)
    }

    @Test
    fun hapticOnGrabReleaseAndCancelOnly() {
        assertEquals(HapticCue.PRIME, HapticCues.forTransition(GestureState.IDLE, GestureState.GRAB_CONFIRMING))
        assertEquals(HapticCue.NONE, HapticCues.forTransition(GestureState.GRAB_CONFIRMING, GestureState.GRAB_CONFIRMING))
        assertEquals(HapticCue.GRAB, HapticCues.forTransition(GestureState.GRAB_CONFIRMING, GestureState.HOLDING))
        assertEquals(HapticCue.RELEASE, HapticCues.forTransition(GestureState.RELEASE_CONFIRMING, GestureState.RELEASED))
        assertEquals(HapticCue.CANCEL, HapticCues.forTransition(GestureState.HOLDING, GestureState.CANCELLED))
        assertEquals(HapticCue.NONE, HapticCues.forTransition(GestureState.HOLDING, GestureState.HOLDING))
        assertEquals(HapticCue.NONE, HapticCues.forTransition(GestureState.HOLDING, GestureState.NEAR_RECEIVER))
        assertEquals(HapticCue.NONE, HapticCues.forTransition(GestureState.HOLDING, GestureState.TRACKING_LOST))
        assertEquals(HapticCue.NONE, HapticCues.forTransition(GestureState.IDLE, GestureState.CANCELLED))
    }

    @Test
    fun everyDropEventHasAStatus() {
        assertEquals(DropStatusKind.UPLOADING, DropStatus.of(DropEvent.Holding("p")))
        assertEquals(DropStatusKind.WINDOW_OPEN, DropStatus.of(DropEvent.WindowOpened("t")))
        assertEquals(DropStatusKind.RECEIVED, DropStatus.of(DropEvent.Received("t")))
        assertEquals(DropStatusKind.NOTHING_TO_RECEIVE, DropStatus.of(DropEvent.NothingToReceive))
        assertEquals(DropStatusKind.CANCELLED, DropStatus.of(DropEvent.Cancelled(null)))
        assertEquals(DropStatusKind.FAILED, DropStatus.of(DropEvent.Failed(DropEvent.Stage.CREATE, RuntimeException())))
    }
}
