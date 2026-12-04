package com.fastshare.app.gesture

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class GestureStateMachineTest {

    private lateinit var sm: GestureStateMachine

    @Before
    fun setup() {
        sm = GestureStateMachine(
            GestureConfig(
                minConfidence = 0.6f,
                grabClosedThreshold = 0.5f,
                releaseOpenThreshold = 0.55f,
                minFramesForGrab = 3,
                minFramesForRelease = 2,
                trackingLostTimeoutMs = 500L
            )
        )
    }

    private fun obs(
        t: Long = 1000L,
        present: Boolean = true,
        conf: Float = 0.9f,
        open: Float = 0.2f,
        closed: Float = 0.2f,
        fingers: Int = 5,
        photo: String? = null,
        receiver: String? = null
    ) = HandObservation(
        timestampMs = t,
        isHandPresent = present,
        confidence = conf,
        openPalmScore = open,
        closedFistScore = closed,
        fingerCountEstimate = fingers,
        handCenterX = 0.5f,
        handCenterY = 0.5f,
        nearPhotoId = photo,
        nearReceiverId = receiver
    )

    @Test
    fun startsInIdle() {
        assertEquals(GestureState.IDLE, sm.state)
    }

    @Test
    fun detectsHand() {
        sm.onObservation(obs())
        assertEquals(GestureState.HAND_DETECTED, sm.state)
    }

    @Test
    fun grabRequiresConsecutiveFrames() {
        sm.onObservation(obs(photo = "p1"))
        assertEquals(GestureState.APPROACHING_PHOTO, sm.state)

        // Not enough frames yet
        sm.onObservation(obs(t = 1010, photo = "p1", closed = 0.8f))
        sm.onObservation(obs(t = 1020, photo = "p1", closed = 0.8f))
        assertEquals(GestureState.APPROACHING_PHOTO, sm.state)

        // Third consecutive closed frame → GRABBING → HOLDING
        sm.onObservation(obs(t = 1030, photo = "p1", closed = 0.8f))
        assertEquals(GestureState.HOLDING, sm.state)
        assertEquals("p1", sm.heldPhotoId())
    }

    @Test
    fun releaseNearReceiverInitiatesTransfer() {
        // Reach HOLDING
        sm.onObservation(obs(photo = "p1"))
        repeat(3) { i ->
            sm.onObservation(obs(t = 1000L + i * 10, photo = "p1", closed = 0.9f))
        }
        assertEquals(GestureState.HOLDING, sm.state)

        // Move toward receiver
        sm.onObservation(obs(t = 1100, receiver = "devB", closed = 0.7f))
        assertEquals(GestureState.APPROACHING_RECEIVER, sm.state)

        // Open hand to release
        sm.onObservation(obs(t = 1110, receiver = "devB", open = 0.8f, closed = 0.1f))
        sm.onObservation(obs(t = 1120, receiver = "devB", open = 0.85f, closed = 0.1f))
        assertEquals(GestureState.TRANSFER_INITIATED, sm.state)
    }

    @Test
    fun openHandAwayFromReceiverCancels() {
        sm.onObservation(obs(photo = "p1"))
        repeat(3) { i ->
            sm.onObservation(obs(t = 1000L + i * 10, photo = "p1", closed = 0.9f))
        }
        assertEquals(GestureState.HOLDING, sm.state)

        // Open hand with no receiver nearby
        sm.onObservation(obs(t = 1100, open = 0.9f))
        sm.onObservation(obs(t = 1110, open = 0.9f))
        assertEquals(GestureState.CANCELLED, sm.state)
        assertNull(sm.heldPhotoId())
    }

    @Test
    fun resetReturnsToIdle() {
        sm.onObservation(obs())
        sm.reset()
        assertEquals(GestureState.IDLE, sm.state)
        assertNull(sm.heldPhotoId())
    }
}
