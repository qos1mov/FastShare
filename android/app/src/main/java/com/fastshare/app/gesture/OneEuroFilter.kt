package com.fastshare.app.gesture

import kotlin.math.PI
import kotlin.math.abs

/**
 * One Euro filter (Casiez et al., 2012): a low-pass whose cutoff rises with speed, so a still hand
 * does not jitter and a fast hand does not lag. Times are milliseconds; a repeated or backwards
 * timestamp returns the last output unchanged. Pure Kotlin.
 */
class OneEuroFilter(private val minCutoffHz: Double = 1.0, private val beta: Double = 0.007, private val derivativeCutoffHz: Double = 1.0) {
    init {
        require(minCutoffHz > 0.0 && derivativeCutoffHz > 0.0 && beta >= 0.0) { "bad One Euro parameters" }
    }

    private var last: Double? = null
    private var lastRaw = 0.0
    private var lastTimeMs = 0L

    /** Filtered speed in units per second; 0 before the second sample. */
    var velocityPerSec: Double = 0.0
        private set

    fun reset() {
        last = null
        velocityPerSec = 0.0
    }

    fun filter(value: Double, timeMs: Long): Double {
        val prev = last
        if (prev == null) {
            last = value
            lastRaw = value
            lastTimeMs = timeMs
            velocityPerSec = 0.0
            return value
        }
        val dt = (timeMs - lastTimeMs) / 1000.0
        if (dt <= 0.0) return prev
        // Speed of the input itself (as in the reference C++ code), not input minus the lagging output:
        // that difference grows with the lag and would make the prediction overshoot.
        val rawSpeed = (value - lastRaw) / dt
        lastRaw = value
        val speed = velocityPerSec + (rawSpeed - velocityPerSec) * alpha(derivativeCutoffHz, dt)
        val cutoff = minCutoffHz + beta * abs(speed)
        val out = prev + (value - prev) * alpha(cutoff, dt)
        last = out
        lastTimeMs = timeMs
        velocityPerSec = speed
        return out
    }

    companion object {
        /** Upper bound of the look-ahead used to hide camera latency. */
        const val MAX_PREDICTION_MS = 50L

        fun alpha(cutoffHz: Double, dtSec: Double): Double {
            val tau = 1.0 / (2.0 * PI * cutoffHz)
            return 1.0 / (1.0 + tau / dtSec)
        }

        /** Linear look-ahead of [value] by [leadMs], clamped to 0..[MAX_PREDICTION_MS]. */
        fun predict(value: Double, velocityPerSec: Double, leadMs: Long): Double =
            value + velocityPerSec * leadMs.coerceIn(0L, MAX_PREDICTION_MS) / 1000.0

        /**
         * [predict] that only leads real motion: below [minSpeed] (units per second) there is no lead,
         * at twice it the full lead, smoothly in between. The filtered speed of a still hand is noise,
         * and leading it would turn the noise into a tremble.
         */
        fun predictGated(value: Double, velocityPerSec: Double, leadMs: Long, minSpeed: Double): Double {
            if (minSpeed <= 0.0) return predict(value, velocityPerSec, leadMs)
            val u = ((abs(velocityPerSec) - minSpeed) / minSpeed).coerceIn(0.0, 1.0)
            val gate = u * u * (3.0 - 2.0 * u)
            return value + velocityPerSec * gate * leadMs.coerceIn(0L, MAX_PREDICTION_MS) / 1000.0
        }
    }
}
