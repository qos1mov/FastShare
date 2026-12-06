package com.fastshare.app.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StallWatchdogTest {
    private fun obs(t: Long, closed: Float = 0.9f, photo: String? = "p") =
        HandObservation(t, true, 0.9f, 1f - closed, closed, 0, 0.5f, 0.5f, photo, null)

    @Test
    fun noFrameYetMeansNoTick() {
        assertNull(StallWatchdog(800).tickTimestamp(10_000))
    }

    @Test
    fun ticksOnlyAfterTheTimeoutInTheFrameClock() {
        val w = StallWatchdog(800)
        w.onObservation(frameTimestampMs = 5_000, nowMs = 100)
        assertNull(w.tickTimestamp(900))
        assertEquals(5_801L, w.tickTimestamp(901))
    }

    @Test
    fun aNewFrameRestartsTheWait() {
        val w = StallWatchdog(800)
        w.onObservation(0, 0)
        w.onObservation(500, 500)
        assertNull(w.tickTimestamp(1_200))
        w.reset()
        assertNull(w.tickTimestamp(99_999))
    }

    @Test
    fun aStalledCameraCancelsAHeldPhotoAndALateFrameIsDropped() {
        val m = GestureStateMachine()
        val w = StallWatchdog(GestureConfig().trackingLostTimeoutMs)
        var t = 0L
        repeat(4) {
            m.onObservation(obs(t))
            w.onObservation(t, nowMs = t)
            t += 33
        }
        assertEquals(GestureState.HOLDING, m.state)
        val last = t - 33
        assertNull(w.tickTimestamp(last + 800))
        val tick = requireNotNull(w.tickTimestamp(last + 801))
        assertEquals(GestureState.CANCELLED, m.onTick(tick))
        assertNull(m.heldPhotoId())
        assertEquals(GestureState.CANCELLED, m.onObservation(obs(last + 33)))
    }
}
