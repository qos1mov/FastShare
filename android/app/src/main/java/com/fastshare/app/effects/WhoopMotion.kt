package com.fastshare.app.effects

import com.fastshare.app.gesture.GestureState
import com.fastshare.app.gesture.HandPoseMath
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The grab, carry and release visual (the whoop): the photo snaps onto the hand with a quick
 * overshoot, follows it with a motion trail, and on release streaks off toward the receiver.
 * Pure Kotlin with no Compose or Android types, so every curve is unit-testable.
 * Coordinates are display fractions 0..1 of the Hand Transfer area.
 */
enum class WhoopPhase { IDLE, SNAP, CARRY, FLY, RETURN, BOOMERANG }

data class WhoopTiming(
    val snapMs: Long = 140L,
    val flyMs: Long = 220L,
    val returnMs: Long = 180L,
    val trailMs: Long = 150L,
    val reducedFadeMs: Long = 140L,
    /** Failed send: the photo is thrown out and comes back like a boomerang. */
    val boomerangMs: Long = 520L,
    val boomerangReach: Float = 0.22f,
    val liftScale: Float = 1.18f,
    val flyEndScale: Float = 0.7f,
    val maxTiltDeg: Float = 14f,
    val flyTargetX: Float = 1.2f
)

data class TrailGhost(val x: Float, val y: Float, val scale: Float, val alpha: Float)

data class WhoopFrame(
    val phase: WhoopPhase,
    val x: Float,
    val y: Float,
    val scale: Float,
    val rotationDeg: Float,
    val stretch: Float,
    val directionDeg: Float,
    val alpha: Float,
    val trail: List<TrailGhost>,
    /** Tilt out of the screen that follows the palm; 0 with reduced motion. */
    val rotationXDeg: Float = 0f,
    val rotationYDeg: Float = 0f,
    /**
     * Scale across the motion while [stretch] is along it. Area-preserving squash and
     * stretch, so a photo that stretches also thins; 1 when there is no squash.
     */
    val across: Float = 1f
) {
    val visible: Boolean get() = phase != WhoopPhase.IDLE

    companion object {
        val HIDDEN = WhoopFrame(WhoopPhase.IDLE, 0f, 0f, 1f, 0f, 1f, 0f, 0f, emptyList())
    }
}

object WhoopCurves {
    /** Grab and landing spring: one visible hop (peak about 7%), the rest below a quarter of it. */
    const val SPRING_ZETA = 0.65f

    /** Periods of the spring inside one phase: 1.6 gives exactly one visible hop (about 7%). */
    const val SPRING_CYCLES = 1.6f

    fun clamp01(v: Float): Float = min(1f, max(0f, v))

    fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    fun easeOutCubic(t: Float): Float {
        val u = 1f - clamp01(t)
        return 1f - u * u * u
    }

    fun easeInCubic(t: Float): Float {
        val c = clamp01(t)
        return c * c * c
    }

    /**
     * Spring progress for a phase of [durationMs]: one visible hop, settled by the end.
     * Pure in elapsed time, so a dropped frame cannot shift it.
     */
    fun spring(elapsedMs: Long, durationMs: Long): Float {
        if (durationMs <= 0L) return 1f
        val seconds = durationMs / 1000f
        // One hop inside the phase: omega is tied to the duration (SPRING_CYCLES periods), and the
        // value is normalised so the phase ends exactly at 1 instead of short of it.
        val omega = SPRING_CYCLES * 2f * PI.toFloat() / seconds
        val end = Spring.position(seconds, SPRING_ZETA, omega)
        if (end <= 0f) return 1f
        val raw = Spring.position(clamp01(elapsedMs / 1000f / seconds) * seconds, SPRING_ZETA, omega)
        return raw / end
    }

    /** Fast approach with one short overshoot; 0 at t=0 and exactly 1 at t=1. */
    fun easeOutBack(t: Float, overshoot: Float = 1.70158f): Float {
        val c = clamp01(t) - 1f
        return 1f + (overshoot + 1f) * c * c * c + overshoot * c * c
    }
}

