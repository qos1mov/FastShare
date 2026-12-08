package com.fastshare.app.effects

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Time-based smoothing for one channel of the carried photo (position, scale, turn, tilt).
 *
 * A critically damped spring integrated in closed form over the real frame time, so the result is a
 * pure function of (state, target, dt): a 20 fps camera and a 120 fps screen converge the same way,
 * and a long or a dropped frame cannot make the photo jump or overshoot.
 *
 * [halfLifeMs] is how long the remaining distance takes to halve; [deadzone] is the amount of target
 * noise that is ignored while the hand is still, so a resting hand produces a still photo.
 */
data class SmoothChannel(
    val halfLifeMs: Float,
    val deadzone: Float = 0f,
    /** Above this distance the channel is treated as real motion and the deadzone is released. */
    val wakeDistance: Float = deadzone * WAKE_FACTOR
) {
    init {
        require(halfLifeMs > 0f) { "halfLifeMs must be positive" }
        require(deadzone >= 0f && wakeDistance >= 0f) { "thresholds must not be negative" }
    }

    companion object {
        const val WAKE_FACTOR = 3f
    }
}

/**
 * One channel's smoothing state. Pure: [next] returns the new state, nothing is mutated, so the
 * whole carry can be unit-tested frame by frame at any frame rate.
 *
 * [resting] is true while the target stays inside the deadzone: the value is then held exactly,
 * which is what makes a still hand look still instead of trembling.
 */
data class SmoothState(val value: Float, val velocity: Float = 0f, val resting: Boolean = true) {
    fun next(target: Float, dtMs: Float, channel: SmoothChannel): SmoothState {
        if (dtMs <= 0f) return this
        val distance = abs(target - value)
        // Hysteresis: a resting channel only wakes on real motion, a moving one rests again when the
        // target comes back inside the deadzone. One threshold alone would flicker at the boundary.
        // A moving channel only rests once it has also slowed down: on a slow steady motion the spring
        // trails by less than the deadzone, and resting on distance alone would stop and go in steps.
        val awake = if (resting) {
            distance > max(channel.wakeDistance, channel.deadzone)
        } else {
            distance > channel.deadzone || abs(velocity) * REST_WINDOW_MS > channel.deadzone
        }
        if (!awake) return SmoothState(value, 0f, true)
        // Critically damped spring: omega from the half-life, so halfLifeMs halves the distance.
        val omega = LN2 / channel.halfLifeMs
        val dt = min(dtMs, MAX_STEP_MS)
        val decay = exp(-omega * dt)
        val delta = value - target
        // x(t) = target + (delta + (velocity + omega*delta) t) e^(-omega t)
        val c = velocity + omega * delta
        val nextValue = target + (delta + c * dt) * decay
        val nextVelocity = (velocity - c * omega * dt) * decay
        return SmoothState(nextValue, nextVelocity, false)
    }

    companion object {
        private const val LN2 = 0.6931472f

        /** A frame longer than this (a stall, not a slow frame) is integrated as one step of this length. */
        const val MAX_STEP_MS = 64f

        /** A moving channel rests when it would cover less than its deadzone in this long. */
        const val REST_WINDOW_MS = 250f

        fun at(value: Float): SmoothState = SmoothState(value, 0f, true)
    }
}

/** Targets for one carry frame, in display fractions and degrees. */
data class CarryTarget(val x: Float, val y: Float, val scale: Float, val rotationDeg: Float, val tiltXDeg: Float, val tiltYDeg: Float)

/** The smoothed carry pose plus how fast it moves, which is what decides squash and trail. */
data class CarryPose(
    val x: Float,
    val y: Float,
    val scale: Float,
    val rotationDeg: Float,
    val tiltXDeg: Float,
    val tiltYDeg: Float,
    /** Smoothed speed of the centre in display fractions per second. */
    val speed: Float,
    /** True while every channel rests: no squash, no trail, no tilt wobble. */
    val still: Boolean
)

/**
 * Half-lives and deadzones of the carry. A critically damped spring trails a steady motion by
 * 2 / omega = 2.9 half-lives, so 20-22 ms keeps the lag behind a fast hand under 100 ms even with a
 * 30 fps camera. Noise of a still hand is not smoothed away by a slow spring (that would lag) but
 * held by the deadzones: palm size and depth are the noisiest landmarks, so they get the widest.
 */
data class CarrySmoothing(
    val position: SmoothChannel = SmoothChannel(halfLifeMs = 20f, deadzone = 0.0025f),
    val scale: SmoothChannel = SmoothChannel(halfLifeMs = 22f, deadzone = 0.015f),
    val rotation: SmoothChannel = SmoothChannel(halfLifeMs = 22f, deadzone = 1.5f),
    val tilt: SmoothChannel = SmoothChannel(halfLifeMs = 22f, deadzone = 2.2f),
    /** Below this smoothed speed the carry counts as still (display fractions per second). */
    val stillSpeed: Float = 0.06f
)

/**
 * Smooths every carry channel of one photo. Pure in (targets, dt): [CarrySmoother.state] is the only
 * state and [step] returns a new one, so tests can replay any frame-rate pattern deterministically.
 */
data class CarrySmoother(
    val x: SmoothState,
    val y: SmoothState,
    val scale: SmoothState,
    val rotation: SmoothState,
    val tiltX: SmoothState,
    val tiltY: SmoothState,
    val smoothing: CarrySmoothing = CarrySmoothing()
) {
    fun step(target: CarryTarget, dtMs: Float): CarrySmoother = copy(
        x = x.next(target.x, dtMs, smoothing.position),
        y = y.next(target.y, dtMs, smoothing.position),
        scale = scale.next(target.scale, dtMs, smoothing.scale),
        rotation = rotation.next(target.rotationDeg, dtMs, smoothing.rotation),
        tiltX = tiltX.next(target.tiltXDeg, dtMs, smoothing.tilt),
        tiltY = tiltY.next(target.tiltYDeg, dtMs, smoothing.tilt)
    )

    val pose: CarryPose
        get() {
            val speed = hypot(x.velocity, y.velocity) * 1000f
            val resting = x.resting && y.resting && scale.resting && rotation.resting
            return CarryPose(
                x = x.value,
                y = y.value,
                scale = scale.value,
                rotationDeg = rotation.value,
                tiltXDeg = tiltX.value,
                tiltYDeg = tiltY.value,
                speed = speed,
                still = resting || speed < smoothing.stillSpeed
            )
        }

    companion object {
        fun at(target: CarryTarget, smoothing: CarrySmoothing = CarrySmoothing()): CarrySmoother = CarrySmoother(
            x = SmoothState.at(target.x),
            y = SmoothState.at(target.y),
            scale = SmoothState.at(target.scale),
            rotation = SmoothState.at(target.rotationDeg),
            tiltX = SmoothState.at(target.tiltXDeg),
            tiltY = SmoothState.at(target.tiltYDeg),
            smoothing = smoothing
        )
    }
}
