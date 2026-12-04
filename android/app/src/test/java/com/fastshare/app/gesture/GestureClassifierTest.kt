package com.fastshare.app.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Synthetic landmark fixtures: wrist at the bottom, fingers pointing up when extended. */
class GestureClassifierTest {
    private fun finger(x: Double, extended: Boolean) = listOf(
        Landmark(x, 0.60),
        Landmark(x, 0.50),
        Landmark(x, if (extended) 0.42 else 0.55),
        Landmark(x, if (extended) 0.35 else 0.62),
    )

    private fun hand(
        extended: BooleanArray,
        pinch: Boolean = false,
        ts: Long,
        score: Double = 0.95,
        jitter: Double = 0.0,
        random: Random = Random(1),
    ): HandFrame {
        val thumbTip = if (pinch) Landmark(0.38, 0.355) else Landmark(0.25, 0.55)
        val points = mutableListOf(
            Landmark(0.50, 0.80),
            Landmark(0.42, 0.72),
            Landmark(0.35, 0.66),
            Landmark(0.30, 0.60),
            thumbTip,
        )
        listOf(0.38, 0.46, 0.54, 0.62).forEachIndexed { i, x -> points += finger(x, extended[i]) }
        val noisy = points.map { p ->
            Landmark(p.x + random.nextDouble(-jitter, jitter + 1e-12), p.y + random.nextDouble(-jitter, jitter + 1e-12))
        }
        return HandFrame(noisy, score, ts)
    }

    private val open = booleanArrayOf(true, true, true, true)
    private val fist = booleanArrayOf(false, false, false, false)

    @Test
    fun featuresSeparateOpenAndFist() {
        val o = HandFeatures.from(hand(open, ts = 1))
        val f = HandFeatures.from(hand(fist, ts = 1))
        assertTrue("open ${o.openness}", o.openness > 0.9)
        assertTrue("fist ${f.openness}", f.openness < 0.05)
        assertTrue(o.pinchRatio > 0.5)
    }

    @Test
    fun palmCenterIsMeanOfPalmLandmarks() {
        val c = HandFeatures.from(hand(open, ts = 1)).palmCenter
        assertEquals((0.50 + 0.38 + 0.46 + 0.54 + 0.62) / 5, c.x, 1e-9)
        assertEquals((0.80 + 0.60 * 4) / 5, c.y, 1e-9)
    }

    @Test(expected = IllegalArgumentException::class)
    fun wrongLandmarkCountIsRejected() {
        HandFrame(List(20) { Landmark(0.0, 0.0) }, 0.9, 1)
    }

    @Test
    fun openPalmNeedsStableFrames() {
        val c = GestureClassifier()
        assertEquals(HandGesture.NONE, c.onFrame(hand(open, ts = 1)))
        assertEquals(HandGesture.NONE, c.onFrame(hand(open, ts = 2)))
        assertEquals(HandGesture.OPEN_PALM, c.onFrame(hand(open, ts = 3)))
    }

    @Test
    fun fistIsDetected() {
        val c = GestureClassifier()
        repeat(3) { c.onFrame(hand(fist, ts = it + 1L)) }
        assertEquals(HandGesture.FIST, c.current)
    }

    @Test
    fun pinchIsDetected() {
        val c = GestureClassifier()
        repeat(3) { c.onFrame(hand(open, pinch = true, ts = it + 1L)) }
        assertEquals(HandGesture.PINCH, c.current)
    }

    @Test
    fun partialHandIsNotOpenOrFist() {
        val c = GestureClassifier()
        repeat(6) { c.onFrame(hand(booleanArrayOf(true, true, false, false), ts = it + 1L)) }
        assertEquals(HandGesture.NONE, c.current)
    }

    @Test
    fun openToFistNeedsStableFrames() {
        val c = GestureClassifier()
        var ts = 0L
        repeat(3) { c.onFrame(hand(open, ts = ++ts)) }
        assertEquals(HandGesture.OPEN_PALM, c.current)
        c.onFrame(hand(fist, ts = ++ts))
        assertTrue(c.current != HandGesture.FIST)
        repeat(6) { c.onFrame(hand(fist, ts = ++ts)) }
        assertEquals(HandGesture.FIST, c.current)
    }

    @Test
    fun flickeringFramesNeverProduceFist() {
        val c = GestureClassifier()
        var ts = 0L
        repeat(3) { c.onFrame(hand(open, ts = ++ts)) }
        repeat(20) { i ->
            val g = c.onFrame(hand(if (i % 2 == 0) fist else open, ts = ++ts))
            assertEquals("frame $i", HandGesture.OPEN_PALM, g)
        }
    }

    @Test
    fun noisyOpenHandStaysOpen() {
        val c = GestureClassifier()
        val random = Random(42)
        repeat(30) { c.onFrame(hand(open, ts = it + 1L, jitter = 0.01, random = random)) }
        assertEquals(HandGesture.OPEN_PALM, c.current)
    }

    @Test
    fun lowConfidenceGivesNoneImmediately() {
        val c = GestureClassifier()
        repeat(3) { c.onFrame(hand(open, ts = it + 1L)) }
        assertEquals(HandGesture.NONE, c.onFrame(hand(open, ts = 10, score = 0.3)))
        assertEquals(HandGesture.NONE, c.onFrame(hand(open, ts = 11)))
    }

    @Test
    fun missingHandClearsState() {
        val c = GestureClassifier()
        repeat(3) { c.onFrame(hand(fist, ts = it + 1L)) }
        assertEquals(HandGesture.NONE, c.onNoHand(10))
    }

    @Test
    fun backwardsAndDuplicateTimestampsAreIgnored() {
        val c = GestureClassifier()
        repeat(3) { c.onFrame(hand(open, ts = it + 10L)) }
        assertEquals(HandGesture.OPEN_PALM, c.onFrame(hand(fist, ts = 12)))
        assertEquals(HandGesture.OPEN_PALM, c.onFrame(hand(fist, ts = 5)))
        assertEquals(HandGesture.OPEN_PALM, c.onNoHand(12))
    }

    @Test
    fun resetClearsEverything() {
        val c = GestureClassifier()
        repeat(3) { c.onFrame(hand(open, ts = it + 1L)) }
        c.reset()
        assertEquals(HandGesture.NONE, c.current)
        assertEquals(HandGesture.NONE, c.onFrame(hand(open, ts = 1)))
    }
}