/** Drives one photo through grab, carry and release. Call [frame] once per rendered frame. */
class WhoopChoreographer(
    private val timing: WhoopTiming = WhoopTiming(),
    private val reducedMotion: Boolean = false,
    private val smoothing: CarrySmoothing = CarrySmoothing()
) {
    var phase: WhoopPhase = WhoopPhase.IDLE
        private set

    private var phaseStartMs = 0L
    private var lastNowMs = -1L
    private var fromX = 0f
    private var fromY = 0f
    private var originX = 0f
    private var originY = 0f
    private var handX = 0.5f
    private var handY = 0.5f
    private var curX = 0f
    private var curY = 0f
    private var tiltDeg = 0f
    private var curScale = 1f
    private var fromScale = 1f
    private var curPoseRot = 0f
    private var fromPoseRot = 0f
    private var handLogSize: Float? = null
    private var grabLogSize: Float? = null
    private var handRotation: Float? = null
    private var grabRotation: Float? = null
    private var handTiltX = 0f
    private var handTiltY = 0f
    private var smoother: CarrySmoother? = null
    private var carryStill = true
    private val samples = ArrayDeque<Sample>()

    /** When the last throw started (-1 when none) and its height, so a late failure can still bring it back. */
    private var flyStartMs = -1L
    private var flyFromY = 0f

    private data class Sample(val timeMs: Long, val x: Float, val y: Float, val scale: Float)

    fun reset() {
        phase = WhoopPhase.IDLE
        samples.clear()
        lastNowMs = -1L
        handLogSize = null
        grabLogSize = null
        handRotation = null
        grabRotation = null
        handTiltX = 0f
        handTiltY = 0f
        curScale = 1f
        curPoseRot = 0f
        flyStartMs = -1L
        smoother = null
        carryStill = true
    }

    /**
     * Palm pose from [com.fastshare.app.gesture.HandPoseTracker]. While a photo is held its scale and
     * turn follow the palm relative to the moment of the grab (scale clamped to 0.4-2.2).
     */
    fun onPose(logPalmSize: Float, rotationDeg: Float, tiltXDeg: Float, tiltYDeg: Float) {
        handLogSize = logPalmSize
        handRotation = rotationDeg
        handTiltX = tiltXDeg
        handTiltY = tiltYDeg
        val active = phase == WhoopPhase.SNAP || phase == WhoopPhase.CARRY
        if (active && grabLogSize == null) {
            grabLogSize = logPalmSize
            grabRotation = rotationDeg
        }
    }

    private fun poseScale(): Float {
        val now = handLogSize ?: return 1f
        val grab = grabLogSize ?: return 1f
        return HandPoseMath.scaleOf((now - grab).toDouble()).toFloat()
    }

    private fun poseRotation(): Float {
        val now = handRotation ?: return 0f
        val grab = grabRotation ?: return 0f
        return (now - grab).coerceIn(-MAX_POSE_TURN_DEG, MAX_POSE_TURN_DEG)
    }

    private fun tiltX(): Float = if (reducedMotion) 0f else handTiltX

    private fun tiltY(): Float = if (reducedMotion) 0f else handTiltY

    fun onHand(x: Float, y: Float) {
        handX = x
        handY = y
    }

    /** Feed every gesture state; [photoX], [photoY] is where the photo sits before the grab. */
    fun onState(state: GestureState, nowMs: Long, photoX: Float, photoY: Float) {
        val active = phase == WhoopPhase.SNAP || phase == WhoopPhase.CARRY
        when {
            state.carriesPhoto && phase == WhoopPhase.IDLE -> startSnap(nowMs, photoX, photoY)
            state == GestureState.RELEASED && active -> startLeaving(WhoopPhase.FLY, nowMs)
            !state.carriesPhoto && state != GestureState.RELEASED && active -> startLeaving(WhoopPhase.RETURN, nowMs)
        }
    }

    /**
     * The send failed after the photo had already flown off: it comes back like a boomerang and
     * lands where it was picked up. Also when the throw already ended, if the failure comes within
     * [BOOMERANG_WINDOW_MS]; later than that it is ignored.
     */
    fun onSendFailed(nowMs: Long) {
        when {
            phase == WhoopPhase.BOOMERANG -> return
            phase != WhoopPhase.IDLE -> {
                fromX = curX
                fromY = curY
                fromScale = curScale
                fromPoseRot = curPoseRot
            }
            // A send usually fails after the throw already left the screen: it comes back from where it ended.
            flyStartMs >= 0L && nowMs - flyStartMs <= timing.flyMs + BOOMERANG_WINDOW_MS -> {
                fromX = timing.flyTargetX
                fromY = flyFromY
                fromScale = timing.flyEndScale
                fromPoseRot = 0f
            }
            else -> return
        }
        flyStartMs = -1L
        phase = WhoopPhase.BOOMERANG
        phaseStartMs = nowMs
        lastNowMs = nowMs
    }

    fun frame(nowMs: Long): WhoopFrame {
        if (phase == WhoopPhase.IDLE) {
            lastNowMs = nowMs
            return WhoopFrame.HIDDEN
        }
        val dtMs = if (lastNowMs < 0) 0L else max(0L, nowMs - lastNowMs)
        lastNowMs = nowMs
        val elapsed = nowMs - phaseStartMs
        val base = when (phase) {
            WhoopPhase.SNAP -> snapFrame(elapsed)
            WhoopPhase.CARRY -> carryFrame(dtMs)
            WhoopPhase.FLY -> flyFrame(elapsed)
            WhoopPhase.RETURN -> returnFrame(elapsed)
            WhoopPhase.BOOMERANG -> boomerangFrame(elapsed)
            WhoopPhase.IDLE -> WhoopFrame.HIDDEN
        }
        if (!base.visible) {
            samples.clear()
            return base
        }
        return withTrail(base, nowMs)
    }

    private fun startSnap(nowMs: Long, photoX: Float, photoY: Float) {
        phase = WhoopPhase.SNAP
        phaseStartMs = nowMs
        flyStartMs = -1L
        lastNowMs = nowMs
        originX = photoX
        originY = photoY
        fromX = photoX
        fromY = photoY
        curX = photoX
        curY = photoY
        tiltDeg = 0f
        samples.clear()
        grabLogSize = handLogSize
        grabRotation = handRotation
        curScale = 1f
        curPoseRot = 0f
        smoother = null
        carryStill = true
    }

    private fun startLeaving(next: WhoopPhase, nowMs: Long) {
        flyStartMs = if (next == WhoopPhase.FLY) nowMs else -1L
        flyFromY = curY
        phase = next
        phaseStartMs = nowMs
        fromX = curX
        fromY = curY
        fromScale = curScale
        fromPoseRot = curPoseRot
    }

    private fun snapFrame(elapsed: Long): WhoopFrame {
        val t = if (reducedMotion || timing.snapMs <= 0L) 1f else WhoopCurves.clamp01(elapsed.toFloat() / timing.snapMs)
        // A spring, so the photo arrives in the hand with one hop instead of a dead stop.
        val p = if (reducedMotion) 1f else WhoopCurves.spring(elapsed, timing.snapMs)
        curX = WhoopCurves.lerp(fromX, handX, p)
        curY = WhoopCurves.lerp(fromY, handY, p)
        if (t >= 1f) phase = WhoopPhase.CARRY
        val scale = WhoopCurves.lerp(1f, timing.liftScale * poseScale(), p)
        curScale = scale
        curPoseRot = poseRotation() * p
        // Squash and stretch: ahead of the spring the photo stretches, behind it squashes, area kept.
        val (along, across) = if (reducedMotion) {
            1f to 1f
        } else {
            Spring.squashStretch(1f + (p - WhoopCurves.clamp01(t)) * SNAP_SQUASH)
        }
        return WhoopFrame(
            WhoopPhase.SNAP, curX, curY, scale, curPoseRot, along, snapDirectionDeg(), 1f, emptyList(),
            tiltX() * p, tiltY() * p, across
        )
    }

    /** Direction from the photo's origin to the hand, so the squash lies along the travel. */
    private fun snapDirectionDeg(): Float = atan2(handY - originY, handX - originX) * 180f / PI.toFloat()

    /**
     * The carry: every channel (position, scale, turn, tilt) is smoothed in real frame time by
     * [CarrySmoother], so a 20-30 fps camera still draws smoothly at 60 or 120 fps and a still hand
     * holds the photo still. Squash, lean and trail only appear once the smoother reports motion.
     */
    private fun carryFrame(dtMs: Long): WhoopFrame {
        val target = carryTarget()
        if (reducedMotion) {
            smoother = CarrySmoother.at(target, smoothing)
            curX = target.x
            curY = target.y
            curScale = target.scale
            curPoseRot = target.rotationDeg
            tiltDeg = 0f
            return WhoopFrame(
                WhoopPhase.CARRY, curX, curY, curScale, curPoseRot, 1f, 0f, 1f, emptyList(), 0f, 0f
            )
        }
        // First carry frame: the position continues from where the snap left it; scale, turn and tilt
        // already equal the snap's end values, so they start on the target.
        val next = (smoother ?: CarrySmoother.at(target.copy(x = curX, y = curY), smoothing)).step(target, dtMs.toFloat())
        smoother = next
        val pose = next.pose
        curX = pose.x
        curY = pose.y
        curScale = pose.scale
        curPoseRot = pose.rotationDeg
        // A resting hand gets no lean, no stretch and no trail at all: that is the trembling.
        val vx = next.x.velocity * 1000f
        val vy = next.y.velocity * 1000f
        var stretch = 1f
        var direction = 0f
        if (pose.still) {
            tiltDeg = 0f
        } else {
            tiltDeg = (vx * TILT_PER_SPEED).coerceIn(-timing.maxTiltDeg, timing.maxTiltDeg)
            stretch = 1f + min(MAX_CARRY_STRETCH, pose.speed * STRETCH_PER_SPEED)
            direction = atan2(vy, vx) * 180f / PI.toFloat()
        }
        carryStill = pose.still
        return WhoopFrame(
            WhoopPhase.CARRY, curX, curY, curScale, tiltDeg + curPoseRot, stretch, direction, 1f, emptyList(),
            pose.tiltXDeg, pose.tiltYDeg
        )
    }

    private fun carryTarget(): CarryTarget = CarryTarget(
        x = handX,
        y = handY,
        scale = timing.liftScale * poseScale(),
        rotationDeg = poseRotation(),
        tiltXDeg = tiltX(),
        tiltYDeg = tiltY()
    )

    private fun flyFrame(elapsed: Long): WhoopFrame {
        if (reducedMotion) return fadeOut(WhoopPhase.FLY, elapsed)
        if (elapsed >= timing.flyMs) {
            phase = WhoopPhase.IDLE
            return WhoopFrame.HIDDEN
        }
        val t = WhoopCurves.clamp01(elapsed.toFloat() / timing.flyMs)
        val p = WhoopCurves.easeInCubic(t)
        val x = WhoopCurves.lerp(fromX, timing.flyTargetX, p)
        val y = fromY - FLY_ARC * sin(PI.toFloat() * t)
        val scale = WhoopCurves.lerp(fromScale, timing.flyEndScale, t)
        val alpha = if (t < FLY_FADE_START) 1f else 1f - (t - FLY_FADE_START) / (1f - FLY_FADE_START)
        return WhoopFrame(WhoopPhase.FLY, x, y, scale, WhoopCurves.lerp(fromPoseRot, 0f, t), 1f + FLY_STRETCH * t, 0f, alpha, emptyList())
    }

    private fun returnFrame(elapsed: Long): WhoopFrame {
        if (reducedMotion) return fadeOut(WhoopPhase.RETURN, elapsed)
        if (elapsed >= timing.returnMs) {
            phase = WhoopPhase.IDLE
            return WhoopFrame.HIDDEN
        }
        val t = WhoopCurves.clamp01(elapsed.toFloat() / timing.returnMs)
        val p = WhoopCurves.easeOutCubic(t)
        val x = WhoopCurves.lerp(fromX, originX, p)
        val y = WhoopCurves.lerp(fromY, originY, p)
        return WhoopFrame(
            WhoopPhase.RETURN, x, y,
            WhoopCurves.lerp(
                fromScale,
                1f,
                p
            ),
            WhoopCurves.lerp(fromPoseRot, 0f, p), 1f, 0f, 1f, emptyList()
        )
    }

    /**
     * Out along the throw, then back to the pick-up point and a short settle there. Reduced motion
     * keeps it in place and only fades, like the other leaving phases.
     */
    private fun boomerangFrame(elapsed: Long): WhoopFrame {
        if (reducedMotion) return fadeOut(WhoopPhase.BOOMERANG, elapsed)
        if (elapsed >= timing.boomerangMs) {
            phase = WhoopPhase.IDLE
            return WhoopFrame.HIDDEN
        }
        val t = WhoopCurves.clamp01(elapsed.toFloat() / timing.boomerangMs)
        // One arc out and back: sin goes 0 -> 1 -> 0 over the phase.
        val out = sin(PI.toFloat() * t)
        val dx = fromX - originX
        val dy = fromY - originY
        val len = max(1e-4f, hypot(dx, dy))
        val reach = timing.boomerangReach * out
        val settle = WhoopCurves.spring(elapsed, timing.boomerangMs)
        val baseX = WhoopCurves.lerp(fromX, originX, settle)
        val baseY = WhoopCurves.lerp(fromY, originY, settle)
        val x = baseX + dx / len * reach
        val y = baseY + dy / len * reach
        val scale = WhoopCurves.lerp(fromScale, 1f, settle)
        val spin = WhoopCurves.lerp(fromPoseRot, 0f, settle) + BOOMERANG_SPIN_DEG * out
        val alpha = if (t < BOOMERANG_FADE_START) 1f else 1f - (t - BOOMERANG_FADE_START) / (1f - BOOMERANG_FADE_START)
        return WhoopFrame(WhoopPhase.BOOMERANG, x, y, scale, spin, 1f, 0f, alpha, emptyList())
    }

    /** Reduced motion: no travel, only a short fade where the photo was. */
    private fun fadeOut(which: WhoopPhase, elapsed: Long): WhoopFrame {
        if (elapsed >= timing.reducedFadeMs) {
            phase = WhoopPhase.IDLE
            return WhoopFrame.HIDDEN
        }
        val alpha = 1f - elapsed.toFloat() / timing.reducedFadeMs
        return WhoopFrame(which, fromX, fromY, fromScale, 0f, 1f, 0f, alpha, emptyList())
    }

    private fun withTrail(base: WhoopFrame, nowMs: Long): WhoopFrame {
        if (reducedMotion) return base
        // A photo resting in a still hand has no trail: ghosts on an unmoving photo look like fringing.
        if (base.phase == WhoopPhase.CARRY && carryStill) {
            samples.clear()
            samples.addLast(Sample(nowMs, base.x, base.y, base.scale))
            return base
        }
        samples.addLast(Sample(nowMs, base.x, base.y, base.scale))
        while (samples.size > 1 && nowMs - samples.first().timeMs > timing.trailMs) samples.removeFirst()
        val older = samples.toList().dropLast(1)
            .filter { abs(it.x - base.x) + abs(it.y - base.y) > MIN_GHOST_DISTANCE }
        val step = max(1, (older.size + MAX_GHOSTS - 1) / MAX_GHOSTS)
        val ghosts = older.filterIndexed { i, _ -> i % step == 0 }.map {
            val age = (nowMs - it.timeMs).toFloat() / timing.trailMs
            TrailGhost(it.x, it.y, it.scale, TRAIL_ALPHA * (1f - age).coerceIn(0f, 1f) * base.alpha)
        }
        return base.copy(trail = ghosts)
    }

    internal companion object {
        const val TILT_PER_SPEED = 12f
        const val STRETCH_PER_SPEED = 0.2f
        const val MAX_CARRY_STRETCH = 0.3f
        const val FLY_ARC = 0.04f
        const val FLY_FADE_START = 0.75f
        const val FLY_STRETCH = 0.8f
        const val MIN_GHOST_DISTANCE = 0.004f
        const val MAX_GHOSTS = 6
        const val TRAIL_ALPHA = 0.45f
        const val MAX_POSE_TURN_DEG = 180f
        const val SNAP_SQUASH = 0.9f
        const val BOOMERANG_SPIN_DEG = 28f
        const val BOOMERANG_FADE_START = 0.82f

        /** A failure later than this after the throw ended is only reported, the photo does not come back. */
        const val BOOMERANG_WINDOW_MS = 3_000L
    }
}

