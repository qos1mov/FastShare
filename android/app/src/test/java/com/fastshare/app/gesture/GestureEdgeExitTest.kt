package com.fastshare.app.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A held photo carried out of the frame near an edge opens the drop window; other losses cancel. */
class GestureEdgeExitTest {
    private val config = GestureConfig()
    private val sm = GestureStateMachine(config)
    private var now = 0L

    private fun seen(x: Float, y: Float = 0.5f, photo: String? = null) {
        now += STEP
        sm.onObservation(HandObservation(now, true, 0.9f, 0.05f, 0.95f, 0, x, y, photo, null))
    }

    private fun missingFrame() {
        now += STEP
        sm.onObservation(HandObservation(now, false, 0f, 0f, 0f, 0, 0f, 0f, null, null))
    }

    private fun holdAt(x: Float, y: Float = 0.5f) {
        for (i in 1..30) {
            if (sm.state == GestureState.HOLDING) break
            seen(0.5f, 0.5f, photo = "p1")
        }
        assertEquals(GestureState.HOLDING, sm.state)
        repeat(3) { seen(x, y) }
        assertEquals(GestureState.HOLDING, sm.state)
    }

    private fun loseHandByFrames() {
        val limit = config.trackingLostTimeoutMs / STEP + 5
        for (i in 1..limit) missingFrame()
    }

    @Test
    fun carriedOutAtTheRightEdgeOpensTheWindowAndKeepsThePhoto() {
        holdAt(0.9f)
        loseHandByFrames()
        assertEquals(GestureState.TRACKING_LOST, sm.state)
        assertEquals("p1", sm.heldPhotoId())
    }

    @Test
    fun carriedOutAtTheTopEdgeOpensTheWindow() {
        holdAt(0.5f, 0.1f)
        loseHandByFrames()
        assertEquals(GestureState.TRACKING_LOST, sm.state)
    }

    @Test
    fun lostInTheMiddleOfTheFrameCancels() {
        holdAt(0.5f)
        loseHandByFrames()
        assertEquals(GestureState.CANCELLED, sm.state)
        assertNull(sm.heldPhotoId())
    }

    @Test
    fun aStalledCameraNearTheEdgeStillCancels() {
        holdAt(0.9f)
        assertEquals(GestureState.CANCELLED, sm.onTick(now + config.trackingLostTimeoutMs + 1))
        assertNull(sm.heldPhotoId())
    }

    private companion object {
        const val STEP = 33L
    }
}
