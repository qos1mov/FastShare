package com.fastshare.app.gesture

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OneEuroFilterTest {
    @Test
    fun firstSampleIsPassedThroughAndAConstantStaysConstant() {
        val f = OneEuroFilter()
        assertEquals(3.0, f.filter(3.0, 0L), 0.0)
        for (t in 1..50) assertEquals(3.0, f.filter(3.0, t * 16L), 1e-12)
        assertEquals(0.0, f.velocityPerSec, 1e-12)
    }

    @Test
    fun repeatedOrBackwardsTimestampsKeepTheLastOutput() {
        val f = OneEuroFilter()
        f.filter(0.0, 100L)
        val out = f.filter(1.0, 133L)
        assertEquals(out, f.filter(5.0, 133L), 0.0)
        assertEquals(out, f.filter(-5.0, 120L), 0.0)
    }

    @Test
    fun aStepIsApproachedMonotonicallyWithoutOvershoot() {
        val f = OneEuroFilter(minCutoffHz = 1.0, beta = 0.5)
        f.filter(0.0, 0L)
        var prev = 0.0
        for (t in 1..60) {
            val v = f.filter(1.0, t * 16L)
            assertTrue(v >= prev && v <= 1.0)
            prev = v
        }
        assertTrue(prev > 0.9)
    }

    @Test
    fun higherBetaFollowsFastMotionWithLessLag() {
        val slow = OneEuroFilter(minCutoffHz = 1.0, beta = 0.0)
        val fast = OneEuroFilter(minCutoffHz = 1.0, beta = 5.0)
        var a = 0.0
        var b = 0.0
        for (t in 0..20) {
            val x = t * 0.05
            a = slow.filter(x, t * 16L)
            b = fast.filter(x, t * 16L)
        }
        assertTrue(abs(1.0 - b) < abs(1.0 - a))
    }

    @Test
    fun jitterIsReduced() {
        val f = OneEuroFilter(minCutoffHz = 1.0, beta = 0.007)
        var maxDev = 0.0
        for (t in 0..100) {
            val noisy = 0.5 + if (t % 2 == 0) 0.01 else -0.01
            val v = f.filter(noisy, t * 16L)
            if (t > 10) maxDev = maxOf(maxDev, abs(v - 0.5))
        }
        assertTrue("deviation $maxDev", maxDev < 0.005)
    }

    @Test
    fun predictionTable() {
        // value, velocity per second, lead ms, expected
        val rows = listOf(
            listOf(0.5, 1.0, 0.0, 0.5),
            listOf(0.5, 1.0, 20.0, 0.52),
            listOf(0.5, 1.0, 50.0, 0.55),
            listOf(0.5, 1.0, 200.0, 0.55),
            listOf(0.5, -2.0, 50.0, 0.4),
            listOf(0.5, 1.0, -30.0, 0.5)
        )
        for (r in rows) {
            assertEquals("row $r", r[3], OneEuroFilter.predict(r[0], r[1], r[2].toLong()), 1e-12)
        }
    }

    @Test
    fun badParametersAreRefused() {
        assertThrows(IllegalArgumentException::class.java) { OneEuroFilter(minCutoffHz = 0.0) }
        assertThrows(IllegalArgumentException::class.java) { OneEuroFilter(beta = -1.0) }
    }
}