data class LandingTiming(
    val flightMs: Long = 200L,
    val impactMs: Long = 240L,
    val startX: Float = -0.25f,
    val targetX: Float = 0.5f,
    val targetY: Float = 0.5f
)

data class LandingFrame(
    val x: Float,
    val y: Float,
    val scale: Float,
    val shakeX: Float,
    val alpha: Float,
    val ring: Float,
    val trail: List<TrailGhost>,
    val settled: Boolean
)

/** Receiver side: the photo streaks in from the sender edge, decelerates, lands with a soft impact. */
object WhoopLanding {
    private const val START_SCALE = 0.7f
    private const val PEAK_SCALE = 1.12f
    private const val FADE_IN_FRACTION = 0.2f
    private const val GHOSTS = 4
    private const val GHOST_LAG = 0.06f
    private const val SHAKE_AMPLITUDE = 0.012f
    private const val REDUCED_FADE_MS = 140L

    fun frame(elapsedMs: Long, reducedMotion: Boolean = false, timing: LandingTiming = LandingTiming()): LandingFrame {
        val e = max(0L, elapsedMs)
        if (reducedMotion) {
            val a = WhoopCurves.clamp01(e.toFloat() / REDUCED_FADE_MS)
            return LandingFrame(timing.targetX, timing.targetY, 1f, 0f, a, 0f, emptyList(), e >= REDUCED_FADE_MS)
        }
        if (e < timing.flightMs) {
            val t = e.toFloat() / timing.flightMs
            val p = WhoopCurves.easeOutCubic(t)
            val scale = WhoopCurves.lerp(START_SCALE, PEAK_SCALE, p)
            val alpha = WhoopCurves.clamp01(t / FADE_IN_FRACTION)
            val ghosts = (1..GHOSTS).map { i ->
                val gp = WhoopCurves.easeOutCubic(max(0f, t - i * GHOST_LAG))
                TrailGhost(
                    WhoopCurves.lerp(timing.startX, timing.targetX, gp),
                    timing.targetY,
                    scale,
                    0.4f * (1f - i / (GHOSTS + 1f)) * alpha
                )
            }
            return LandingFrame(WhoopCurves.lerp(timing.startX, timing.targetX, p), timing.targetY, scale, 0f, alpha, 0f, ghosts, false)
        }
        val u = WhoopCurves.clamp01((e - timing.flightMs).toFloat() / timing.impactMs)
        // One hop: the spring overshoots once and settles, instead of shaking several times.
        val hop = WhoopCurves.spring(e - timing.flightMs, timing.impactMs)
        val rest = 1f - hop
        val scale = 1f + (PEAK_SCALE - 1f) * rest
        val shake = SHAKE_AMPLITUDE * rest
        return LandingFrame(timing.targetX, timing.targetY, scale, shake, 1f, u, emptyList(), u >= 1f)
    }
}
