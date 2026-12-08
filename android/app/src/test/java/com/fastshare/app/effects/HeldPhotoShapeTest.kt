package com.fastshare.app.effects

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeldPhotoShapeTest {
    @Test
    fun theShadowOutlineIsThePhotoRoundedRectMovedInsideTheEdge() {
        val outline = InsetShape(2.dp, HeldPhotoShape).createOutline(Size(200f, 200f), LayoutDirection.Ltr, Density(2f))
        assertTrue("rounded, not a square shadow: $outline", outline is Outline.Rounded)
        val r = (outline as Outline.Rounded).roundRect
        assertEquals(4f, r.left, 1e-4f)
        assertEquals(4f, r.top, 1e-4f)
        assertEquals(196f, r.right, 1e-4f)
        assertEquals(196f, r.bottom, 1e-4f)
        // 12 dp corners at density 2, the same radius the photo itself is clipped with.
        assertEquals(24f, r.topLeftCornerRadius.x, 1e-4f)
        assertEquals(24f, r.bottomRightCornerRadius.y, 1e-4f)
    }

    @Test
    fun aTooSmallLayerNeverGetsANegativeOutline() {
        val outline = InsetShape(10.dp, HeldPhotoShape).createOutline(Size(8f, 8f), LayoutDirection.Ltr, Density(1f))
        // Zero-size corners make RoundedCornerShape return a plain rectangle; either way it must not be negative.
        val b = outline.bounds
        assertTrue("negative outline $b", b.width >= 0f && b.height >= 0f)
        assertTrue("outline outside the layer $b", b.left >= 0f && b.top >= 0f)
    }
}
