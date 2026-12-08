package com.fastshare.app.effects

import org.junit.Assert.assertEquals
import org.junit.Test

class WhoopLayersTest {
    private fun carry(x: Float, y: Float, trail: List<TrailGhost> = emptyList()) =
        WhoopFrame(WhoopPhase.CARRY, x, y, 1.2f, 10f, 1f, 0f, 1f, trail, 3f, -2f)

    @Test
    fun translationKeepsSubPixelPositions() {
        val a = WhoopLayers.main(carry(0.5f, 0.5f), 1000f, 2000f, 100f)
        val b = WhoopLayers.main(carry(0.5003f, 0.5f), 1000f, 2000f, 100f)
        // Centre 0.5 * 1000 = 500 minus half the 100 px photo; 0.5 * 2000 - 50 vertically.
        assertEquals(450f, a.translationX, 1e-3f)
        assertEquals(950f, a.translationY, 1e-3f)
        // 0.3 px of motion is drawn as 0.3 px, not rounded away or up to a whole pixel.
        assertEquals(0.3f, b.translationX - a.translationX, 0.02f)
        assertEquals(10f, a.rotationZ, 0f)
        assertEquals(3f, a.rotationX, 0f)
        assertEquals(1.2f, a.scaleX, 1e-5f)
        assertEquals(1.2f, a.scaleY, 1e-5f)
    }

    @Test
    fun hiddenFramesAndMissingGhostsDrawNothing() {
        assertEquals(0f, WhoopLayers.main(WhoopFrame.HIDDEN, 100f, 100f, 10f).alpha, 0f)
        val f = carry(0.5f, 0.5f, listOf(TrailGhost(0.4f, 0.5f, 1f, 0.3f)))
        assertEquals(0.3f, WhoopLayers.ghost(f, 0, 100f, 100f, 10f).alpha, 1e-6f)
        assertEquals(35f, WhoopLayers.ghost(f, 0, 100f, 100f, 10f).translationX, 1e-4f)
        assertEquals(0f, WhoopLayers.ghost(f, 1, 100f, 100f, 10f).alpha, 0f)
        assertEquals(0f, WhoopLayers.ghost(WhoopFrame.HIDDEN, 0, 100f, 100f, 10f).alpha, 0f)
    }

    @Test
    fun stretchIsAreaPreservingAlongTheMotion() {
        val (along, across) = Spring.squashStretch(1.44f)
        val f = WhoopFrame(WhoopPhase.SNAP, 0.5f, 0.5f, 1f, 0f, along, 0f, 1f, emptyList(), across = across)
        val t = WhoopLayers.main(f, 100f, 100f, 10f)
        assertEquals(1.44f, t.scaleX, 1e-4f)
        assertEquals(across, t.scaleY, 1e-4f)
        assertEquals(1f, t.scaleX * t.scaleY * t.scaleY, 1e-3f)
        // Moving vertically the axes swap.
        val v = WhoopLayers.main(f.copy(directionDeg = 90f), 100f, 100f, 10f)
        assertEquals(1.44f, v.scaleY, 1e-3f)
        assertEquals(across, v.scaleX, 1e-3f)
    }
}
