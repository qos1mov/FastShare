package com.fastshare.app.effects

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandNudgeTest {
    @Test
    fun radialOffsetNeverExceeds24DpEvenAtExtremeHandCorners() {
        val smoother = HandNudgeSmoother()
        smoother.reset(anchorX = 0.5f, anchorY = 0.5f)
        val extremes = listOf(
            -2f to -2f,
            2f to 2f,
            -1f to 1.5f,
            1.5f to -1f,
            0f to 1f,
            1f to 0f
        )
        for ((hx, hy) in extremes) {
            repeat(120) {
                smoother.step(hx, hy, 8.33f)
                val dist = hypot(smoother.offsetXDp, smoother.offsetYDp)
                assertTrue("offset $dist dp exceeded 24 dp at ($hx, $hy)", dist <= HandNudgeConfig.MAX_OFFSET_DP + 1e-4f)
            }
        }
    }

    @Test
    fun noisyStillHandStaysDeadStillInsideDeadzone() {
        val smoother = HandNudgeSmoother()
        smoother.reset(anchorX = 0.5f, anchorY = 0.5f)
        val rnd = Random(123)
        repeat(180) {
            val jitterX = 0.5f + (rnd.nextFloat() * 2f - 1f) * 0.01f
            val jitterY = 0.5f + (rnd.nextFloat() * 2f - 1f) * 0.01f
            smoother.step(jitterX, jitterY, 16.67f)
            assertEquals(0f, smoother.offsetXDp, 1e-5f)
            assertEquals(0f, smoother.offsetYDp, 1e-5f)
        }
    }

    @Test
    fun motionIsSmoothAt60And120HzWithoutOvershoot() {
        val s60 = HandNudgeSmoother().apply { reset(0.5f, 0.5f) }
        val s120 = HandNudgeSmoother().apply { reset(0.5f, 0.5f) }
        var prevX = 0f
        repeat(60) {
            s60.step(0.9f, 0.5f, 1000f / 60f)
            assertTrue("x must advance monotonically", s60.offsetXDp >= prevX - 1e-5f)
            prevX = s60.offsetXDp
        }
        repeat(120) {
            s120.step(0.9f, 0.5f, 1000f / 120f)
        }
        // Frame-rate independent convergence over 1 second.
        assertEquals(s60.offsetXDp, s120.offsetXDp, 0.2f)
        assertTrue(s60.offsetXDp > 5f && s60.offsetXDp <= HandNudgeConfig.MAX_OFFSET_DP)
    }

    @Test
    fun stepToZeroBringsOffsetCleanlyBackToCenter() {
        val smoother = HandNudgeSmoother().apply { reset(0.5f, 0.5f) }
        repeat(60) { smoother.step(0.9f, 0.8f, 16f) }
        assertTrue(hypot(smoother.offsetXDp, smoother.offsetYDp) > 5f)
        repeat(100) { smoother.stepToZero(16f) }
        assertTrue(abs(smoother.offsetXDp) < 0.7f && abs(smoother.offsetYDp) < 0.7f)
    }
}
