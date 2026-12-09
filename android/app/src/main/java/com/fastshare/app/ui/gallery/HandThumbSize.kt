package com.fastshare.app.ui.gallery

import com.fastshare.app.effects.WhoopTiming
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Decode size of the photo drawn in Hand Mode. Covers the largest choreographed size on screen
 * (grab lift / breathing peak / landing peak), capped by screen dimensions and device memory.
 * Pure, so it is unit-testable without a device.
 */
object HandThumbSize {
    const val CARRY_PHOTO_DP = 152f
    const val LANDING_PHOTO_DP = 160f
    const val LANDING_PEAK_SCALE = 1.12f
    const val MAX_PX = 1536
    const val LOW_RAM_MAX_PX = 768
    const val MIN_PX = 256

    /** Largest drawn size of the photo in dp. */
    fun largestDrawnDp(): Float {
        val t = WhoopTiming()
        val carryPeak = CARRY_PHOTO_DP * t.liftScale * (1f + t.breathAmplitude) * 1.1f
        return max(carryPeak, LANDING_PHOTO_DP * LANDING_PEAK_SCALE)
    }

    /** Pixels to decode for [density] and a screen of [screenWidthPx] x [screenHeightPx]. */
    fun px(density: Float, screenWidthPx: Int, screenHeightPx: Int, lowRam: Boolean): Int {
        val wanted = ceil(largestDrawnDp() * density.coerceAtLeast(1f)).toInt()
        val screen = max(screenWidthPx, screenHeightPx).coerceAtLeast(MIN_PX)
        val memory = if (lowRam) LOW_RAM_MAX_PX else MAX_PX
        return min(wanted, min(screen, memory)).coerceAtLeast(MIN_PX)
    }
}
