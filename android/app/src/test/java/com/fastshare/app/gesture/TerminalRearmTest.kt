package com.fastshare.app.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalRearmTest {
    private fun obs(t: Long, present: Boolean = true, closed: Float = 0f, photo: String? = null, receiver: String? = null) =
        HandObservation(
            timestampMs = t,
            isHandPresent = present,
            confidence = if (present) 0.9f else 0f,
            openPalmScore = 1f - closed,
            closedFistScore = closed,
            fingerCountEstimate = 0,
            handCenterX = 0.5f,
            handCenterY = 0.5f,
            nearPhotoId = photo,
            nearReceiverId = receiver
        )

    @Test
    fun aLiveGestureIsNeverReset() {
        val r = TerminalRearm()
        assertFalse(r.shouldReset(GestureState.HOLDING, obs(0, closed = 0.9f)))
        assertFalse(r.shouldReset(GestureState.NEAR_RECEIVER, obs(5000)))
    }

    @Test
    fun aMissingHandRearmsAtOnce() {
        assertTrue(TerminalRearm().shouldReset(GestureState.RELEASED, obs(0, present = false)))
    }

    @Test
    fun anOpenHandRearmsOnlyAfterTheDelay() {
        val r = TerminalRearm(delayMs = 600)
        assertFalse(r.shouldReset(GestureState.RELEASED, obs(0)))
        assertFalse(r.shouldReset(GestureState.RELEASED, obs(599)))
        assertTrue(r.shouldReset(GestureState.RELEASED, obs(600)))
    }

    @Test
    fun aClosedFistWaitsUntilTheHandOpens() {
        val r = TerminalRearm(delayMs = 600)
        assertFalse(r.shouldReset(GestureState.CANCELLED, obs(0, closed = 0.9f)))
        assertFalse(r.shouldReset(GestureState.CANCELLED, obs(5000, closed = 0.9f)))
        assertTrue(r.shouldReset(GestureState.CANCELLED, obs(5033, closed = 0.1f)))
    }

    private fun grabAndRelease(feed: (HandObservation) -> GestureState, start: Long, photo: String): Long {
        var t = start
        repeat(4) { feed(obs(t, closed = 0.9f, photo = photo)).also { t += 33 } }
        repeat(3) { feed(obs(t, closed = 0.1f, receiver = "edge")).also { t += 33 } }
        return t
    }

    @Test
    fun withoutRearmASecondGestureIsIgnored() {
        val m = GestureStateMachine()
        val t = grabAndRelease(m::onObservation, 0, "p")
        assertEquals(GestureState.RELEASED, m.state)
        m.onObservation(obs(t, present = false))
        repeat(4) { m.onObservation(obs(t + 33L * (it + 1), closed = 0.9f, photo = "q")) }
        assertEquals(GestureState.RELEASED, m.state)
    }

    @Test
    fun twoGesturesInARowBothGrabTheRightPhoto() {
        val m = GestureStateMachine()
        val r = TerminalRearm()
        val feed: (HandObservation) -> GestureState = { o ->
            if (r.shouldReset(m.state, o)) m.reset()
            m.onObservation(o)
        }
        var t = grabAndRelease(feed, 0, "p")
        assertEquals(GestureState.RELEASED, m.state)
        assertEquals("p", m.heldPhotoId())
        feed(obs(t, present = false)).also { t += 33 }
        assertEquals(GestureState.IDLE, m.state)
        repeat(4) { feed(obs(t, closed = 0.9f, photo = "q")).also { t += 33 } }
        assertEquals(GestureState.HOLDING, m.state)
        assertEquals("q", m.heldPhotoId())
    }
}
