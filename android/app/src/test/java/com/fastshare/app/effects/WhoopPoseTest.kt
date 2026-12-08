package com.fastshare.app.effects

import com.fastshare.app.gesture.GestureState
import com.fastshare.app.gesture.HandPoseMath
import kotlin.math.ln
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WhoopPoseTest {
    private val base = 0.1f

    private fun grabbed(reduced: Boolean = false, rotation: Float = 0f): WhoopChoreographer {
        val c = WhoopChoreographer(reducedMotion = reduced)
        c.onHand(0.5f, 0.5f)
        c.onPose(base, rotation, 0f, 0f)
        c.onState(GestureState.HOLDING, 0L, 0.5f, 0.5f)
        c.frame(10L)
        return c
    }

    @Test
    fun aPalmTwiceAsLargeDoublesThePhoto() {
        val c = grabbed()
        val s0 = c.frame(1000L).scale
        c.onPose(base + ln(2.0).toFloat(), 0f, 0f, 0f)
        val s1 = c.frame(1100L).scale
        assertEquals(HandPoseMath.scaleOf(ln(2.0)).toFloat() * s0, s1, 1e-3f)
        assertTrue(s1 > s0 * 1.9f)
    }

    @Test
    fun theScaleIsClampedAt2point2() {
        val c = grabbed()
        val s0 = c.frame(1000L).scale
        c.onPose(base + 5f, 0f, 0f, 0f)
        val s1 = c.frame(1100L).scale
        assertTrue(s1 <= s0 * 2.2f + 1e-3f)
        c.onPose(base - 5f, 0f, 0f, 0f)
        val s2 = c.frame(1200L).scale
        assertTrue(s2 >= s0 * 0.4f - 1e-3f)
    }

    @Test
    fun thePhotoTurnsWithThePalmRelativeToTheGrab() {
        val c = grabbed(rotation = 10f)
        c.frame(1000L)
        c.onPose(base, 40f, 0f, 0f)
        assertEquals(30f, c.frame(1100L).rotationDeg, 2f)
    }

    @Test
    fun tiltFollowsThePalmButNotWithReducedMotion() {
        val c = grabbed()
        c.onPose(base, 0f, 12f, -8f)
        val f = c.frame(1000L)
        assertEquals(12f, f.rotationXDeg, 1e-3f)
        assertEquals(-8f, f.rotationYDeg, 1e-3f)
        val r = grabbed(reduced = true)
        r.onPose(base, 0f, 12f, -8f)
        val g = r.frame(1000L)
        assertEquals(0f, g.rotationXDeg, 0f)
        assertEquals(0f, g.rotationYDeg, 0f)
    }

    @Test
    fun withoutAPoseThePhotoKeepsItsLiftScale() {
        val c = WhoopChoreographer()
        c.onHand(0.5f, 0.5f)
        c.onState(GestureState.HOLDING, 0L, 0.5f, 0.5f)
        c.frame(10L)
        val withPose = grabbed()
        withPose.frame(1000L)
        assertEquals(withPose.frame(1100L).scale, c.frame(1000L).scale, 1e-3f)
    }
}
