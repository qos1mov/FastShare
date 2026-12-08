package com.fastshare.app.effects

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Critically-damped-to-underdamped spring, solved in closed form so every frame is a pure function
 * of elapsed time (no accumulated state, so a dropped frame cannot change the result).
 *
 * [stiffness] and [damping] follow the usual spring constants; [bounces] of an underdamped spring
 * are what gives the grab its squash and the landing its single hop.
 */
object Spring {
    /**
     * Normalised spring position at [t] seconds: 0 at t=0, approaching 1, overshooting once for
     * a damping ratio below 1. [zeta] is the damping ratio, [omega] the undamped frequency (rad/s).
     */
    fun position(t: Float, zeta: Float, omega: Float): Float {
        if (t <= 0f) return 0f
        val z = zeta.coerceIn(0.05f, 2f)
        val w = if (omega <= 0f) 1f else omega
        return if (z < 1f) {
            val wd = w * sqrt(1f - z * z)
            1f - exp(-z * w * t) * (cos(wd * t) + z * w / wd * sin(wd * t))
        } else {
            1f - exp(-w * t) * (1f + w * t)
        }
    }

    /**
     * Squash and stretch that preserves area: a scale of [amount] along the motion means
     * 1/sqrt(scale) across it. Returns along-axis first, then across-axis.
     */
    fun squashStretch(amount: Float): Pair<Float, Float> {
        val along = amount.coerceIn(0.2f, 3f)
        return along to 1f / sqrt(along)
    }
}
