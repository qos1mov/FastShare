package com.fastshare.app.ui.gallery

import com.fastshare.app.effects.WhoopChoreographer
import com.fastshare.app.effects.WhoopTiming
import com.fastshare.app.gesture.HandPoseMath
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Decode size of the photo drawn on the hand. It must cover the largest size the photo is ever drawn
 * at (carried: lift x the largest palm scale x the carry stretch; landing: its peak), or the GPU
 * upscales a small bitmap and the edges go soft and jagged. Capped by the screen and by memory.
 * Pure, so it is unit-tested without a device.
 */
object HandThumbSize {
    const val CARRY_PHOTO_DP = 96f
    const val LANDING_PHOTO_DP = 160f
    const val LANDING_PEAK_SCALE = 1.12f
    const val MAX_PX = 1536
    const val LOW_RAM_MAX_PX = 768
    const val MIN_PX = 256

    /** Largest drawn size of the photo in dp. */
    fun largestDrawnDp(): Float {
        val palm = HandPoseMath.MAX_SCALE.toFloat()
        val carry = CARRY_PHOTO_DP * WhoopTiming().liftScale * palm * (1f + WhoopChoreographer.MAX_CARRY_STRETCH)
        return max(carry, LANDING_PHOTO_DP * LANDING_PEAK_SCALE)
    }

    /** Pixels to decode for [density] and a screen of [screenWidthPx] x [screenHeightPx]. */
    fun px(density: Float, screenWidthPx: Int, screenHeightPx: Int, lowRam: Boolean): Int {
        val wanted = ceil(largestDrawnDp() * density.coerceAtLeast(1f)).toInt()
        val screen = max(screenWidthPx, screenHeightPx).coerceAtLeast(MIN_PX)
        val memory = if (lowRam) LOW_RAM_MAX_PX else MAX_PX
        return min(wanted, min(screen, memory)).coerceAtLeast(MIN_PX)
    }
}
