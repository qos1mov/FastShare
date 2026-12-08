package com.fastshare.app.effects

import com.fastshare.app.gesture.GestureState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A send fails after the network round trip, when the throw has usually ended already. */
class WhoopBoomerangTest {
    private val timing = WhoopTiming()

    /** Grab at (0.3, 0.7), carry to the hand, throw at 300 ms; returns when the throw has ended. */
    private fun thrown(c: WhoopChoreographer): Long {
        c.onHand(0.5f, 0.5f)
        c.onState(GestureState.HOLDING, 0L, 0.3f, 0.7f)
        var t = 0L
        while (t <= 300L) {
            c.frame(t)
            t += 16
        }
        c.onState(GestureState.RELEASED, 300L, 0.3f, 0.7f)
        val end = 300L + timing.flyMs + 50L
        while (t <= end) {
            c.frame(t)
            t += 16
        }
        assertFalse(c.frame(end).visible)
        return end
    }

    @Test fun aFailureAfterTheThrowEndedBringsThePhotoBackToItsPickUpPoint() {
        val c = WhoopChoreographer()
        val failAt = thrown(c) + 700L
        c.onSendFailed(failAt)
        val start = c.frame(failAt)
        assertEquals(WhoopPhase.BOOMERANG, start.phase)
        assertTrue(start.visible)
        val near = c.frame(failAt + timing.boomerangMs - 10L)
        assertEquals(0.3f, near.x, 0.03f)
        assertEquals(0.7f, near.y, 0.03f)
        val done = c.frame(failAt + timing.boomerangMs + 50L)
        assertFalse(done.visible)
    }

    @Test fun aFailureLongAfterTheThrowIsOnlyReported() {
        val c = WhoopChoreographer()
        val failAt = thrown(c) + WhoopChoreographer.BOOMERANG_WINDOW_MS + 1_000L
        c.onSendFailed(failAt)
        assertFalse(c.frame(failAt).visible)
    }

    @Test fun aNewGrabForgetsTheOldThrow() {
        val c = WhoopChoreographer()
        val end = thrown(c)
        c.onState(GestureState.HOLDING, end + 10L, 0.3f, 0.7f)
        c.onState(GestureState.CANCELLED, end + 20L, 0.3f, 0.7f)
        var t = end + 20L
        while (t <= end + 600L) {
            c.frame(t)
            t += 16
        }
        c.onSendFailed(end + 700L)
        assertFalse(c.frame(end + 700L).visible)
    }
}
