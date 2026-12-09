package com.fastshare.app.effects

import android.os.Build

/**
 * Visual effects tier for Hand Mode. Automatically sheds GPU-heavy effects (blur, AGSL shader,
 * multi-layer motion trails) on weak or frame-dropping phones while preserving smooth graphicsLayer motion.
 */
enum class EffectsTier {
    /** Capable device (API 33+ or 31-32 with headroom): blur, glow ring, trails, soft shadow. */
    FULL,

    /** Weak/slow phone or older API: disables heavy blur/shader/trails, keeps crisp motion & scrim. */
    REDUCED_FX,

    /** System reduced motion: simple alpha fades only. */
    MINIMAL
}

data class EffectsProfile(
    val tier: EffectsTier,
    val enableBlur: Boolean,
    val enableShader: Boolean,
    val enableTrails: Boolean,
    val enableRing: Boolean,
    val enableBackdropDim: Boolean,
    val maxGhosts: Int,
    val blurRadiusDp: Float,
    val shadowDp: Float
)

/**
 * Pure policy mapping device facts, reduced-motion setting, and live frame performance onto
 * an [EffectsProfile]. Unit-testable without an Android device.
 */
object EffectsPolicy {
    const val MAX_GHOSTS_FULL = 4
    const val BLUR_RADIUS_AGSL_DP = 16f
    const val BLUR_RADIUS_S_DP = 14f
    const val FULL_SHADOW_DP = 20f
    const val PLAIN_SHADOW_DP = 14f

    fun profileFor(sdkInt: Int, lowTierDevice: Boolean, reducedMotion: Boolean, slowFramesDetected: Boolean = false): EffectsProfile {
        if (reducedMotion) {
            return EffectsProfile(
                tier = EffectsTier.MINIMAL,
                enableBlur = false,
                enableShader = false,
                enableTrails = false,
                enableRing = false,
                enableBackdropDim = false,
                maxGhosts = 0,
                blurRadiusDp = 0f,
                shadowDp = 0f
            )
        }
        val slow = lowTierDevice || slowFramesDetected
        if (slow) {
            return EffectsProfile(
                tier = EffectsTier.REDUCED_FX,
                enableBlur = false,
                enableShader = false,
                enableTrails = false,
                enableRing = false,
                enableBackdropDim = true,
                maxGhosts = 0,
                blurRadiusDp = 0f,
                shadowDp = PLAIN_SHADOW_DP
            )
        }
        val canAgsl = sdkInt >= Build.VERSION_CODES.TIRAMISU
        val canBlur = sdkInt >= Build.VERSION_CODES.S
        return EffectsProfile(
            tier = if (canBlur) EffectsTier.FULL else EffectsTier.REDUCED_FX,
            enableBlur = canBlur,
            enableShader = canAgsl,
            enableTrails = true,
            enableRing = true,
            enableBackdropDim = true,
            maxGhosts = MAX_GHOSTS_FULL,
            blurRadiusDp = when {
                canAgsl -> BLUR_RADIUS_AGSL_DP
                canBlur -> BLUR_RADIUS_S_DP
                else -> 0f
            },
            shadowDp = if (canBlur) FULL_SHADOW_DP else PLAIN_SHADOW_DP
        )
    }
}

/**
 * Zero-allocation frame-time monitor. Records frame deltas during active animations and latches
 * [isSlow] when sustained slow frames exceed [slowFrameMs], so heavy GPU effects turn off
 * automatically on thermal-throttled or slow phones without flickering.
 */
class FrameBudgetMonitor(
    private val slowFrameMs: Float = DEFAULT_SLOW_FRAME_MS,
    private val windowSize: Int = DEFAULT_WINDOW_SIZE,
    private val slowCountThreshold: Int = DEFAULT_SLOW_COUNT
) {
    init {
        require(slowFrameMs > 0f) { "slowFrameMs must be positive" }
        require(windowSize >= 1 && slowCountThreshold in 1..windowSize) { "invalid window parameters" }
    }

    private val slowFlags = BooleanArray(windowSize)
    private var cursor = 0
    private var filled = 0
    private var slowCount = 0

    var isSlow: Boolean = false
        private set

    fun recordFrame(dtMs: Float): Boolean {
        if (dtMs <= 0f || dtMs > IGNORE_STALL_MS) return isSlow
        val wasSlow = if (filled == windowSize) slowFlags[cursor] else false
        if (wasSlow) slowCount--
        val nowSlow = dtMs > slowFrameMs
        slowFlags[cursor] = nowSlow
        if (nowSlow) slowCount++
        cursor = (cursor + 1) % windowSize
        if (filled < windowSize) filled++
        if (filled >= windowSize && slowCount >= slowCountThreshold) {
            isSlow = true
        }
        return isSlow
    }

    fun reset() {
        slowFlags.fill(false)
        cursor = 0
        filled = 0
        slowCount = 0
        isSlow = false
    }

    companion object {
        /** Above ~38 fps threshold (26 ms/frame) on a 60+ Hz display counts as struggling. */
        const val DEFAULT_SLOW_FRAME_MS = 26f
        const val DEFAULT_WINDOW_SIZE = 16
        const val DEFAULT_SLOW_COUNT = 8

        /** Pause/resume gaps above 250 ms are lifecycle stalls, not GPU frame drops. */
        const val IGNORE_STALL_MS = 250f
    }
}
