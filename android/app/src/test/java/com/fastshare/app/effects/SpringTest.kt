package com.fastshare.app.effects

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpringTest {
    /** Local maxima of the curve above 1, i.e. the overshoots a viewer reads as hops. */
    private fun overshootPeaks(zeta: Float, omega: Float): List<Float> {
        val v = (0..600).map { Spring.position(it / 600f * 0.42f, zeta, omega) }
        return (1 until v.size - 1)
            .filter { v[it] > 1f && v[it] >= v[it - 1] && v[it] > v[it + 1] }
            .map { v[it] - 1f }
    }

    @Test
    fun startsAtZeroAndSettlesAtOne() {
        assertEquals(0f, Spring.position(0f, 0.5f, 20f), 0f)
        assertEquals(0f, Spring.position(-1f, 0.5f, 20f), 0f)
        assertEquals(1f, Spring.position(5f, 0.5f, 20f), 1e-3f)
        assertEquals(1f, Spring.position(5f, 1f, 20f), 1e-3f)
    }

    @Test
    fun theGrabSpringHopsOnceAndTheRestIsNegligible() {
        // Measured on the constants the choreographer uses: one visible hop, then under a quarter of it.
        val omega = WhoopCurves.SPRING_CYCLES * 2f * Math.PI.toFloat() / 0.14f
        val peaks = overshootPeaks(WhoopCurves.SPRING_ZETA, omega)
        assertTrue("expected at least one overshoot", peaks.isNotEmpty())
        assertTrue("first hop too small: ${peaks[0]}", peaks[0] > 0.02f)
        assertTrue("first hop too big: ${peaks[0]}", peaks[0] < 0.2f)
        if (peaks.size > 1) {
            assertTrue("second hop ${peaks[1]} not damped vs ${peaks[0]}", peaks[1] < peaks[0] * 0.25f)
        }
    }

    @Test
    fun aCriticallyDampedSpringNeverOvershoots() {
        assertTrue(overshootPeaks(1f, 20f).isEmpty())
        val critical = (1..400).map { Spring.position(it / 400f, 1f, 20f) }
        assertTrue(critical.max() <= 1f + 1e-4f)
    }

    @Test
    fun squashStretchKeepsTheArea() {
        val (along, across) = Spring.squashStretch(1.44f)
        assertEquals(1.44f, along, 1e-4f)
        assertEquals(1f, along * across * across, 1e-4f)
        val (a2, c2) = Spring.squashStretch(0.5f)
        assertEquals(1f, a2 * c2 * c2, 1e-4f)
    }

    @Test
    fun extremeAmountsAreClamped() {
        assertEquals(0.2f, Spring.squashStretch(0f).first, 1e-6f)
        assertEquals(3f, Spring.squashStretch(99f).first, 1e-6f)
        assertTrue(Spring.position(0.1f, 0f, 0f) in 0f..1.5f)
    }

    @Test
    fun allocationFreeSquashMatchesThePairVersion() {
        for (amount in listOf(0f, 0.5f, 0.93f, 1f, 1.18f, 1.55f, 99f)) {
            val (along, across) = Spring.squashStretch(amount)
            assertEquals(along, Spring.squashAlong(amount), 0f)
            assertEquals(across, Spring.squashAcross(amount), 0f)
            val a = Spring.squashAlong(amount)
            val c = Spring.squashAcross(amount)
            assertEquals(1f, a * c * c, 1e-4f)
        }
    }
}
