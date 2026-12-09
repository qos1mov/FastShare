package com.fastshare.app.effects

import com.fastshare.app.gesture.GestureState
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhoopMotionTest {
    private val timing = WhoopTiming()

    private fun holding(reduced: Boolean = false): WhoopChoreographer {
        val c = WhoopChoreographer(timing = timing, reducedMotion = reduced)
        c.onHand(0.5f, 0.5f)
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
    fun hiddenUntilGrabConfirmingOrHeld() {
        val c = WhoopChoreographer()
        assertFalse(c.frame(0L).visible)
        c.onState(GestureState.HAND_DETECTED, 10L, 0.5f, 0.5f)
        assertFalse(c.frame(20L).visible)
        c.onState(GestureState.APPROACHING_PHOTO, 30L, 0.5f, 0.5f)
        assertFalse(c.frame(40L).visible)
    }

    @Test
    fun closingFistPrimesWithSubtleSquishAndAbortsCleanly() {
        val c = WhoopChoreographer(timing = timing)
        c.onState(GestureState.GRAB_CONFIRMING, 0L, 0.5f, 0.5f)
        val mid = c.frame(timing.primeMs)
        assertEquals(WhoopPhase.PRIME, mid.phase)
        assertTrue(mid.visible)
        assertTrue("prime compresses scale: ${mid.scale}", mid.scale < 1f && mid.scale >= timing.primeScale - 1e-3f)
        assertTrue("prime squishes stretch: ${mid.stretch}", mid.stretch < 1f)
        assertTrue("prime widens across: ${mid.across}", mid.across > 1f)
        assertEquals(0f, mid.ringAlpha, 0f)

        // Opening fist before grab returns and hides.
        c.onState(GestureState.APPROACHING_PHOTO, 160L, 0.5f, 0.5f)
        assertEquals(WhoopPhase.RETURN, c.frame(180L).phase)
        assertFalse(c.frame(160L + timing.returnMs + 10L).visible)
    }

    @Test
    fun snapSpringsToCenterWithBackdropAndSingleGrabRing() {
        val c = holding()
        val first = c.frame(0L)
        assertEquals(WhoopPhase.SNAP, first.phase)
        assertEquals(0.3f, first.x, 1e-4f)
        assertEquals(0.7f, first.y, 1e-4f)

        var sawPeakAboveLift = false
        var sawRing = false
        var t = 16L
        while (t <= timing.snapMs) {
            val f = c.frame(t)
            if (f.scale > timing.liftScale + 0.01f) sawPeakAboveLift = true
            if (f.ringAlpha > 0.05f) sawRing = true
            t += 16L
        }
        assertTrue("expected spring overshoot above liftScale", sawPeakAboveLift)
        assertTrue("expected expanding grab ring", sawRing)

        val settled = c.frame(timing.snapMs)
        assertEquals(0.5f, settled.x, 1e-3f)
        assertEquals(0.5f, settled.y, 1e-3f)
        assertEquals(1f, settled.backdropFraction, 1e-3f)
        assertEquals(1f, settled.shadowFraction, 1e-3f)

        // After grabRingMs the single ring never repeats.
        val afterRing = c.frame(timing.grabRingMs + 200L)
        assertEquals(WhoopPhase.CARRY, afterRing.phase)
        assertEquals(0f, afterRing.ringAlpha, 1e-5f)
    }

    @Test
    fun carryBreathesCalmlyWithSoftShadowAndNoOtherEffects() {
        val c = holding()
        var t = 0L
        while (t <= timing.snapMs + 32L) {
            c.frame(t)
            t += 16L
        }
        val scales = mutableListOf<Float>()
        repeat(180) {
            val f = c.frame(t)
            assertEquals(WhoopPhase.CARRY, f.phase)
            assertEquals(0f, f.rotationDeg, 0f)
            assertEquals(1f, f.stretch, 1e-6f)
            assertEquals(1f, f.across, 1e-6f)
            assertTrue("carry must have no trail", f.trail.isEmpty())
            assertEquals(1f, f.shadowFraction, 1e-5f)
            assertEquals(1f, f.backdropFraction, 1e-5f)
            scales += f.scale
            t += 16L
        }
        val minScale = scales.min()
        val maxScale = scales.max()
        assertTrue("expected gentle breathing oscillation: $minScale..$maxScale", maxScale - minScale > 0.03f)
        assertTrue("breathing must stay subtle", maxScale <= timing.liftScale * (1f + timing.breathAmplitude) + 1e-3f)
    }

    @Test
    fun throwPullsBackFirstThenRocketsOffWithTrail() {
        val c = holding()
        var t = 0L
        while (t <= timing.snapMs + 64L) {
            c.frame(t)
            t += 16L
        }
        val startThrow = t
        c.onState(GestureState.RELEASED, startThrow, 0.5f, 0.5f)

        var minX = 1f
        var maxX = 0f
        var sawTrail = false
        var tt = startThrow
        while (tt < startThrow + timing.flyMs) {
            val f = c.frame(tt)
            if (f.visible) {
                minX = minOf(minX, f.x)
                maxX = maxOf(maxX, f.x)
                if (f.trail.isNotEmpty()) sawTrail = true
                assertTrue(f.trail.size <= WhoopChoreographer.MAX_GHOSTS)
            }
            tt += 16L
        }
        assertTrue("expected pullback behind 0.5f, got minX=$minX", minX < 0.48f)
        assertTrue("expected fast launch off right edge, got maxX=$maxX", maxX > 1.0f)
        assertTrue("expected throw trail", sawTrail)

        val end = c.frame(startThrow + timing.flyMs + 1L)
        assertFalse(end.visible)
        assertEquals(WhoopPhase.IDLE, c.phase)
    }

    @Test
    fun zeroMaxGhostsSuppressesTrailOnSlowDevices() {
        val c = holding()
        var t = 0L
        while (t <= timing.snapMs + 64L) {
            c.frame(t, maxGhosts = 0)
            t += 16L
        }
        c.onState(GestureState.RELEASED, t, 0.5f, 0.5f)
        repeat(15) {
            t += 16L
            val f = c.frame(t, maxGhosts = 0)
            assertTrue(f.trail.isEmpty())
        }
    }

    @Test
    fun cancelReturnsPhotoAndClearsBackdrop() {
        val c = holding()
        var t = 0L
        while (t <= timing.snapMs + 40L) {
            c.frame(t)
            t += 16L
        }
        c.onState(GestureState.CANCELLED, t, 0.3f, 0.7f)
        assertEquals(WhoopPhase.RETURN, c.frame(t).phase)
        val near = c.frame(t + timing.returnMs - 1L)
        assertEquals(0.3f, near.x, 0.01f)
        assertEquals(0.7f, near.y, 0.01f)
        assertTrue(near.backdropFraction < 0.1f)
        assertFalse(c.frame(t + timing.returnMs + 1L).visible)
    }

    @Test
    fun reducedMotionHasNoTravelNoRingNoBackdropAndOnlyFades() {
        val c = holding(reduced = true)
        val snap = c.frame(0L)
        assertEquals(0.5f, snap.x, 1e-4f)
        assertEquals(0.5f, snap.y, 1e-4f)
        assertEquals(0f, snap.backdropFraction, 0f)
        assertEquals(0f, snap.ringAlpha, 0f)
        assertTrue(snap.trail.isEmpty())

        c.onHand(0.95f, 0.95f)
        val carry = c.frame(200L)
        assertEquals(0.5f, carry.x, 1e-4f)
        assertEquals(0f, carry.handOffsetXDp, 0f)
        assertEquals(1f, carry.scale, 1e-6f)

        c.onState(GestureState.RELEASED, 250L, 0.5f, 0.5f)
        val a = c.frame(250L)
        val b = c.frame(320L)
        assertEquals(a.x, b.x, 1e-6f)
        assertTrue(b.alpha < a.alpha)
        assertFalse(c.frame(450L).visible)
    }

    @Test
    fun landingArrivesFromTopAndSettlesWithOneHopAndWave() {
        val lt = LandingTiming()
        val first = WhoopLanding.frame(0L, timing = lt)
        assertEquals(lt.startX, first.x, 1e-4f)
        assertEquals(lt.startY, first.y, 1e-4f)
        assertTrue("must start above top edge", first.y < 0f)
        assertEquals(0f, first.alpha, 1e-4f)

        val mid = WhoopLanding.frame(120L, timing = lt)
        assertTrue("drops downward", mid.y > lt.startY && mid.y < lt.targetY)
        assertEquals(lt.targetX, mid.x, 1e-4f)
        assertTrue("vertical trail during flight", mid.trail.isNotEmpty())
        assertTrue("trail trails above photo", mid.trail.all { it.y < mid.y })

        val hit = WhoopLanding.frame(lt.flightMs, timing = lt)
        assertEquals(lt.targetY, hit.y, 1e-4f)
        assertFalse(hit.settled)

        val hops = (0..24).map { WhoopLanding.frame(lt.flightMs + it * 14L, timing = lt).hopY }
        assertTrue("expected visible hop at impact", hops.first() > 0.005f)
        val rest = hops.drop(1).map { abs(it) }
        val afterFirst = rest.dropWhile { it > 0.002f }
        assertTrue("hop must settle", afterFirst.isNotEmpty())
        assertTrue("second bounce must be negligible", afterFirst.max() < hops.first() * 0.15f)

        val wave = WhoopLanding.frame(lt.flightMs + lt.impactMs / 2L, timing = lt)
        assertTrue("expanding wave ring", wave.ring > 0.1f && wave.ringAlpha > 0.05f)

        val done = WhoopLanding.frame(lt.flightMs + lt.impactMs, timing = lt)
        assertTrue(done.settled)
        assertEquals(1f, done.scale, 1e-4f)
        assertEquals(0f, done.hopY, 1e-3f)
        assertTrue(WhoopLanding.frame(10_000L, timing = lt).settled)
    }

    @Test
    fun reducedLandingFadesInPlaceWithNoWaveOrTrail() {
        val a = WhoopLanding.frame(0L, reducedMotion = true)
        val b = WhoopLanding.frame(70L, reducedMotion = true)
        assertEquals(a.y, b.y, 1e-6f)
        assertTrue(b.alpha > a.alpha)
        assertTrue(b.trail.isEmpty())
        assertEquals(0f, b.hopY, 0f)
        assertEquals(0f, b.ringAlpha, 0f)
        assertTrue(WhoopLanding.frame(200L, reducedMotion = true).settled)
    }

    @Test
    fun idleChoreographerSignalsWakeOnlyWhenAPhaseStarts() {
        val c = WhoopChoreographer(timing = timing)
        assertFalse(c.consumeWake())
        c.onState(GestureState.HAND_DETECTED, 0L, 0.5f, 0.5f)
        assertFalse("hand alone must not wake the frame loop", c.consumeWake())
        c.onState(GestureState.GRAB_CONFIRMING, 10L, 0.5f, 0.5f)
        assertTrue(c.consumeWake())
        assertFalse(c.consumeWake())
    }
}
