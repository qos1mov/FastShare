package com.fastshare.app.gesture

import kotlin.math.ln
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandPoseTest {
    /** 21 landmarks; only wrist (0), index MCP (5), middle MCP (9) and pinky MCP (17) matter. */
    private fun hand(wrist: Landmark, index: Landmark, middle: Landmark, pinky: Landmark): List<Landmark> = List(21) { i ->
        when (i) {
            0 -> wrist
            5 -> index
            9 -> middle
            17 -> pinky
            else -> Landmark(0.5, 0.5)
        }
    }

    private val upright = hand(Landmark(0.5, 0.7), Landmark(0.6, 0.5), Landmark(0.5, 0.5), Landmark(0.4, 0.5))

    @Test
    fun scaleTable() {
        // palm size, reference, expected scale
        val rows = listOf(
            Triple(0.2, 0.2, 1.0),
            Triple(0.3, 0.2, 1.5),
            Triple(0.1, 0.2, 0.5),
            Triple(1.0, 0.2, 2.2),
            Triple(0.01, 0.2, 0.4),
            Triple(0.0, 0.2, 1.0),
            Triple(0.2, 0.0, 1.0)
        )
        for ((size, ref, expected) in rows) {
            assertEquals("size=$size ref=$ref", expected, HandPoseMath.scaleOf(HandPoseMath.logScale(size, ref)), 1e-9)
        }
    }

    @Test
    fun logScaleIsSymmetric() {
        assertEquals(-HandPoseMath.logScale(0.4, 0.2), HandPoseMath.logScale(0.1, 0.2), 1e-12)
        assertEquals(ln(2.0), HandPoseMath.logScale(0.4, 0.2), 1e-12)
    }

    @Test
    fun rotationTable() {
        // middle MCP relative to a wrist at (0.5, 0.5) -> expected degrees
        val rows = listOf(
            Landmark(0.5, 0.3) to 0.0,
            Landmark(0.7, 0.5) to 90.0,
            Landmark(0.3, 0.5) to -90.0,
            Landmark(0.7, 0.3) to 45.0,
            Landmark(0.5, 0.7) to 180.0
        )
        for ((middle, expected) in rows) {
            val pose = HandPoseMath.from(hand(Landmark(0.5, 0.5), Landmark(0.6, 0.4), middle, Landmark(0.4, 0.4)), 0, false)
            assertEquals("middle=$middle", expected, pose.rotationDeg, 1e-9)
        }
    }

    @Test
    fun uprightHandIsUntiltedAndSizedFromLengthAndWidth() {
        val pose = HandPoseMath.from(upright, 0, false)
        assertEquals(0.0, pose.rotationDeg, 1e-9)
        assertEquals(0.0, pose.tiltXDeg, 1e-9)
        assertEquals(0.0, pose.tiltYDeg, 1e-9)
        assertEquals(0.2, pose.palmSize, 1e-9)
    }

    @Test
    fun tiltFollowsDepthAndIsClamped() {
        // right side (x = 0.6) farther by 0.2 over a 0.2 wide palm -> 45 deg, clamped to 30
        val rightFar = hand(Landmark(0.5, 0.7), Landmark(0.6, 0.5, 0.2), Landmark(0.5, 0.5), Landmark(0.4, 0.5))
        assertEquals(HandPoseMath.MAX_TILT_DEG, HandPoseMath.from(rightFar, 0, false).tiltYDeg, 1e-9)
        val slight = hand(Landmark(0.5, 0.7), Landmark(0.6, 0.5, 0.02), Landmark(0.5, 0.5), Landmark(0.4, 0.5))
        assertTrue(HandPoseMath.from(slight, 0, false).tiltYDeg in 5.0..6.0)
        // fingers (top) nearer than the wrist -> negative tilt around the x axis
        val topNear = hand(Landmark(0.5, 0.7, 0.0), Landmark(0.6, 0.5), Landmark(0.5, 0.5, -0.02), Landmark(0.4, 0.5))
        assertTrue(HandPoseMath.from(topNear, 0, false).tiltXDeg < 0.0)
    }

    @Test
    fun mirroringFlipsRotationAndSideTilt() {
        val lean = hand(Landmark(0.5, 0.7), Landmark(0.7, 0.5, 0.02), Landmark(0.6, 0.5), Landmark(0.5, 0.5))
        val plain = HandPoseMath.from(lean, 0, false)
        val mirrored = HandPoseMath.from(lean, 0, true)
        assertEquals(-plain.rotationDeg, mirrored.rotationDeg, 1e-9)
        assertEquals(-plain.tiltYDeg, mirrored.tiltYDeg, 1e-9)
    }

    @Test
    fun unwrapTable() {
        val rows = listOf(
            Triple(null, 170.0, 170.0),
            Triple(170.0, -170.0, 190.0),
            Triple(-170.0, 170.0, -190.0),
            Triple(10.0, 20.0, 20.0),
            Triple(350.0, 0.0, 360.0)
        )
        for ((prev, next, expected) in rows) {
            assertEquals("prev=$prev next=$next", expected, HandPoseMath.unwrap(prev, next), 1e-9)
        }
    }

    @Test
    fun trackerKeepsAStillHandStillAndResets() {
        val tracker = HandPoseTracker()
        val pose = HandPoseMath.from(upright, 0, false)
        var s = tracker.update(pose, 0.5, 0.5, 0L, 50L)
        for (t in 1..30) s = tracker.update(pose, 0.5, 0.5, t * 33L, 50L)
        assertEquals(0.5f, s.x, 1e-6f)
        assertEquals(ln(0.2).toFloat(), s.logPalmSize, 1e-6f)
        tracker.reset()
        val first = tracker.update(pose, 0.9, 0.1, 2000L, 50L)
        assertEquals(0.9f, first.x, 1e-6f)
        assertEquals(0.1f, first.y, 1e-6f)
    }

    @Test
    fun trackerPredictsAheadOfAMovingHandButNotBeyondTheInput() {
        val tracker = HandPoseTracker()
        val pose = HandPoseMath.from(upright, 0, false)
        var lagging = 0f
        var leading = 0f
        val noLead = HandPoseTracker()
        for (i in 0..20) {
            val x = 0.2 + i * 0.02
            leading = tracker.update(pose, x, 0.5, i * 33L, 50L).x
            lagging = noLead.update(pose, x, 0.5, i * 33L, 0L).x
        }
        assertTrue("prediction moves ahead of the plain filter", leading > lagging)
        // 0.02 per 33 ms is ~0.6/s, so 50 ms of lead adds at most ~0.03 beyond the true 0.6
        assertTrue(leading < 0.6f + 0.035f)
    }

    @Test
    fun trackerUnwrapsRotationAcrossTheTurn() {
        val tracker = HandPoseTracker()
        val a = HandPose(0.2, 179.0, 0.0, 0.0)
        val b = HandPose(0.2, -179.0, 0.0, 0.0)
        tracker.update(a, 0.5, 0.5, 0L, 0L)
        val s = tracker.update(b, 0.5, 0.5, 33L, 0L)
        assertTrue("no 358 degree swing, got ${s.rotationDeg}", s.rotationDeg in 178f..182f)
    }
}
