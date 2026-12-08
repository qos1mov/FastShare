package com.fastshare.app.effects

import com.fastshare.app.gesture.GestureState
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarrySmoothingTest {
    private fun Random.between(from: Float, until: Float): Float = from + (until - from) * nextFloat()

    private data class Drawn(val timeMs: Double, val pose: CarryPose)

    /**
     * Replays a carry: the camera samples [hand] every 1000/[cameraFps] ms (sample and hold, like a
     * real camera), the screen draws every 1000/[displayFps] ms and steps the smoother each frame.
     */
    private fun replay(cameraFps: Int, displayFps: Int, durationMs: Int, hand: (Double) -> CarryTarget): List<Drawn> {
        val camPeriod = 1000.0 / cameraFps
        val drawPeriod = 1000.0 / displayFps
        var smoother = CarrySmoother.at(hand(0.0))
        val out = ArrayList<Drawn>()
        var t = 0.0
        while (t <= durationMs) {
            val next = t + drawPeriod
            val sampled = hand(kotlin.math.floor(next / camPeriod) * camPeriod)
            smoother = smoother.step(sampled, drawPeriod.toFloat())
            out += Drawn(next, smoother.pose)
            t = next
        }
        return out
    }

    private fun still(x: Float = 0.5f) = CarryTarget(x, 0.5f, 1.18f, 0f, 0f, 0f)

    @Test
    fun aNoisyStillHandKeepsThePhotoStill() {
        for (display in listOf(60, 120)) {
            val rnd = Random(42)
            // Noise a filtered still hand still has: 0.3% of the screen, 2% of size, 2 deg turn, 3 deg tilt.
            val noisy = replay(30, display, 3000) {
                CarryTarget(
                    0.5f + rnd.between(-0.003f, 0.003f),
                    0.5f + rnd.between(-0.003f, 0.003f),
                    1.18f + rnd.between(-0.02f, 0.02f),
                    rnd.between(-2f, 2f),
                    rnd.between(-3f, 3f),
                    rnd.between(-3f, 3f)
                )
            }
            val settled = noisy.filter { it.timeMs > 200.0 }
            val first = settled.first().pose
            for (d in settled) {
                val p = d.pose
                assertTrue("$display fps: still hand reported motion at ${d.timeMs}", p.still)
                assertTrue("$display fps: x moved ${abs(p.x - first.x)}", abs(p.x - first.x) < 0.0005f)
                assertTrue("$display fps: y moved ${abs(p.y - first.y)}", abs(p.y - first.y) < 0.0005f)
                assertTrue("$display fps: scale moved", abs(p.scale - first.scale) < 0.002f)
                assertTrue("$display fps: turn moved", abs(p.rotationDeg - first.rotationDeg) < 0.2f)
                assertTrue("$display fps: tilt moved", abs(p.tiltXDeg - first.tiltXDeg) < 0.3f && abs(p.tiltYDeg - first.tiltYDeg) < 0.3f)
            }
        }
    }

    @Test
    fun aFastHandIsFollowedWithinOneHundredMilliseconds() {
        // One screen width per second, the photo doubling in size per second and 180 deg/s of turn.
        val v = 1.0
        val sv = 1.0
        val rv = 180.0
        // A quick palm tilt: 40 deg/s stays inside the 30 deg clamp over the 700 ms replay.
        val tv = 40.0
        for (display in listOf(60, 120)) {
            val drawn = replay(30, display, 700) { t ->
                val s = t / 1000.0
                CarryTarget((0.1 + v * s).toFloat(), 0.5f, (1.0 + sv * s).toFloat(), (rv * s).toFloat(), (tv * s).toFloat(), 0f)
            }
            for (d in drawn.filter { it.timeMs in 300.0..700.0 }) {
                val s = d.timeMs / 1000.0
                val lagX = ((0.1 + v * s) - d.pose.x) / v * 1000.0
                val lagScale = ((1.0 + sv * s) - d.pose.scale) / sv * 1000.0
                val lagTurn = (rv * s - d.pose.rotationDeg) / rv * 1000.0
                val lagTilt = (tv * s - d.pose.tiltXDeg) / tv * 1000.0
                assertTrue("$display fps: position lags $lagX ms", lagX in 0.0..100.0)
                assertTrue("$display fps: scale lags $lagScale ms", lagScale in 0.0..100.0)
                assertTrue("$display fps: turn lags $lagTurn ms", lagTurn in 0.0..100.0)
                assertTrue("$display fps: tilt lags $lagTilt ms", lagTilt in 0.0..100.0)
                assertTrue("$display fps: a moving hand is not still", !d.pose.still)
            }
        }
    }

    @Test
    fun aThirtyFpsCameraDrawsWithoutJumpsAtSixtyAndOneHundredTwentyFps() {
        val v = 0.8
        for (display in listOf(60, 120)) {
            val drawn = replay(30, display, 900) { t -> still((0.1 + v * t / 1000.0).toFloat()) }
            val steady = drawn.filter { it.timeMs > 250.0 }
            val expected = v * (1000.0 / display) / 1000.0
            val steps = steady.zipWithNext { a, b -> (b.pose.x - a.pose.x).toDouble() }
            // The raw camera input moves 0 on most frames and 30/display x the speed on the others;
            // the smoothed photo must move forward on every frame, never stop or leap.
            for (step in steps) {
                assertTrue("$display fps: step $step vs expected $expected", step > expected * 0.4 && step < expected * 1.7)
            }
            val changes = steps.zipWithNext { a, b -> abs(b - a) }
            assertTrue("$display fps: step changes ${changes.max()} too big", changes.max() < expected * 0.8)
        }
    }

    @Test
    fun theResultDoesNotDependOnTheFrameRate() {
        val channel = CarrySmoothing().position
        var a = SmoothState.at(0f)
        var b = SmoothState.at(0f)
        repeat(6) { a = a.next(1f, 1000f / 60f, channel) }
        repeat(12) { b = b.next(1f, 1000f / 120f, channel) }
        assertEquals(a.value, b.value, 1e-4f)
        assertEquals(a.velocity, b.velocity, 1e-5f)
        // Critically damped: it approaches the target without ever passing it.
        var c = SmoothState.at(0f)
        repeat(200) {
            c = c.next(1f, 8f, channel)
            assertTrue("overshoot ${c.value}", c.value <= 1f + 1e-6f)
        }
        assertEquals(1f, c.value, 0.002f)
    }

    @Test
    fun aZeroOrBackwardsFrameChangesNothing() {
        val s = SmoothState(0.3f, 0.001f, false)
        assertEquals(s, s.next(0.9f, 0f, CarrySmoothing().position))
        assertEquals(s, s.next(0.9f, -5f, CarrySmoothing().position))
    }

    @Test
    fun aStillHandCarryHasNoSquashNoLeanAndNoTrail() {
        val c = WhoopChoreographer()
        c.onHand(0.5f, 0.5f)
        c.onPose(0.1f, 0f, 0f, 0f)
        c.onState(GestureState.HOLDING, 0L, 0.5f, 0.5f)
        val rnd = Random(7)
        var t = 0L
        var x0 = Float.NaN
        while (t < 2000L) {
            if (t % 33L < 8L) {
                c.onHand(0.5f + rnd.between(-0.002f, 0.002f), 0.5f + rnd.between(-0.002f, 0.002f))
                c.onPose(0.1f + rnd.between(-0.01f, 0.01f), rnd.between(-1f, 1f), rnd.between(-1f, 1f), 0f)
            }
            val f = c.frame(t)
            if (t > 400L) {
                assertEquals(WhoopPhase.CARRY, f.phase)
                if (x0.isNaN()) x0 = f.x
                assertEquals("stretch at $t", 1f, f.stretch, 1e-6f)
                assertEquals("squash at $t", 1f, f.across, 1e-6f)
                assertTrue("trail at $t", f.trail.isEmpty())
                assertTrue("x moved at $t", abs(f.x - x0) < 0.0005f)
            }
            t += 8L
        }
    }

    @Test
    fun badChannelsAreRefused() {
        assertTrue(runCatching { SmoothChannel(halfLifeMs = 0f) }.isFailure)
        assertTrue(runCatching { SmoothChannel(halfLifeMs = 10f, deadzone = -1f) }.isFailure)
    }
}
