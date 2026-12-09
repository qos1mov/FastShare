package com.fastshare.app.effects

import org.junit.Assert.assertEquals
import org.junit.Test

class WhoopLayersTest {
    private fun carry(x: Float, y: Float, offsetXDp: Float = 0f, offsetYDp: Float = 0f, trail: List<TrailGhost> = emptyList()) = WhoopFrame(
        phase = WhoopPhase.CARRY,
        x = x,
        y = y,
        scale = 1.15f,
        rotationDeg = 0f,
        stretch = 1f,
        directionDeg = 0f,
        alpha = 1f,
        trail = trail,
        handOffsetXDp = offsetXDp,
        handOffsetYDp = offsetYDp
    )

    @Test
    fun translationKeepsSubPixelPositionsAndAppliesDpOffset() {
        val a = WhoopLayers.main(carry(0.5f, 0.5f, offsetXDp = 10f, offsetYDp = -5f), 1000f, 2000f, 100f, density = 3f)
        val b = WhoopLayers.main(carry(0.5003f, 0.5f, offsetXDp = 10f, offsetYDp = -5f), 1000f, 2000f, 100f, density = 3f)
        // 0.5 * 1000 + 10*3 - 50 = 480; 0.5 * 2000 - 5*3 - 50 = 935
        assertEquals(480f, a.translationX, 1e-3f)
        assertEquals(935f, a.translationY, 1e-3f)
        assertEquals(0.3f, b.translationX - a.translationX, 0.02f)
        assertEquals(1.15f, a.scaleX, 1e-5f)
        assertEquals(1.15f, a.scaleY, 1e-5f)
    }

    @Test
    fun zeroAllocationWriteMatchesImmutableMainAndGhost() {
        val mutable = MutableWhoopFrame().apply {
            phase = WhoopPhase.FLY
            x = 0.72f
            y = 0.48f
            handOffsetXDp = 6f
            handOffsetYDp = -4f
            scale = 0.9f
            stretch = 1.2f
            across = 0.91f
            directionDeg = 0f
            alpha = 0.85f
            trailCount = 1
            trail[0].set(0.6f, 0.49f, 0.95f, 0.3f)
        }
        val snapshot = mutable.snapshot()
        val out = MutableLayerTransform()
        WhoopLayers.writeMain(mutable, 1080f, 2400f, 300f, 2.5f, out)
        val expectedMain = WhoopLayers.main(snapshot, 1080f, 2400f, 300f, 2.5f)
        assertEquals(expectedMain.translationX, out.translationX, 1e-4f)
        assertEquals(expectedMain.translationY, out.translationY, 1e-4f)
        assertEquals(expectedMain.scaleX, out.scaleX, 1e-4f)
        assertEquals(expectedMain.scaleY, out.scaleY, 1e-4f)
        assertEquals(expectedMain.alpha, out.alpha, 1e-4f)

        WhoopLayers.writeGhost(mutable, 0, 1080f, 2400f, 300f, 2.5f, out)
        val expectedGhost = WhoopLayers.ghost(snapshot, 0, 1080f, 2400f, 300f, 2.5f)
        assertEquals(expectedGhost.translationX, out.translationX, 1e-4f)
        assertEquals(expectedGhost.alpha, out.alpha, 1e-4f)
    }

    @Test
    fun hiddenFramesAndMissingGhostsDrawNothing() {
        assertEquals(0f, WhoopLayers.main(WhoopFrame.HIDDEN, 100f, 100f, 10f).alpha, 0f)
        val f = carry(0.5f, 0.5f, trail = listOf(TrailGhost(0.4f, 0.5f, 1f, 0.3f)))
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
        val v = WhoopLayers.main(f.copy(directionDeg = 90f), 100f, 100f, 10f)
        assertEquals(1.44f, v.scaleY, 1e-3f)
        assertEquals(across, v.scaleX, 1e-3f)
    }
}
