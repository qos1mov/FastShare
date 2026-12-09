package com.fastshare.app.gesture

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class GestureStateMachineTest {

    private val config = GestureConfig(
        minConfidence = 0.6f,
        grabClosedThreshold = 0.5f,
        grabHysteresis = 0.1f,
        releaseOpenThreshold = 0.55f,
        releaseHysteresis = 0.1f,
        minFramesForGrab = 3,
        minFramesForRelease = 2,
        minFramesForReceiverLoss = 2,
        minFramesForPhotoLoss = 2,
        trackingLostTimeoutMs = TIMEOUT
    )

    private lateinit var sm: GestureStateMachine
    private var now = 1000L

    @Before
    fun setup() {
        sm = GestureStateMachine(config)
        now = 1000L
    }

    private fun obs(
        t: Long,
        present: Boolean = true,
        conf: Float = 0.9f,
        open: Float = 0.2f,
        closed: Float = 0.2f,
        photo: String? = null,
        receiver: String? = null
    ) = HandObservation(
        timestampMs = t,
        isHandPresent = present,
        confidence = conf,
        openPalmScore = open,
        closedFistScore = closed,
        fingerCountEstimate = if (present) 5 else 0,
        handCenterX = 0.5f,
        handCenterY = 0.5f,
        nearPhotoId = photo,
        nearReceiverId = receiver
    )

    private fun missing(t: Long) = obs(t, present = false, conf = 0f)

    /** Feeds one frame STEP ms after the previous one. */
    private fun frame(
        open: Float = 0.2f,
        closed: Float = 0.2f,
        photo: String? = null,
        receiver: String? = null,
        conf: Float = 0.9f
    ): GestureState {
        now += STEP
        return sm.onObservation(obs(now, conf = conf, open = open, closed = closed, photo = photo, receiver = receiver))
    }

    private fun toHolding(photo: String = "p1") {
        frame(photo = photo)
        repeat(3) { frame(photo = photo, closed = 0.9f) }
        assertEquals(GestureState.HOLDING, sm.state)
        assertEquals(photo, sm.heldPhotoId())
    }

    private fun toNearReceiver(receiver: String = "devB") {
        toHolding()
        assertEquals(GestureState.NEAR_RECEIVER, frame(receiver = receiver, closed = 0.7f))
        assertEquals(receiver, sm.receiverId())
    }

    private fun toReleased() {
        toNearReceiver()
        frame(receiver = "devB", open = 0.8f, closed = 0.1f)
        assertEquals(GestureState.RELEASED, frame(receiver = "devB", open = 0.85f, closed = 0.1f))
    }

    // Detection and approach

    @Test
    fun startsInIdle() {
        assertEquals(GestureState.IDLE, sm.state)
        assertNull(sm.heldPhotoId())
    }

    @Test
    fun detectsHandWithoutPhoto() {
        assertEquals(GestureState.HAND_DETECTED, frame())
    }

    @Test
    fun firstFrameNearPhotoGoesToApproachingPhoto() {
        assertEquals(GestureState.APPROACHING_PHOTO, frame(photo = "p1"))
    }

    @Test
    fun firstClosedFrameOverPhotoStartsGrabConfirming() {
        assertEquals(GestureState.GRAB_CONFIRMING, frame(photo = "p1", closed = 0.9f))
        assertNull(sm.heldPhotoId())
    }

    // Grab

    @Test
    fun grabRequiresConsecutiveFrames() {
        assertEquals(GestureState.APPROACHING_PHOTO, frame(photo = "p1"))
        frame(photo = "p1", closed = 0.8f)
        frame(photo = "p1", closed = 0.8f)
        assertEquals(GestureState.GRAB_CONFIRMING, sm.state)
        assertEquals(GestureState.HOLDING, frame(photo = "p1", closed = 0.8f))
        assertEquals("p1", sm.heldPhotoId())
    }

    @Test
    fun grabNotConfirmedBeforeMinFrames() {
        frame(photo = "p1")
        frame(photo = "p1", closed = 0.9f)
        frame(photo = "p1", closed = 0.9f)
        assertEquals(GestureState.GRAB_CONFIRMING, sm.state)
        assertNull(sm.heldPhotoId())
    }

    @Test
    fun scoreBelowGrabEntryThresholdDoesNotStartGrab() {
        frame(photo = "p1")
        repeat(5) { assertEquals(GestureState.APPROACHING_PHOTO, frame(photo = "p1", closed = 0.45f)) }
    }

    @Test
    fun grabHysteresisAcceptsScoreBetweenThresholds() {
        frame(photo = "p1")
        frame(photo = "p1", closed = 0.9f)
        assertEquals(GestureState.GRAB_CONFIRMING, frame(photo = "p1", closed = 0.45f))
        assertEquals(GestureState.HOLDING, frame(photo = "p1", closed = 0.45f))
    }

    @Test
    fun scoreBelowGrabExitThresholdRestartsCount() {
        frame(photo = "p1")
        frame(photo = "p1", closed = 0.9f)
        frame(photo = "p1", closed = 0.9f)
        assertEquals(GestureState.APPROACHING_PHOTO, frame(photo = "p1", closed = 0.35f))
        frame(photo = "p1", closed = 0.9f)
        assertEquals(GestureState.GRAB_CONFIRMING, frame(photo = "p1", closed = 0.9f))
        assertEquals(GestureState.HOLDING, frame(photo = "p1", closed = 0.9f))
    }

    @Test
    fun switchingPhotoDuringGrabRestartsOnNewPhoto() {
        frame(photo = "p1")
        frame(photo = "p1", closed = 0.9f)
        frame(photo = "p1", closed = 0.9f)
        assertEquals(GestureState.APPROACHING_PHOTO, frame(photo = "p2", closed = 0.9f))
        frame(photo = "p2", closed = 0.9f)
        frame(photo = "p2", closed = 0.9f)
        assertEquals(GestureState.HOLDING, frame(photo = "p2", closed = 0.9f))
        assertEquals("p2", sm.heldPhotoId())
    }

    @Test
    fun singleFrameWithoutPhotoDoesNotAbortApproach() {
        frame(photo = "p1")
        assertEquals(GestureState.APPROACHING_PHOTO, frame())
    }

    @Test
    fun photoLostForTwoFramesReturnsToHandDetected() {
        frame(photo = "p1")
        frame()
        assertEquals(GestureState.HAND_DETECTED, frame())
    }

    @Test
    fun photoLostDuringGrabFallsBackThenToHandDetected() {
        frame(photo = "p1")
        frame(photo = "p1", closed = 0.9f)
        assertEquals(GestureState.APPROACHING_PHOTO, frame(closed = 0.9f))
        assertEquals(GestureState.HAND_DETECTED, frame(closed = 0.9f))
        assertNull(sm.heldPhotoId())
    }

    @Test
    fun minFramesForGrabOfOneHoldsOnFirstClosedFrame() {
        val m = GestureStateMachine(config.copy(minFramesForGrab = 1))
        assertEquals(GestureState.HOLDING, m.onObservation(obs(10L, photo = "p1", closed = 0.9f)))
        assertEquals("p1", m.heldPhotoId())
    }

    // Holding and release

    @Test
    fun holdingMovesToNearReceiver() {
        toNearReceiver()
        assertEquals("p1", sm.heldPhotoId())
    }

    @Test
    fun releaseNearReceiverReleasesPhoto() {
        toReleased()
        assertEquals("p1", sm.heldPhotoId())
        assertEquals("devB", sm.receiverId())
    }

    @Test
    fun singleOpenFrameNearReceiverOnlyConfirms() {
        toNearReceiver()
        assertEquals(GestureState.RELEASE_CONFIRMING, frame(receiver = "devB", open = 0.8f))
        assertEquals("p1", sm.heldPhotoId())
    }

    @Test
    fun releaseHysteresisAcceptsScoreBetweenThresholds() {
        toNearReceiver()
        frame(receiver = "devB", open = 0.8f)
        assertEquals(GestureState.RELEASED, frame(receiver = "devB", open = 0.5f))
    }

    @Test
    fun scoreBelowReleaseExitThresholdReturnsToNearReceiver() {
        toNearReceiver()
        frame(receiver = "devB", open = 0.8f)
        assertEquals(GestureState.NEAR_RECEIVER, frame(receiver = "devB", open = 0.4f))
        assertEquals(GestureState.RELEASE_CONFIRMING, frame(receiver = "devB", open = 0.8f))
    }

    @Test
    fun releaseOnDifferentReceiverRestarts() {
        toNearReceiver()
        frame(receiver = "devB", open = 0.8f)
        assertEquals(GestureState.NEAR_RECEIVER, frame(receiver = "devC", open = 0.8f))
        assertEquals("devC", sm.receiverId())
        assertEquals(GestureState.RELEASE_CONFIRMING, frame(receiver = "devC", open = 0.8f))
        assertEquals(GestureState.RELEASED, frame(receiver = "devC", open = 0.8f))
        assertEquals("devC", sm.receiverId())
    }

    @Test
    fun singleFrameWithoutReceiverKeepsNearReceiver() {
        toNearReceiver()
        assertEquals(GestureState.NEAR_RECEIVER, frame(closed = 0.7f))
        assertEquals("devB", sm.receiverId())
    }

    @Test
    fun receiverLostForTwoFramesReturnsToHolding() {
        toNearReceiver()
        frame(closed = 0.7f)
        assertEquals(GestureState.HOLDING, frame(closed = 0.7f))
        assertNull(sm.receiverId())
        assertEquals("p1", sm.heldPhotoId())
    }

    @Test
    fun receiverLostDuringReleaseConfirmingFallsBack() {
        toNearReceiver()
        frame(receiver = "devB", open = 0.8f)
        assertEquals(GestureState.NEAR_RECEIVER, frame(open = 0.8f))
        assertEquals(GestureState.HOLDING, frame(closed = 0.7f))
    }

    @Test
    fun openHandAwayFromReceiverReleases() {
        toHolding()
        frame(open = 0.9f)
        assertEquals(GestureState.RELEASED, frame(open = 0.9f))
        assertEquals("p1", sm.heldPhotoId())
        assertNull(sm.receiverId())
    }

    @Test
    fun singleOpenFrameAwayFromReceiverDoesNotCancel() {
        toHolding()
        assertEquals(GestureState.HOLDING, frame(open = 0.9f))
        assertEquals(GestureState.HOLDING, frame(open = 0.2f))
        assertEquals(GestureState.HOLDING, frame(open = 0.9f))
        assertEquals("p1", sm.heldPhotoId())
    }

    // Tracking loss and timeout boundaries

    @Test
    fun trackingLossWhileHoldingOneMsBeforeTimeoutKeepsHolding() {
        toHolding()
        assertEquals(GestureState.HOLDING, sm.onObservation(missing(now + TIMEOUT - 1)))
        assertEquals("p1", sm.heldPhotoId())
    }

    @Test
    fun trackingLossWhileHoldingExactlyAtTimeoutKeepsHolding() {
        toHolding()
        assertEquals(GestureState.HOLDING, sm.onObservation(missing(now + TIMEOUT)))
        assertEquals("p1", sm.heldPhotoId())
    }

    @Test
    fun trackingLossWhileHoldingOneMsAfterTimeoutCancels() {
        toHolding()
        assertEquals(GestureState.CANCELLED, sm.onObservation(missing(now + TIMEOUT + 1)))
        assertNull(sm.heldPhotoId())
    }

    @Test
    fun trackingLossNearReceiverCancelsAndNeverReleases() {
        toNearReceiver()
        assertEquals(GestureState.CANCELLED, sm.onObservation(missing(now + TIMEOUT + 1)))
        assertNull(sm.heldPhotoId())
        assertNull(sm.receiverId())
    }

    @Test
    fun lowConfidenceIsTreatedAsMissingHand() {
        toHolding()
        val t0 = now
        assertEquals(GestureState.HOLDING, sm.onObservation(obs(t0 + 200, conf = 0.3f)))
        assertEquals(GestureState.CANCELLED, sm.onObservation(obs(t0 + TIMEOUT + 1, conf = 0.3f)))
        assertNull(sm.heldPhotoId())
    }

    @Test
    fun noTransferWhenTrackingIsUncertain() {
        toNearReceiver()
        val t0 = now
        val seen = mutableListOf<GestureState>()
        for (i in 1..60) {
            seen += sm.onObservation(obs(t0 + i * STEP, conf = 0.3f, open = 0.95f, closed = 0f, receiver = "devB"))
        }
        assertFalse("released while tracking was uncertain: $seen", GestureState.RELEASED in seen)
        assertEquals(GestureState.CANCELLED, sm.state)
        assertNull(sm.heldPhotoId())
    }

    @Test
    fun lowConfidenceFrameBreaksReleaseRun() {
        toNearReceiver()
        frame(receiver = "devB", open = 0.8f)
        assertEquals(GestureState.RELEASE_CONFIRMING, frame(receiver = "devB", open = 0.8f, conf = 0.3f))
        assertEquals(GestureState.RELEASE_CONFIRMING, frame(receiver = "devB", open = 0.8f))
        assertEquals(GestureState.RELEASED, frame(receiver = "devB", open = 0.8f))
    }

    @Test
    fun reacquiringHandWithinTimeoutKeepsHeldPhotoAndRestartsTimer() {
        toHolding()
        val t0 = now
        assertEquals(GestureState.HOLDING, sm.onObservation(missing(t0 + 300)))
        assertEquals(GestureState.HOLDING, sm.onObservation(obs(t0 + 400, closed = 0.7f)))
        assertEquals(GestureState.HOLDING, sm.onObservation(missing(t0 + 400 + TIMEOUT)))
        assertEquals("p1", sm.heldPhotoId())
    }

    @Test
    fun trackingLossWithoutPhotoGoesToTrackingLost() {
        frame()
        assertEquals(GestureState.TRACKING_LOST, sm.onObservation(missing(now + TIMEOUT + 1)))
    }

    @Test
    fun trackingLostRecoversOnNewHand() {
        frame(photo = "p1")
        sm.onObservation(missing(now + TIMEOUT + 1))
        assertEquals(GestureState.TRACKING_LOST, sm.state)
        assertEquals(GestureState.HAND_DETECTED, sm.onObservation(obs(now + TIMEOUT + 100)))
        assertNull(sm.heldPhotoId())
    }

    @Test
    fun tickDetectsStalledCamera() {
        toHolding()
        assertEquals(GestureState.CANCELLED, sm.onTick(now + TIMEOUT + 1))
        assertNull(sm.heldPhotoId())
    }

    @Test
    fun tickWithinTimeoutKeepsState() {
        toHolding()
        assertEquals(GestureState.HOLDING, sm.onTick(now + TIMEOUT))
    }

    // Timestamp guards

    @Test
    fun duplicateTimestampIsDropped() {
        frame()
        assertEquals(GestureState.HAND_DETECTED, sm.onObservation(obs(now, photo = "p1")))
        assertEquals(1, sm.droppedFrameCount())
        assertEquals(DroppedFrameReason.DUPLICATE_TIMESTAMP, sm.lastDropReason())
    }

    @Test
    fun backwardsTimestampIsDropped() {
        frame()
        assertEquals(GestureState.HAND_DETECTED, sm.onObservation(obs(now - 5, photo = "p1")))
        assertEquals(DroppedFrameReason.BACKWARDS_TIMESTAMP, sm.lastDropReason())
    }

    @Test
    fun duplicateFrameDoesNotCountTowardGrab() {
        frame(photo = "p1")
        frame(photo = "p1", closed = 0.9f)
        sm.onObservation(obs(now, photo = "p1", closed = 0.9f))
        assertEquals(GestureState.GRAB_CONFIRMING, frame(photo = "p1", closed = 0.9f))
        assertNull(sm.heldPhotoId())
        assertEquals(GestureState.HOLDING, frame(photo = "p1", closed = 0.9f))
    }

    @Test
    fun backwardsFrameDoesNotRestartTimeout() {
        toHolding()
        val t0 = now
        sm.onObservation(missing(t0 + 400))
        sm.onObservation(obs(t0 + 100, closed = 0.9f))
        assertEquals(DroppedFrameReason.BACKWARDS_TIMESTAMP, sm.lastDropReason())
        assertEquals(GestureState.CANCELLED, sm.onObservation(missing(t0 + TIMEOUT + 1)))
    }

    // Terminal states, cancel and reset

    @Test
    fun releasedIsTerminal() {
        toReleased()
        assertEquals(GestureState.RELEASED, frame(photo = "p2", closed = 0.9f))
        assertEquals(DroppedFrameReason.TERMINAL_STATE, sm.lastDropReason())
        assertEquals("p1", sm.heldPhotoId())
    }

    @Test
    fun cancelledIsTerminal() {
        toHolding()
        assertEquals(GestureState.CANCELLED, sm.onObservation(missing(now + TIMEOUT + 1)))
        assertEquals(GestureState.CANCELLED, frame(photo = "p1"))
        assertEquals(DroppedFrameReason.TERMINAL_STATE, sm.lastDropReason())
    }

    @Test
    fun cancelEventWhileHoldingClearsPhoto() {
        toHolding()
        assertEquals(GestureState.CANCELLED, sm.onEvent(GestureEvent.Cancel))
        assertNull(sm.heldPhotoId())
    }

    @Test
    fun cancelEventInIdleStaysIdle() {
        assertEquals(GestureState.IDLE, sm.onEvent(GestureEvent.Cancel))
    }

    @Test
    fun resetReturnsToIdleAndClearsEverything() {
        toReleased()
        sm.reset()
        assertEquals(GestureState.IDLE, sm.state)
        assertNull(sm.heldPhotoId())
        assertNull(sm.receiverId())
        assertEquals(0, sm.droppedFrameCount())
        assertEquals(GestureState.HAND_DETECTED, sm.onObservation(obs(1L)))
    }

    // Transition table

    @Test
    fun transitionTableCoversEveryState() {
        assertEquals(GestureState.values().toSet(), GestureStateMachine.LEGAL_TRANSITIONS.keys)
    }

    @Test
    fun terminalStatesHaveNoExits() {
        GestureState.values().filter { it.isTerminal }.forEach {
            assertTrue("$it must have no exits", GestureStateMachine.LEGAL_TRANSITIONS.getValue(it).isEmpty())
        }
        assertEquals(setOf(GestureState.RELEASED, GestureState.CANCELLED), GestureState.values().filter { it.isTerminal }.toSet())
    }

    @Test
    fun onlyReceiverStatesCanRelease() {
        val releasers = GestureStateMachine.LEGAL_TRANSITIONS.filterValues { GestureState.RELEASED in it }.keys
        // HOLDING may release too, but only through the closed-then-open sequence (see openHandAwayFromReceiverReleases)
        assertEquals(
            setOf(GestureState.HOLDING, GestureState.NEAR_RECEIVER, GestureState.RELEASE_CONFIRMING),
            releasers
        )
    }

    @Test
    fun randomizedSequencesKeepInvariants() {
        val random = Random(42)
        val photos = listOf(null, "p1", "p2")
        val receivers = listOf(null, "devA", "devB")
        var t = 0L
        repeat(500) {
            val m = GestureStateMachine(config)
            repeat(300) {
                t += random.nextLong(-20L, 200L)
                val event = when (random.nextInt(20)) {
                    0 -> GestureEvent.Cancel
                    1 -> GestureEvent.Tick(t)
                    else -> GestureEvent.Observation(
                        obs(
                            t,
                            present = random.nextInt(10) > 0,
                            conf = random.nextFloat(),
                            open = random.nextFloat(),
                            closed = random.nextFloat(),
                            photo = photos.random(random),
                            receiver = receivers.random(random)
                        )
                    )
                }
                val s = m.onEvent(event)
                assertEquals("held photo must match state $s", s.carriesPhoto || s == GestureState.RELEASED, m.heldPhotoId() != null)
                if (s == GestureState.RELEASED) assertNotNull(m.receiverId())
                if (s.isTerminal && random.nextInt(4) == 0) m.reset()
            }
        }
    }

    @Test
    fun invalidConfigIsRejected() {
        listOf<() -> GestureConfig>(
            { GestureConfig(minConfidence = 1.5f) },
            { GestureConfig(minFramesForGrab = 0) },
            { GestureConfig(minFramesForRelease = 0) },
            { GestureConfig(grabHysteresis = -0.1f) },
            { GestureConfig(trackingLostTimeoutMs = 0L) }
        ).forEach { build ->
            try {
                build()
                fail("expected IllegalArgumentException")
            } catch (expected: IllegalArgumentException) {
                assertNotNull(expected.message)
            }
        }
    }

    companion object {
        const val TIMEOUT = 500L
        const val STEP = 10L
    }
}
