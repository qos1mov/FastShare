package com.fastshare.app.ui.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandThumbSizeTest {
    @Test
    fun coversTheLargestDrawnSizeOnATypicalPhone() {
        val dp = HandThumbSize.largestDrawnDp()
        assertTrue("largest $dp dp", dp >= HandThumbSize.LANDING_PHOTO_DP * HandThumbSize.LANDING_PEAK_SCALE)
        val px = HandThumbSize.px(2.75f, 1080, 2400, lowRam = false)
        assertTrue("px $px", px >= dp * 2.75f - 1f)
        assertTrue(px > 256)
    }

    @Test
    fun cappedByScreenAndMemory() {
        assertEquals(HandThumbSize.LOW_RAM_MAX_PX, HandThumbSize.px(4f, 1080, 2400, lowRam = true))
        assertEquals(600, HandThumbSize.px(4f, 400, 600, lowRam = false))
        assertEquals(HandThumbSize.MIN_PX, HandThumbSize.px(0f, 10, 10, lowRam = false))
        assertTrue(HandThumbSize.px(5f, 1440, 3200, lowRam = false) <= HandThumbSize.MAX_PX)
    }
}
