package com.fastshare.app.effects

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tanh

/**
 * Configuration for the subtle, heavily damped hand nudge on the held photo.
 *
 * The hand is only a trigger: it never scales, rotates, or tilts the photo, and its position
 * contributes at most [maxOffsetDp] (24 dp) of viscous micro-parallax around the centre.
 */
data class HandNudgeConfig(
    val halfLifeMs: Float = 110f,
    val deadzoneDp: Float = 0.6f,
    val wakeDistanceDp: Float = 1.8f,
    val maxOffsetDp: Float = MAX_OFFSET_DP,
    val sensitivityDp: Float = 48f
) {
    init {
        require(halfLifeMs > 0f) { "halfLifeMs must be positive" }
        require(deadzoneDp >= 0f && wakeDistanceDp >= 0f) { "thresholds must not be negative" }
        require(maxOffsetDp > 0f) { "maxOffsetDp must be positive" }
        require(sensitivityDp >= 0f) { "sensitivityDp must not be negative" }
    }

    companion object {
        const val MAX_OFFSET_DP = 24f
    }
}

/** Pure math helpers for converting normalized hand position into a bounded dp offset. */
object HandNudgeMath {
    private const val LN2 = 0.6931472f
    private const val MAX_STEP_MS = 64f
    private const val REST_WINDOW_MS = 250f

    /**
     * Maps normalized hand displacement ([dx], [dy] from the grab anchor) onto a soft-saturated
     * target vector whose Euclidean norm never exceeds [maxOffsetDp].
     */
    fun targetX(dx: Float, dy: Float, sensitivityDp: Float, maxOffsetDp: Float): Float {
        val rx = dx * sensitivityDp
        val ry = dy * sensitivityDp
        val r = hypot(rx, ry)
        if (r <= 1e-5f || maxOffsetDp <= 0f) return 0f
        val saturated = (maxOffsetDp * tanh((r / maxOffsetDp).toDouble()).toFloat()).coerceAtMost(maxOffsetDp)
        return rx * (saturated / r)
    }

    fun targetY(dx: Float, dy: Float, sensitivityDp: Float, maxOffsetDp: Float): Float {
        val rx = dx * sensitivityDp
        val ry = dy * sensitivityDp
        val r = hypot(rx, ry)
        if (r <= 1e-5f || maxOffsetDp <= 0f) return 0f
        val saturated = (maxOffsetDp * tanh((r / maxOffsetDp).toDouble()).toFloat()).coerceAtMost(maxOffsetDp)
        return ry * (saturated / r)
    }

    /**
     * Critically damped spring step writing nothing to the heap.
     * Pack/return is avoided in the hot path by [HandNudgeSmoother], while [stepChannel] stays pure.
     */
    fun stepChannel(
        value: Float,
        velocity: Float,
        resting: Boolean,
        target: Float,
        dtMs: Float,
        halfLifeMs: Float,
        deadzone: Float,
        wakeDistance: Float
    ): SmoothState {
        if (dtMs <= 0f) return SmoothState(value, velocity, resting)
        val distance = abs(target - value)
        val awake = if (resting) {
            distance > max(wakeDistance, deadzone)
        } else {
            distance > deadzone || abs(velocity) * REST_WINDOW_MS > deadzone
        }
        if (!awake) return SmoothState(value, 0f, true)
        val omega = LN2 / halfLifeMs
        val dt = min(dtMs, MAX_STEP_MS)
        val decay = exp(-omega * dt)
        val delta = value - target
        val c = velocity + omega * delta
        val nextValue = target + (delta + c * dt) * decay
        val nextVelocity = (velocity - c * omega * dt) * decay
        return SmoothState(nextValue, nextVelocity, false)
    }
}

/**
 * Zero-allocation critically damped hand-nudge filter in dp space.
 * Holds only primitive fields so stepping once per display frame creates zero garbage.
 */
class HandNudgeSmoother(private val config: HandNudgeConfig = HandNudgeConfig()) {
    var offsetXDp: Float = 0f
        private set
    var offsetYDp: Float = 0f
        private set

    private var vxDp: Float = 0f
    private var vyDp: Float = 0f
    private var restingX: Boolean = true
    private var restingY: Boolean = true
    private var anchorX: Float = 0.5f
    private var anchorY: Float = 0.5f

    fun reset(anchorX: Float = 0.5f, anchorY: Float = 0.5f) {
        this.anchorX = anchorX
        this.anchorY = anchorY
        offsetXDp = 0f
        offsetYDp = 0f
        vxDp = 0f
        vyDp = 0f
        restingX = true
        restingY = true
    }

    fun step(handX: Float, handY: Float, dtMs: Float) {
        val dx = handX - anchorX
        val dy = handY - anchorY
        val targetX = HandNudgeMath.targetX(dx, dy, config.sensitivityDp, config.maxOffsetDp)
        val targetY = HandNudgeMath.targetY(dx, dy, config.sensitivityDp, config.maxOffsetDp)

        stepX(targetX, dtMs)
        stepY(targetY, dtMs)
        clampRadial()
    }

    fun stepToZero(dtMs: Float) {
        stepX(0f, dtMs)
        stepY(0f, dtMs)
        clampRadial()
    }

    private fun stepX(target: Float, dtMs: Float) {
        if (dtMs <= 0f) return
        val dist = abs(target - offsetXDp)
        val awake = if (restingX) {
            dist > max(config.wakeDistanceDp, config.deadzoneDp)
        } else {
            dist > config.deadzoneDp || abs(vxDp) * REST_WINDOW_MS > config.deadzoneDp
        }
        if (!awake) {
            vxDp = 0f
            restingX = true
            return
        }
        val omega = LN2 / config.halfLifeMs
        val dt = min(dtMs, MAX_STEP_MS)
        val decay = exp(-omega * dt)
        val delta = offsetXDp - target
        val c = vxDp + omega * delta
        offsetXDp = target + (delta + c * dt) * decay
        vxDp = (vxDp - c * omega * dt) * decay
        restingX = false
    }

    private fun stepY(target: Float, dtMs: Float) {
        if (dtMs <= 0f) return
        val dist = abs(target - offsetYDp)
        val awake = if (restingY) {
            dist > max(config.wakeDistanceDp, config.deadzoneDp)
        } else {
            dist > config.deadzoneDp || abs(vyDp) * REST_WINDOW_MS > config.deadzoneDp
        }
        if (!awake) {
            vyDp = 0f
            restingY = true
            return
        }
        val omega = LN2 / config.halfLifeMs
        val dt = min(dtMs, MAX_STEP_MS)
        val decay = exp(-omega * dt)
        val delta = offsetYDp - target
        val c = vyDp + omega * delta
        offsetYDp = target + (delta + c * dt) * decay
        vyDp = (vyDp - c * omega * dt) * decay
        restingY = false
    }

    private fun clampRadial() {
        val r = hypot(offsetXDp, offsetYDp)
        val maxDp = config.maxOffsetDp
        if (r > maxDp && r > 1e-5f) {
            val scale = maxDp / r
            offsetXDp *= scale
            offsetYDp *= scale
        }
    }

    private companion object {
        const val LN2 = 0.6931472f
        const val MAX_STEP_MS = 64f
        const val REST_WINDOW_MS = 250f
    }
}
