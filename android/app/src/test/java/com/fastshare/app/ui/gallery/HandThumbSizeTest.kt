package com.fastshare.app.ui.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandThumbSizeTest {
    @Test
    fun coversTheLargestDrawnSizeOnATypicalPhone() {
        val dp = HandThumbSize.largestDrawnDp()
        assertTrue("largest $dp dp", dp > 300f)
        // 1080x2400 at density 2.75: the photo can reach ~890 px, far above the old 256.
        val px = HandThumbSize.px(2.75f, 1080, 2400, lowRam = false)
        assertTrue("px $px", px >= dp * 2.75f - 1f)
        assertTrue(px > 256)
    }

    @Test
    fun cappedByScreenAndMemory() {
        // Density 5: the photo would need ~1620 px, the memory cap holds it at 1536.
        assertEquals(HandThumbSize.MAX_PX, HandThumbSize.px(5f, 1440, 3200, lowRam = false))
        // Density 4: ~1296 px is below every cap and is decoded in full.
        val d4 = HandThumbSize.px(4f, 1440, 3200, lowRam = false)
        assertTrue("d4 $d4", d4 >= HandThumbSize.largestDrawnDp() * 4f - 1f && d4 < HandThumbSize.MAX_PX)
        assertEquals(HandThumbSize.LOW_RAM_MAX_PX, HandThumbSize.px(3f, 1080, 2400, lowRam = true))
        assertEquals(600, HandThumbSize.px(3f, 400, 600, lowRam = false))
        assertEquals(HandThumbSize.MIN_PX, HandThumbSize.px(0f, 10, 10, lowRam = false))
    }
}
