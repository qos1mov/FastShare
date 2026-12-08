package com.fastshare.app.effects

import com.fastshare.app.gesture.GestureState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhoopMotionTest {
    private fun holding(reduced: Boolean = false): WhoopChoreographer {
        val c = WhoopChoreographer(reducedMotion = reduced)
        c.onHand(0.6f, 0.5f)
        c.onState(GestureState.HOLDING, 0L, 0.3f, 0.7f)
        return c
    }

    @Test
    fun easeOutBackHitsEndpointsAndOvershoots() {
        assertEquals(0f, WhoopCurves.easeOutBack(0f), 1e-5f)
        assertEquals(1f, WhoopCurves.easeOutBack(1f), 1e-5f)
        val peak = (1..99).maxOf { WhoopCurves.easeOutBack(it / 100f) }
        assertTrue(peak > 1f && peak < 1.2f)
    }

    @Test
    fun hiddenUntilAPhotoIsHeld() {
        val c = WhoopChoreographer()
        assertFalse(c.frame(0L).visible)
        c.onState(GestureState.HAND_DETECTED, 10L, 0.3f, 0.7f)
        assertFalse(c.frame(20L).visible)
    }

    @Test
    fun snapStartsAtThePhotoAndEndsOnTheHand() {
        val c = holding()
        val first = c.frame(0L)
        assertEquals(WhoopPhase.SNAP, first.phase)
        assertEquals(0.3f, first.x, 1e-4f)
        assertEquals(0.7f, first.y, 1e-4f)
        val last = c.frame(WhoopTiming().snapMs)
        assertEquals(0.6f, last.x, 1e-4f)
        assertEquals(0.5f, last.y, 1e-4f)
        assertEquals(WhoopPhase.CARRY, c.frame(WhoopTiming().snapMs + 16).phase)
    }

    @Test
    fun carryFollowsTheHandAndLeavesATrail() {
        val c = holding()
        var t = 0L
        while (t <= 200L) {
            c.frame(t)
            t += 16
        }
        c.onHand(0.9f, 0.4f)
        var sawTrail = false
        var f = c.frame(t)
        repeat(5) {
            t += 16
            f = c.frame(t)
            if (f.trail.isNotEmpty()) sawTrail = true
            assertTrue(f.trail.size <= 6)
        }
        assertTrue(sawTrail)
        repeat(60) {
            t += 16
            f = c.frame(t)
        }
        assertEquals(0.9f, f.x, 0.01f)
        assertEquals(0.4f, f.y, 0.01f)
        assertTrue(f.trail.isEmpty())
    }

    @Test
    fun releaseFliesOffAndEndsHidden() {
        val c = holding()
        var t = 0L
        while (t <= 300L) {
            c.frame(t)
            t += 16
        }
        c.onState(GestureState.RELEASED, t, 0.3f, 0.7f)
        val start = c.frame(t)
        assertEquals(WhoopPhase.FLY, start.phase)
        var prevX = start.x
        var tt = t
        repeat(10) {
            tt += 16
            val f = c.frame(tt)
            if (f.visible) {
                assertTrue(f.x >= prevX)
                prevX = f.x
            }
        }
        val end = c.frame(t + WhoopTiming().flyMs + 1)
        assertFalse(end.visible)
        assertEquals(WhoopPhase.IDLE, c.phase)
    }

    @Test
    fun cancelReturnsThePhotoToItsOrigin() {
        val c = holding()
        var t = 0L
        while (t <= 300L) {
            c.frame(t)
            t += 16
        }
        c.onState(GestureState.CANCELLED, t, 0.3f, 0.7f)
        assertEquals(WhoopPhase.RETURN, c.frame(t).phase)
        val near = c.frame(t + WhoopTiming().returnMs - 1)
        assertEquals(0.3f, near.x, 0.01f)
        assertEquals(0.7f, near.y, 0.01f)
        assertFalse(c.frame(t + WhoopTiming().returnMs + 1).visible)
    }

    @Test
    fun reducedMotionHasNoTravelNoTrailAndOnlyFades() {
        val c = holding(reduced = true)
        val snap = c.frame(0L)
        assertEquals(0.6f, snap.x, 1e-4f)
        assertTrue(snap.trail.isEmpty())
        c.onHand(0.9f, 0.9f)
        val carry = c.frame(16L)
        assertEquals(0.9f, carry.x, 1e-4f)
        assertEquals(1f, carry.stretch, 1e-6f)
        c.onState(GestureState.RELEASED, 100L, 0.3f, 0.7f)
        val a = c.frame(100L)
        val b = c.frame(160L)
        assertEquals(a.x, b.x, 1e-6f)
        assertTrue(b.alpha < a.alpha)
        assertFalse(c.frame(300L).visible)
    }

    @Test
    fun landingStreaksInThenSettlesWithOneHop() {
        val t = LandingTiming()
        val first = WhoopLanding.frame(0L)
        assertEquals(t.startX, first.x, 1e-4f)
        assertEquals(0f, first.alpha, 1e-4f)
        val mid = WhoopLanding.frame(100L)
        assertTrue(mid.x > t.startX && mid.x < t.targetX)
        assertTrue(mid.trail.isNotEmpty())
        val hit = WhoopLanding.frame(t.flightMs)
        assertEquals(t.targetX, hit.x, 1e-4f)
        assertFalse(hit.settled)
        // One hop: the first swing is visible, anything after it is an order of magnitude smaller.
        val shakes = (0..20).map { WhoopLanding.frame(t.flightMs + it * 12L).shakeX }
        assertTrue("expected a visible hop", shakes.first() > 0.001f)
        val rest = shakes.drop(1).map { kotlin.math.abs(it) }
        val afterFirstSwing = rest.dropWhile { it > 0.001f }
        assertTrue("the hop must die out", afterFirstSwing.isNotEmpty())
        assertTrue("second swing ${afterFirstSwing.max()} not damped", afterFirstSwing.max() < shakes.first() * 0.1f)
        val done = WhoopLanding.frame(t.flightMs + t.impactMs)
        assertTrue(done.settled)
        assertEquals(1f, done.scale, 1e-4f)
        assertEquals(0f, done.shakeX, 1e-3f)
        assertTrue(WhoopLanding.frame(10_000L).settled)
    }

    @Test
    fun reducedLandingIsAFadeInPlace() {
        val a = WhoopLanding.frame(0L, reducedMotion = true)
        val b = WhoopLanding.frame(70L, reducedMotion = true)
        assertEquals(a.x, b.x, 1e-6f)
        assertTrue(b.alpha > a.alpha && b.trail.isEmpty() && b.shakeX == 0f)
        assertTrue(WhoopLanding.frame(200L, reducedMotion = true).settled)
    }
}
