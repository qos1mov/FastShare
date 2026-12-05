package com.fastshare.app.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayGeometryTest {
    @Test
    fun equalAspectsAreIdentity() {
        val p = Viewport.fillCenter(0.3f, 0.8f, 0.75f, 0.75f)
        assertEquals(0.3f, p.x, 1e-5f)
        assertEquals(0.8f, p.y, 1e-5f)
    }

    @Test
    fun wideCameraInTallViewCropsLeftAndRightEqually() {
        // visible width fraction = (3/4) / (4/3) = 0.5625, margin 0.21875 per side
        val left = Viewport.fillCenter(0.21875f, 0.5f, 4f / 3f, 3f / 4f)
        val mid = Viewport.fillCenter(0.5f, 0.5f, 4f / 3f, 3f / 4f)
        val right = Viewport.fillCenter(0.78125f, 0.5f, 4f / 3f, 3f / 4f)
        assertEquals(0f, left.x, 1e-4f)
        assertEquals(0.5f, mid.x, 1e-5f)
        assertEquals(1f, right.x, 1e-4f)
        assertEquals(0.5f, mid.y, 1e-5f)
    }

    @Test
    fun tallCameraInSquareViewCropsTopAndBottom() {
        val top = Viewport.fillCenter(0.5f, 0.25f, 0.5f, 1f)
        val bottom = Viewport.fillCenter(0.5f, 0.75f, 0.5f, 1f)
        assertEquals(0f, top.y, 1e-5f)
        assertEquals(1f, bottom.y, 1e-5f)
        assertEquals(0.5f, top.x, 1e-5f)
    }

    @Test
    fun handInCroppedMarginMapsOffScreen() {
        val p = Viewport.fillCenter(0.05f, 0.5f, 4f / 3f, 3f / 4f)
        assertTrue(p.x < 0f)
    }

    @Test
    fun invalidAspectsFallBackToIdentity() {
        val p = Viewport.fillCenter(0.4f, 0.6f, 0f, 1f)
        assertEquals(0.4f, p.x, 1e-6f)
        assertEquals(0.6f, p.y, 1e-6f)
    }

    @Test
    fun viewportUsesTheAspectsItIsGiven() {
        val v = Viewport()
        v.cameraAspect = 4f / 3f
        v.viewAspect = 3f / 4f
        assertEquals(0f, v.map(0.21875f, 0.5f).x, 1e-4f)
    }

    @Test
    fun frontCameraMirrorThenCropKeepsLeftRightOfTheUser() {
        // Upright, mirrored front camera: the user's right-hand side of the screen is x > 0.5.
        val (dx, dy) = CoordinateMapper.toDisplay(0.2, 0.5, 0, true)
        assertEquals(0.8, dx, 1e-9)
        val p = Viewport.fillCenter(dx.toFloat(), dy.toFloat(), 3f / 4f, 3f / 4f)
        assertTrue(p.x > 0.5f)
    }

    @Test
    fun rotation90ThenMirrorMatchesTheDocumentedMapping() {
        val (dx, dy) = CoordinateMapper.toDisplay(0.25, 0.75, 90, true)
        // rotation 90: (1 - y, x) = (0.25, 0.25); mirror: x -> 0.75
        assertEquals(0.75, dx, 1e-9)
        assertEquals(0.25, dy, 1e-9)
    }

    @Test
    fun receiverZoneCoversTheEdgeAndBeyond() {
        val right = ReceiverZone.rect(ReceiverSide.RIGHT)
        assertTrue(right.contains(0.9f, 0.5f))
        assertTrue(right.contains(1.3f, 0.5f))
        assertFalse(right.contains(0.7f, 0.5f))
        val left = ReceiverZone.rect(ReceiverSide.LEFT)
        assertTrue(left.contains(0.1f, 0.5f))
        assertTrue(left.contains(-0.3f, 0.5f))
        val top = ReceiverZone.rect(ReceiverSide.TOP)
        assertTrue(top.contains(0.5f, 0.1f))
        assertFalse(top.contains(0.5f, 0.6f))
    }

    @Test
    fun receiverZoneRejectsBadDepth() {
        assertThrows(IllegalArgumentException::class.java) { ReceiverZone.rect(ReceiverSide.RIGHT, 0f) }
        assertThrows(IllegalArgumentException::class.java) { ReceiverZone.rect(ReceiverSide.RIGHT, 1.5f) }
    }

    @Test
    fun invertedRectIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { NormRect(0.5f, 0f, 0.2f, 1f) }
    }

    @Test
    fun rectHitTesterReturnsFirstMatchAndHonoursSlop() {
        val t = RectHitTester(slop = 0.02f)
        assertNull(t.hit(0.5f, 0.5f))
        t.update(listOf("a" to NormRect(0.1f, 0.6f, 0.4f, 0.9f), "b" to NormRect(0.3f, 0.6f, 0.6f, 0.9f)))
        assertEquals("a", t.hit(0.35f, 0.7f))
        assertEquals("b", t.hit(0.5f, 0.7f))
        assertEquals("a", t.hit(0.09f, 0.7f))
        assertNull(t.hit(0.05f, 0.7f))
        assertNull(t.hit(0.5f, 0.3f))
    }

    @Test
    fun zoneHitTesterMatchesOnlyItsRect() {
        val z = ZoneHitTester(ReceiverZone.ID, ReceiverZone.rect(ReceiverSide.RIGHT))
        assertEquals(ReceiverZone.ID, z.hit(0.95f, 0.2f))
        assertNull(z.hit(0.5f, 0.2f))
    }
}
