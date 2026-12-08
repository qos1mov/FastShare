package com.fastshare.app.effects

import android.os.Build

/**
 * How much of the glass look this phone can draw behind a held photo.
 *
 * Pure decision so it can be unit-tested against an sdkInt instead of a device:
 * - [AGSL]: Android 13 (API 33) and up, a RuntimeShader can refract the background.
 * - [BLUR]: Android 12 (API 31-32), RenderEffect.createBlurEffect exists but AGSL does not.
 * - [PLAIN]: older phones draw the photo with no effect at all; nothing is broken, just flat.
 */
enum class GlassTier { AGSL, BLUR, PLAIN }

object GlassSupport {
    const val MIN_SDK_AGSL = Build.VERSION_CODES.TIRAMISU
    const val MIN_SDK_BLUR = Build.VERSION_CODES.S

    /**
     * [sdkInt] is Build.VERSION.SDK_INT. [lowTier] is a phone the capability profile already
     * considers weak (CPU delegate): it stays on [PLAIN] so the effect never costs it frames.
     */
    fun tierFor(sdkInt: Int, lowTier: Boolean = false): GlassTier = when {
        lowTier -> GlassTier.PLAIN
        sdkInt >= MIN_SDK_AGSL -> GlassTier.AGSL
        sdkInt >= MIN_SDK_BLUR -> GlassTier.BLUR
        else -> GlassTier.PLAIN
    }

    /** Blur radius in dp for [GlassTier.BLUR]; 0 for the other tiers. */
    fun blurRadiusDp(tier: GlassTier): Float = if (tier == GlassTier.BLUR) BLUR_DP else 0f

    /**
     * Shadow under the held photo, in dp. It is drawn on every tier (including [GlassTier.PLAIN]):
     * the photo must read as lifted off the grid even without glass.
     */
    fun shadowDp(tier: GlassTier): Float = if (tier == GlassTier.PLAIN) PLAIN_SHADOW_DP else GLASS_SHADOW_DP

    private const val BLUR_DP = 12f
    private const val GLASS_SHADOW_DP = 18f
    private const val PLAIN_SHADOW_DP = 12f
}
