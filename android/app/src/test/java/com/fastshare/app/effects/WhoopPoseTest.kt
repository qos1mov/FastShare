package com.fastshare.app.effects

import com.fastshare.app.gesture.GestureState
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hand is only a trigger: scale, rotation, and tilt never come from the hand, and
 * hand position contributes at most 24 dp of heavily damped micro-parallax.
 */
class WhoopPoseTest {
    private val timing = WhoopTiming()

    private fun grabbed(reduced: Boolean = false): WhoopChoreographer {
        val c = WhoopChoreographer(timing = timing, reducedMotion = reduced)
        c.onHand(0.5f, 0.5f)
        c.onState(GestureState.HOLDING, 0L, 0.5f, 0.5f)
        var t = 0L
        while (t <= timing.snapMs + 16L) {
            c.frame(t)
            t += 16L
        }
        return c
    }

    @Test
    fun handPoseNeverChangesScaleRotationOrTilt() {
        val c = grabbed()
        val before = c.frame(timing.snapMs + 32L)
        c.onPose(logPalmSize = 2.5f, rotationDeg = 110f, tiltXDeg = 28f, tiltYDeg = -25f)
        val after = c.frame(timing.snapMs + 48L)
        assertEquals(0f, after.rotationDeg, 0f)
        assertEquals(1f, after.stretch, 1e-6f)
        assertEquals(1f, after.across, 1e-6f)
        assertTrue(kotlin.math.abs(after.scale - before.scale) < 0.01f)
    }

    @Test
    fun handPositionMovesPhotoAtMost24DpWithHeavyDamping() {
        val c = grabbed()
        var t = timing.snapMs + 32L
        c.onHand(1.0f, 0.0f)
        repeat(150) {
            val f = c.frame(t)
            val dp = hypot(f.handOffsetXDp, f.handOffsetYDp)
            assertTrue("offset $dp dp exceeded 24 dp", dp <= HandNudgeConfig.MAX_OFFSET_DP + 1e-4f)
            assertEquals(0.5f, f.x, 1e-4f)
            assertEquals(0.5f, f.y, 1e-4f)
            t += 16L
        }
        val settled = c.frame(t)
        assertTrue("expected subtle positive x nudge", settled.handOffsetXDp > 5f)
        assertTrue("expected subtle negative y nudge", settled.handOffsetYDp < -5f)
    }
}
