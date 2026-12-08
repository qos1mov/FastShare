package com.fastshare.app.gesture

import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandPoseNoiseTest {
    private val pose = HandPose(0.2, 0.0, 0.0, 0.0)

    /** Peak-to-peak x of a tracked still hand whose raw centre jitters by +-[noise] at 30 fps. */
    private fun stillSpread(leadMs: Long, noise: Double): Double {
        val rnd = Random(3)
        val tracker = HandPoseTracker()
        val xs = ArrayList<Double>()
        for (i in 0..150) {
            val x = 0.5 + (rnd.nextDouble() * 2.0 - 1.0) * noise
            val s = tracker.update(pose, x, 0.5, i * 33L, leadMs)
            if (i > 30) xs += s.x.toDouble()
        }
        return xs.max() - xs.min()
    }

    @Test
    fun predictionDoesNotAmplifyTheNoiseOfAStillHand() {
        val plain = stillSpread(0L, 0.003)
        val led = stillSpread(50L, 0.003)
        assertTrue("lead $led vs plain $plain", led <= plain * 1.05)
        assertTrue("filtered spread $plain not below the raw 0.006", plain < 0.006)
    }

    @Test
    fun gatedPredictionTable() {
        // value, velocity, lead, min speed, expected
        val rows = listOf(
            listOf(0.5, 0.1, 50.0, 0.15, 0.5),
            listOf(0.5, 0.15, 50.0, 0.15, 0.5),
            listOf(0.5, 0.3, 50.0, 0.15, 0.515),
            listOf(0.5, -1.0, 50.0, 0.15, 0.45),
            listOf(0.5, 1.0, 50.0, 0.0, 0.55)
        )
        for (r in rows) {
            assertEquals("row $r", r[4], OneEuroFilter.predictGated(r[0], r[1], r[2].toLong(), r[3]), 1e-12)
        }
        val mid = OneEuroFilter.predictGated(0.5, 0.225, 50L, 0.15)
        assertTrue(mid > 0.5 && mid < 0.5 + 0.225 * 0.05)
    }

    @Test
    fun aMovingHandIsStillLedAhead() {
        val led = HandPoseTracker()
        val plain = HandPoseTracker()
        var a = 0f
        var b = 0f
        for (i in 0..20) {
            val x = 0.2 + i * 0.03
            a = led.update(pose, x, 0.5, i * 33L, 50L).x
            b = plain.update(pose, x, 0.5, i * 33L, 0L).x
        }
        assertTrue("lead $a vs plain $b", a - b > 0.02f)
        assertTrue(abs(a - 0.8f) < 0.06f)
    }
}
