package com.fastshare.app.effects

import com.fastshare.app.gesture.GestureState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.channels.Channel

/**
 * Choreography phases for the sender's carried photo.
 * The hand is only a trigger; pre-authored curves drive the motion at 60/120 Hz.
 */
enum class WhoopPhase { IDLE, PRIME, SNAP, CARRY, FLY, RETURN, BOOMERANG }

data class WhoopTiming(
    val primeMs: Long = 130L,
    val snapMs: Long = 240L,
    val grabRingMs: Long = 380L,
    val flyMs: Long = 340L,
    val returnMs: Long = 180L,
    val trailMs: Long = 160L,
    val reducedFadeMs: Long = 140L,
    /** Failed send: the photo arcs out and comes back like a boomerang. */
    val boomerangMs: Long = 520L,
    val boomerangReach: Float = 0.22f,
    val primeScale: Float = 0.89f,
    val liftScale: Float = 1.15f,
    val flyEndScale: Float = 0.72f,
    val flyTargetX: Float = 1.28f,
    val breathAmplitude: Float = 0.022f,
    val breathPeriodMs: Long = 2800L
)

data class TrailGhost(val x: Float, val y: Float, val scale: Float, val alpha: Float)

/** Pre-allocated mutable ghost slot for zero-allocation per-frame rendering. */
class MutableTrailGhost(var x: Float = 0f, var y: Float = 0f, var scale: Float = 1f, var alpha: Float = 0f) {
    fun set(x: Float, y: Float, scale: Float, alpha: Float) {
        this.x = x
        this.y = y
        this.scale = scale
        this.alpha = alpha
    }
}

/** Immutable snapshot of one frame; used by tests and pure inspections. */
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
    val handOffsetXDp: Float = 0f,
    val handOffsetYDp: Float = 0f,
    val across: Float = 1f,
    val backdropFraction: Float = 0f,
    val shadowFraction: Float = 0f,
    val ringProgress: Float = 0f,
    val ringAlpha: Float = 0f
) {
    val visible: Boolean get() = phase != WhoopPhase.IDLE

    companion object {
        val HIDDEN = WhoopFrame(WhoopPhase.IDLE, 0.5f, 0.5f, 1f, 0f, 1f, 0f, 0f, emptyList())
    }
}

/** Pre-allocated mutable frame buffer updated in place at 60/120 Hz with zero heap allocations. */
class MutableWhoopFrame {
    var phase: WhoopPhase = WhoopPhase.IDLE
    var x: Float = 0.5f
    var y: Float = 0.5f
    var handOffsetXDp: Float = 0f
    var handOffsetYDp: Float = 0f
    var scale: Float = 1f
    var rotationDeg: Float = 0f
    var stretch: Float = 1f
    var across: Float = 1f
    var directionDeg: Float = 0f
    var alpha: Float = 0f
    var backdropFraction: Float = 0f
    var shadowFraction: Float = 0f
    var ringProgress: Float = 0f
    var ringAlpha: Float = 0f
    var trailCount: Int = 0
    val trail: Array<MutableTrailGhost> = Array(WhoopChoreographer.MAX_GHOSTS) { MutableTrailGhost() }

    val visible: Boolean get() = phase != WhoopPhase.IDLE

    fun setHidden() {
        phase = WhoopPhase.IDLE
        x = 0.5f
        y = 0.5f
        handOffsetXDp = 0f
        handOffsetYDp = 0f
        scale = 1f
        rotationDeg = 0f
        stretch = 1f
        across = 1f
        directionDeg = 0f
        alpha = 0f
        backdropFraction = 0f
        shadowFraction = 0f
        ringProgress = 0f
        ringAlpha = 0f
        trailCount = 0
    }

    fun snapshot(): WhoopFrame {
        val ghosts = if (trailCount <= 0) {
            emptyList()
        } else {
            List(trailCount) { i ->
                val g = trail[i]
                TrailGhost(g.x, g.y, g.scale, g.alpha)
            }
        }
        return WhoopFrame(
            phase = phase,
            x = x,
            y = y,
            scale = scale,
            rotationDeg = rotationDeg,
            stretch = stretch,
            directionDeg = directionDeg,
            alpha = alpha,
            trail = ghosts,
            handOffsetXDp = handOffsetXDp,
            handOffsetYDp = handOffsetYDp,
            across = across,
            backdropFraction = backdropFraction,
            shadowFraction = shadowFraction,
            ringProgress = ringProgress,
            ringAlpha = ringAlpha
        )
    }
}

/** Pure timing and easing curves for Hand Mode. Zero Android dependencies. */
object WhoopCurves {
    /** Grab and landing spring: one visible hop (~7%), subsequent ripples negligible. */
    const val SPRING_ZETA = 0.65f
    const val SPRING_CYCLES = 1.6f

    private const val PULLBACK_FRACTION = 0.24f
    private const val PULLBACK_REACH = 0.065f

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

    /**
     * Gentle sinusoidal breathing around [baseScale], starting smoothly at [baseScale] when [elapsedMs] == 0.
     */
    fun breathingScale(elapsedMs: Long, baseScale: Float, amplitude: Float, periodMs: Long): Float {
        if (periodMs <= 0L || amplitude == 0f) return baseScale
        val phase = 2.0 * PI * (elapsedMs.toDouble() / periodMs.toDouble())
        return baseScale * (1f + amplitude * sin(phase).toFloat())
    }

    /**
     * Throw horizontal displacement progress: pulls slightly backward in [0..PULLBACK_FRACTION],
     * passes smoothly through 0, then accelerates rapidly to 1 at t=1.
     */
    fun throwProgress(t: Float, pullbackFraction: Float = PULLBACK_FRACTION, pullbackReach: Float = PULLBACK_REACH): Float {
        val c = clamp01(t)
        if (c < pullbackFraction && pullbackFraction > 0f) {
            val pt = c / pullbackFraction
            return -pullbackReach * sin(PI.toFloat() * pt)
        }
        val denom = (1f - pullbackFraction).coerceAtLeast(1e-4f)
        val lt = (c - pullbackFraction) / denom
        return 0.25f * lt + 0.75f * lt * lt * lt
    }

    /** Normalized [0..1] alpha for a single expanding light ring over normalized time [t]. */
    fun ringAlpha(t: Float): Float {
        val c = clamp01(t)
        if (c <= 0f || c >= 1f) return 0f
        val fadeIn = clamp01(c / 0.14f)
        val fadeOut = (1f - c) * (1f - c)
        return fadeIn * fadeOut * 0.85f
    }
}

/**
 * Drives the sender's photo through prime -> grab snap -> calm breathe carry -> pullback throw / return / boomerang.
 * Call [render] once per display frame for zero-allocation updates, or [frame] for pure snapshots in tests.
 */
class WhoopChoreographer(
    private val timing: WhoopTiming = WhoopTiming(),
    private val reducedMotion: Boolean = false,
    nudgeConfig: HandNudgeConfig = HandNudgeConfig()
) {
    var phase: WhoopPhase = WhoopPhase.IDLE
        private set

    private var phaseStartMs = 0L
    private var carryStartMs = 0L
    private var ringStartMs = -1L
    private var lastNowMs = -1L

    private var originX = 0.5f
    private var originY = 0.5f
    private var fromX = 0.5f
    private var fromY = 0.5f
    private var curX = 0.5f
    private var curY = 0.5f

    private var fromScale = 1f
    private var curScale = 1f
    private var fromBackdrop = 0f
    private var curBackdrop = 0f
    private var fromShadow = 0f
    private var curShadow = 0f
    private var fromAlpha = 0f
    private var curAlpha = 0f

    private var fromOffsetXDp = 0f
    private var fromOffsetYDp = 0f
    private var curOffsetXDp = 0f
    private var curOffsetYDp = 0f

    private var handX = 0.5f
    private var handY = 0.5f
    private val nudge = HandNudgeSmoother(nudgeConfig)

    private var flyStartMs = -1L
    private var flyFromY = 0.5f

    // Pre-allocated ring buffer for throw trail samples (zero per-frame allocations).
    private val sampleTimes = LongArray(SAMPLE_CAPACITY)
    private val sampleX = FloatArray(SAMPLE_CAPACITY)
    private val sampleY = FloatArray(SAMPLE_CAPACITY)
    private val sampleScale = FloatArray(SAMPLE_CAPACITY)
    private var sampleHead = 0
    private var sampleCount = 0

    private val scratchFrame = MutableWhoopFrame()

    /** Conflated wake signal: the overlay sleeps (no vsync requests) until a phase starts. */
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** Suspends without requesting frames while [phase] is IDLE; returns once a phase starts. */
    suspend fun awaitActive() {
        while (phase == WhoopPhase.IDLE) wake.receive()
    }

    /** True when a phase started since the last [awaitActive] or [consumeWake]; for tests. */
    fun consumeWake(): Boolean = wake.tryReceive().isSuccess

    private fun signalWake() {
        wake.trySend(Unit)
    }

    fun reset() {
        phase = WhoopPhase.IDLE
        clearSamples()
        lastNowMs = -1L
        ringStartMs = -1L
        flyStartMs = -1L
        curX = 0.5f
        curY = 0.5f
        curScale = 1f
        curBackdrop = 0f
        curShadow = 0f
        curAlpha = 0f
        curOffsetXDp = 0f
        curOffsetYDp = 0f
        nudge.reset(0.5f, 0.5f)
    }

    /**
     * Hand pose is ignored by design: scale, rotation, and tilt are never taken from the hand.
     * Kept as an explicit no-op so callers cannot accidentally re-couple noisy palm pose.
     */
    @Suppress("UNUSED_PARAMETER")
    fun onPose(logPalmSize: Float, rotationDeg: Float, tiltXDeg: Float, tiltYDeg: Float) = Unit

    fun onHand(x: Float, y: Float) {
        handX = x
        handY = y
    }

    /** Feed every gesture state; [photoX], [photoY] is the resting origin of the picked photo. */
    fun onState(state: GestureState, nowMs: Long, photoX: Float, photoY: Float) {
        val active = phase == WhoopPhase.SNAP || phase == WhoopPhase.CARRY
        when {
            state == GestureState.GRAB_CONFIRMING && (phase == WhoopPhase.IDLE || phase == WhoopPhase.RETURN) -> {
                startPrime(nowMs, photoX, photoY)
            }
            state.carriesPhoto && (phase == WhoopPhase.IDLE || phase == WhoopPhase.PRIME || phase == WhoopPhase.RETURN) -> {
                startSnap(nowMs, photoX, photoY)
            }
            state == GestureState.RELEASED && active -> {
                startLeaving(WhoopPhase.FLY, nowMs)
            }
            !state.carriesPhoto && state != GestureState.RELEASED && active -> {
                startLeaving(WhoopPhase.RETURN, nowMs)
            }
            state != GestureState.GRAB_CONFIRMING && !state.carriesPhoto && phase == WhoopPhase.PRIME -> {
                startLeaving(WhoopPhase.RETURN, nowMs)
            }
        }
    }

    /**
     * The send failed after the photo flew off: it arcs back like a boomerang and lands where it started.
     */
    fun onSendFailed(nowMs: Long) {
        when {
            phase == WhoopPhase.BOOMERANG -> return
            phase != WhoopPhase.IDLE -> {
                fromX = curX
                fromY = curY
                fromScale = curScale
                fromBackdrop = curBackdrop
                fromShadow = curShadow
                fromAlpha = curAlpha
                fromOffsetXDp = curOffsetXDp
                fromOffsetYDp = curOffsetYDp
            }
            flyStartMs >= 0L && nowMs - flyStartMs <= timing.flyMs + BOOMERANG_WINDOW_MS -> {
                fromX = timing.flyTargetX
                fromY = flyFromY
                fromScale = timing.flyEndScale
                fromBackdrop = 0f
                fromShadow = 0.6f
                fromAlpha = 0.9f
                fromOffsetXDp = 0f
                fromOffsetYDp = 0f
            }
            else -> return
        }
        flyStartMs = -1L
        phase = WhoopPhase.BOOMERANG
        signalWake()
        phaseStartMs = nowMs
        lastNowMs = nowMs
        clearSamples()
    }

    /** Zero-allocation frame update writing into [out]. */
    fun render(nowMs: Long, out: MutableWhoopFrame, maxGhosts: Int = MAX_GHOSTS) {
        if (phase == WhoopPhase.IDLE) {
            lastNowMs = nowMs
            out.setHidden()
            return
        }
        val dtMs = if (lastNowMs < 0L) 0L else max(0L, nowMs - lastNowMs)
        lastNowMs = nowMs
        val elapsed = max(0L, nowMs - phaseStartMs)

        when (phase) {
            WhoopPhase.PRIME -> renderPrime(elapsed, out)
            WhoopPhase.SNAP -> renderSnap(nowMs, elapsed, dtMs, out)
            WhoopPhase.CARRY -> renderCarry(nowMs, dtMs, out)
            WhoopPhase.FLY -> renderFly(nowMs, elapsed, out, maxGhosts)
            WhoopPhase.RETURN -> renderReturn(elapsed, out)
            WhoopPhase.BOOMERANG -> renderBoomerang(elapsed, out)
            WhoopPhase.IDLE -> out.setHidden()
        }
    }

    /** Convenience pure snapshot for unit tests. */
    fun frame(nowMs: Long, maxGhosts: Int = MAX_GHOSTS): WhoopFrame {
        render(nowMs, scratchFrame, maxGhosts)
        return scratchFrame.snapshot()
    }

    private fun startPrime(nowMs: Long, photoX: Float, photoY: Float) {
        phase = WhoopPhase.PRIME
        signalWake()
        phaseStartMs = nowMs
        lastNowMs = nowMs
        flyStartMs = -1L
        ringStartMs = -1L
        originX = photoX
        originY = photoY
        fromX = CENTER_X
        fromY = CENTER_Y
        curX = CENTER_X
        curY = CENTER_Y
        fromScale = 1f
        curScale = 1f
        fromBackdrop = 0f
        curBackdrop = 0f
        fromShadow = 0f
        curShadow = 0f
        fromAlpha = 0f
        curAlpha = 0f
        fromOffsetXDp = 0f
        fromOffsetYDp = 0f
        curOffsetXDp = 0f
        curOffsetYDp = 0f
        clearSamples()
    }

    private fun startSnap(nowMs: Long, photoX: Float, photoY: Float) {
        val fromPrime = phase == WhoopPhase.PRIME || phase == WhoopPhase.RETURN
        originX = photoX
        originY = photoY
        fromX = if (fromPrime) curX else photoX
        fromY = if (fromPrime) curY else photoY
        fromScale = if (fromPrime) curScale else 1f
        fromBackdrop = if (fromPrime) curBackdrop else 0f
        fromShadow = if (fromPrime) curShadow else 0f
        fromAlpha = if (fromPrime) curAlpha else 0f
        fromOffsetXDp = 0f
        fromOffsetYDp = 0f
        curX = fromX
        curY = fromY
        curScale = fromScale
        curOffsetXDp = 0f
        curOffsetYDp = 0f
        nudge.reset(anchorX = handX, anchorY = handY)

        phase = WhoopPhase.SNAP
        signalWake()
        phaseStartMs = nowMs
        ringStartMs = nowMs
        flyStartMs = -1L
        lastNowMs = nowMs
        clearSamples()
    }

    private fun startLeaving(next: WhoopPhase, nowMs: Long) {
        flyStartMs = if (next == WhoopPhase.FLY) nowMs else -1L
        flyFromY = curY
        phase = next
        phaseStartMs = nowMs
        fromX = curX
        fromY = curY
        fromScale = curScale
        fromBackdrop = curBackdrop
        fromShadow = curShadow
        fromAlpha = curAlpha
        fromOffsetXDp = curOffsetXDp
        fromOffsetYDp = curOffsetYDp
        clearSamples()
    }

    private fun renderPrime(elapsed: Long, out: MutableWhoopFrame) {
        if (reducedMotion) {
            val t = WhoopCurves.clamp01(elapsed.toFloat() / max(1L, timing.reducedFadeMs))
            curX = CENTER_X
            curY = CENTER_Y
            curScale = 1f
            curAlpha = WhoopCurves.lerp(0f, 0.7f, t)
            curBackdrop = 0f
            curShadow = 0f
            writeFrame(out, WhoopPhase.PRIME, 1f, 1f, 0f, 0f, 0f, 0f)
            return
        }
        val t = WhoopCurves.clamp01(elapsed.toFloat() / max(1L, timing.primeMs))
        val ease = WhoopCurves.easeOutCubic(t)
        curX = CENTER_X
        curY = CENTER_Y
        curScale = WhoopCurves.lerp(1f, timing.primeScale, ease)
        curAlpha = WhoopCurves.clamp01(elapsed.toFloat() / PRIME_FADE_MS) * 0.94f
        curBackdrop = WhoopCurves.lerp(0f, PRIME_BACKDROP, ease)
        curShadow = WhoopCurves.lerp(0f, PRIME_SHADOW, ease)
        curOffsetXDp = 0f
        curOffsetYDp = 0f
        val squash = WhoopCurves.lerp(1f, PRIME_SQUASH, ease)
        val along = Spring.squashAlong(squash)
        val across = Spring.squashAcross(squash)
        writeFrame(out, WhoopPhase.PRIME, along, across, 0f, 0f, 0f, 0f)
    }

    private fun renderSnap(nowMs: Long, elapsed: Long, dtMs: Long, out: MutableWhoopFrame) {
        if (reducedMotion) {
            val t = WhoopCurves.clamp01(elapsed.toFloat() / max(1L, timing.reducedFadeMs))
            curX = CENTER_X
            curY = CENTER_Y
            curScale = 1f
            curAlpha = WhoopCurves.lerp(fromAlpha, 1f, t)
            curBackdrop = 0f
            curShadow = 0f
            curOffsetXDp = 0f
            curOffsetYDp = 0f
            if (t >= 1f) {
                phase = WhoopPhase.CARRY
                carryStartMs = nowMs
            }
            writeFrame(out, WhoopPhase.SNAP, 1f, 1f, 0f, 0f, 0f, 0f)
            return
        }
        val t = if (timing.snapMs <= 0L) 1f else WhoopCurves.clamp01(elapsed.toFloat() / timing.snapMs)
        val p = WhoopCurves.spring(elapsed, timing.snapMs)
        val ease = WhoopCurves.easeOutCubic(t)
        curX = WhoopCurves.lerp(fromX, CENTER_X, p)
        curY = WhoopCurves.lerp(fromY, CENTER_Y, p)
        curScale = WhoopCurves.lerp(fromScale, timing.liftScale, p)
        curAlpha = WhoopCurves.lerp(fromAlpha.coerceAtLeast(0.6f), 1f, WhoopCurves.clamp01(t / 0.35f))
        curBackdrop = WhoopCurves.lerp(fromBackdrop, 1f, ease)
        curShadow = WhoopCurves.lerp(fromShadow, 1f, ease)

        nudge.step(handX, handY, dtMs.toFloat())
        curOffsetXDp = nudge.offsetXDp * ease
        curOffsetYDp = nudge.offsetYDp * ease

        val squash = 1f + (p - t) * SNAP_SQUASH

        val along = Spring.squashAlong(squash)

        val across = Spring.squashAcross(squash)
        val dir = atan2(CENTER_Y - fromY, CENTER_X - fromX) * 180f / PI.toFloat()
        val ringT = computeRingT(nowMs)
        val ringAlpha = WhoopCurves.ringAlpha(ringT)

        if (t >= 1f) {
            phase = WhoopPhase.CARRY
            carryStartMs = nowMs
        }
        writeFrame(out, WhoopPhase.SNAP, along, across, dir, 0f, ringT, ringAlpha)
    }

    private fun renderCarry(nowMs: Long, dtMs: Long, out: MutableWhoopFrame) {
        curX = CENTER_X
        curY = CENTER_Y
        curAlpha = 1f
        if (reducedMotion) {
            curScale = 1f
            curBackdrop = 0f
            curShadow = 0f
            curOffsetXDp = 0f
            curOffsetYDp = 0f
            writeFrame(out, WhoopPhase.CARRY, 1f, 1f, 0f, 0f, 0f, 0f)
            return
        }
        val carryElapsed = max(0L, nowMs - carryStartMs)
        curScale = WhoopCurves.breathingScale(carryElapsed, timing.liftScale, timing.breathAmplitude, timing.breathPeriodMs)
        curBackdrop = 1f
        curShadow = 1f
        nudge.step(handX, handY, dtMs.toFloat())
        curOffsetXDp = nudge.offsetXDp
        curOffsetYDp = nudge.offsetYDp

        val ringT = computeRingT(nowMs)
        val ringAlpha = WhoopCurves.ringAlpha(ringT)
        // Calm breathing + soft shadow only: no rotation, no tilt, no squash, no trail.
        writeFrame(out, WhoopPhase.CARRY, 1f, 1f, 0f, 0f, ringT, ringAlpha)
    }

    private fun renderFly(nowMs: Long, elapsed: Long, out: MutableWhoopFrame, maxGhosts: Int) {
        if (reducedMotion) {
            renderFadeOut(WhoopPhase.FLY, elapsed, out)
            return
        }
        if (elapsed >= timing.flyMs) {
            phase = WhoopPhase.IDLE
            clearSamples()
            out.setHidden()
            return
        }
        val t = WhoopCurves.clamp01(elapsed.toFloat() / timing.flyMs)
        val progress = WhoopCurves.throwProgress(t)
        val travelSpan = timing.flyTargetX - fromX
        curX = fromX + travelSpan * progress

        val launchStart = 0.24f
        val launchT = if (t <= launchStart) 0f else (t - launchStart) / (1f - launchStart)
        curY = fromY - FLY_ARC * sin(PI.toFloat() * launchT)

        if (progress < 0f) {
            val pullNorm = (-progress / 0.065f).coerceIn(0f, 1f)
            curScale = fromScale * (1f - 0.06f * pullNorm)
            curOffsetXDp = fromOffsetXDp
            curOffsetYDp = fromOffsetYDp
        } else {
            curScale = WhoopCurves.lerp(fromScale, timing.flyEndScale, launchT)
            curOffsetXDp = fromOffsetXDp * (1f - launchT)
            curOffsetYDp = fromOffsetYDp * (1f - launchT)
        }

        val stretchVal = if (progress < 0f) {
            1f - 0.07f * (-progress / 0.065f).coerceIn(0f, 1f)
        } else {
            1f + FLY_STRETCH * launchT
        }
        val squash = stretchVal
        val along = Spring.squashAlong(squash)
        val across = Spring.squashAcross(squash)
        curAlpha = if (launchT < FLY_FADE_START) 1f else 1f - (launchT - FLY_FADE_START) / (1f - FLY_FADE_START)
        curBackdrop = WhoopCurves.lerp(fromBackdrop, 0f, WhoopCurves.easeOutCubic(WhoopCurves.clamp01(t / 0.72f)))
        curShadow = WhoopCurves.lerp(fromShadow, 0.3f, launchT)

        writeFrame(out, WhoopPhase.FLY, along, across, 0f, 0f, 0f, 0f)
        if (launchT > 0.02f && maxGhosts > 0) {
            recordAndWriteTrail(nowMs, out, maxGhosts)
        }
    }

    private fun renderReturn(elapsed: Long, out: MutableWhoopFrame) {
        if (reducedMotion) {
            renderFadeOut(WhoopPhase.RETURN, elapsed, out)
            return
        }
        if (elapsed >= timing.returnMs) {
            phase = WhoopPhase.IDLE
            out.setHidden()
            return
        }
        val t = WhoopCurves.clamp01(elapsed.toFloat() / timing.returnMs)
        val p = WhoopCurves.easeOutCubic(t)
        curX = WhoopCurves.lerp(fromX, originX, p)
        curY = WhoopCurves.lerp(fromY, originY, p)
        curScale = WhoopCurves.lerp(fromScale, 1f, p)
        curAlpha = WhoopCurves.lerp(fromAlpha, 0f, p)
        curBackdrop = WhoopCurves.lerp(fromBackdrop, 0f, p)
        curShadow = WhoopCurves.lerp(fromShadow, 0f, p)
        curOffsetXDp = fromOffsetXDp * (1f - p)
        curOffsetYDp = fromOffsetYDp * (1f - p)
        writeFrame(out, WhoopPhase.RETURN, 1f, 1f, 0f, 0f, 0f, 0f)
    }

    private fun renderBoomerang(elapsed: Long, out: MutableWhoopFrame) {
        if (reducedMotion) {
            renderFadeOut(WhoopPhase.BOOMERANG, elapsed, out)
            return
        }
        if (elapsed >= timing.boomerangMs) {
            phase = WhoopPhase.IDLE
            out.setHidden()
            return
        }
        val t = WhoopCurves.clamp01(elapsed.toFloat() / timing.boomerangMs)
        val arc = sin(PI.toFloat() * t)
        val dx = fromX - originX
        val dy = fromY - originY
        val len = max(1e-4f, hypot(dx, dy))
        val reach = timing.boomerangReach * arc
        val settle = WhoopCurves.spring(elapsed, timing.boomerangMs)
        curX = WhoopCurves.lerp(fromX, originX, settle) + dx / len * reach
        curY = WhoopCurves.lerp(fromY, originY, settle) + dy / len * reach - BOOMERANG_ARC_Y * arc
        curScale = WhoopCurves.lerp(fromScale, 1f, settle)
        val spin = BOOMERANG_SPIN_DEG * arc
        curAlpha = if (t < BOOMERANG_FADE_START) {
            WhoopCurves.lerp(fromAlpha.coerceAtLeast(0.85f), 1f, WhoopCurves.clamp01(t / 0.15f))
        } else {
            1f - (t - BOOMERANG_FADE_START) / (1f - BOOMERANG_FADE_START)
        }
        curBackdrop = WhoopCurves.lerp(fromBackdrop, 0f, WhoopCurves.easeOutCubic(t))
        curShadow = WhoopCurves.lerp(fromShadow, 0.2f, t)
        curOffsetXDp = fromOffsetXDp * (1f - settle)
        curOffsetYDp = fromOffsetYDp * (1f - settle)
        writeFrame(out, WhoopPhase.BOOMERANG, 1f, 1f, 0f, spin, 0f, 0f)
    }

    private fun renderFadeOut(which: WhoopPhase, elapsed: Long, out: MutableWhoopFrame) {
        if (elapsed >= timing.reducedFadeMs) {
            phase = WhoopPhase.IDLE
            out.setHidden()
            return
        }
        val t = elapsed.toFloat() / max(1L, timing.reducedFadeMs)
        curAlpha = (1f - t) * fromAlpha.coerceAtLeast(0.7f)
        curBackdrop = 0f
        curShadow = 0f
        curOffsetXDp = 0f
        curOffsetYDp = 0f
        writeFrame(out, which, 1f, 1f, 0f, 0f, 0f, 0f)
    }

    private fun computeRingT(nowMs: Long): Float {
        if (ringStartMs < 0L || timing.grabRingMs <= 0L) return 0f
        val elapsed = nowMs - ringStartMs
        if (elapsed < 0L || elapsed >= timing.grabRingMs) return 0f
        return WhoopCurves.easeOutCubic(elapsed.toFloat() / timing.grabRingMs)
    }

    private fun writeFrame(
        out: MutableWhoopFrame,
        phase: WhoopPhase,
        stretch: Float,
        across: Float,
        directionDeg: Float,
        rotationDeg: Float,
        ringProgress: Float,
        ringAlpha: Float
    ) {
        out.phase = phase
        out.x = curX
        out.y = curY
        out.handOffsetXDp = curOffsetXDp
        out.handOffsetYDp = curOffsetYDp
        out.scale = curScale
        out.rotationDeg = rotationDeg
        out.stretch = stretch
        out.across = across
        out.directionDeg = directionDeg
        out.alpha = curAlpha
        out.backdropFraction = curBackdrop
        out.shadowFraction = curShadow
        out.ringProgress = ringProgress
        out.ringAlpha = ringAlpha
        out.trailCount = 0
    }

    private fun clearSamples() {
        sampleHead = 0
        sampleCount = 0
    }

    private fun pushSample(nowMs: Long, x: Float, y: Float, scale: Float) {
        val tail = (sampleHead + sampleCount) % SAMPLE_CAPACITY
        sampleTimes[tail] = nowMs
        sampleX[tail] = x
        sampleY[tail] = y
        sampleScale[tail] = scale
        if (sampleCount < SAMPLE_CAPACITY) {
            sampleCount++
        } else {
            sampleHead = (sampleHead + 1) % SAMPLE_CAPACITY
        }
        while (sampleCount > 1 && nowMs - sampleTimes[sampleHead] > timing.trailMs) {
            sampleHead = (sampleHead + 1) % SAMPLE_CAPACITY
            sampleCount--
        }
    }

    private fun recordAndWriteTrail(nowMs: Long, out: MutableWhoopFrame, maxGhosts: Int) {
        pushSample(nowMs, out.x, out.y, out.scale)
        val limit = min(maxGhosts, MAX_GHOSTS)
        if (sampleCount <= 1 || limit <= 0) {
            out.trailCount = 0
            return
        }
        var written = 0
        // Walk older samples (excluding the latest sample at sampleCount - 1) from oldest to newest.
        val olderCount = sampleCount - 1
        val step = max(1, (olderCount + limit - 1) / limit)
        var i = 0
        while (i < olderCount && written < limit) {
            val idx = (sampleHead + i) % SAMPLE_CAPACITY
            val sx = sampleX[idx]
            val sy = sampleY[idx]
            if (abs(sx - out.x) + abs(sy - out.y) > MIN_GHOST_DISTANCE) {
                val age = (nowMs - sampleTimes[idx]).toFloat() / max(1L, timing.trailMs)
                val ghostAlpha = TRAIL_ALPHA * (1f - age).coerceIn(0f, 1f) * out.alpha
                out.trail[written].set(sx, sy, sampleScale[idx], ghostAlpha)
                written++
            }
            i += step
        }
        out.trailCount = written
    }

    internal companion object {
        const val CENTER_X = 0.5f
        const val CENTER_Y = 0.5f
        const val PRIME_FADE_MS = 60f
        const val PRIME_BACKDROP = 0.16f
        const val PRIME_SHADOW = 0.35f
        const val PRIME_SQUASH = 0.93f
        const val SNAP_SQUASH = 0.45f
        const val FLY_ARC = 0.04f
        const val FLY_FADE_START = 0.72f
        const val FLY_STRETCH = 0.55f
        const val MIN_GHOST_DISTANCE = 0.005f
        const val MAX_GHOSTS = 4
        const val SAMPLE_CAPACITY = 24
        const val TRAIL_ALPHA = 0.42f
        const val BOOMERANG_SPIN_DEG = 28f
        const val BOOMERANG_ARC_Y = 0.05f
        const val BOOMERANG_FADE_START = 0.80f
        const val BOOMERANG_WINDOW_MS = 3_000L
    }
}

data class LandingTiming(
    val flightMs: Long = 240L,
    val impactMs: Long = 340L,
    val startX: Float = 0.5f,
    val startY: Float = -0.25f,
    val targetX: Float = 0.5f,
    val targetY: Float = 0.5f
)

data class LandingFrame(
    val x: Float,
    val y: Float,
    val scale: Float,
    val hopY: Float,
    val stretch: Float,
    val across: Float,
    val alpha: Float,
    val ring: Float,
    val ringAlpha: Float,
    val trail: List<TrailGhost>,
    val settled: Boolean
)

/** Pre-allocated mutable landing frame for zero-allocation receiver animations. */
class MutableLandingFrame {
    var x: Float = 0.5f
    var y: Float = 0.5f
    var scale: Float = 1f
    var hopY: Float = 0f
    var stretch: Float = 1f
    var across: Float = 1f
    var alpha: Float = 0f
    var ring: Float = 0f
    var ringAlpha: Float = 0f
    var trailCount: Int = 0
    val trail: Array<MutableTrailGhost> = Array(WhoopLanding.GHOSTS) { MutableTrailGhost() }
    var settled: Boolean = false

    fun reset() {
        x = 0.5f
        y = 0.5f
        scale = 1f
        hopY = 0f
        stretch = 1f
        across = 1f
        alpha = 0f
        ring = 0f
        ringAlpha = 0f
        trailCount = 0
        settled = false
    }

    fun snapshot(): LandingFrame {
        val ghosts = if (trailCount <= 0) {
            emptyList()
        } else {
            List(trailCount) { i ->
                val g = trail[i]
                TrailGhost(g.x, g.y, g.scale, g.alpha)
            }
        }
        return LandingFrame(x, y, scale, hopY, stretch, across, alpha, ring, ringAlpha, ghosts, settled)
    }
}

/**
 * Receiver side: the photo drops in from the top edge, decelerates, lands with a single hop
 * and an expanding wave ripple.
 */
object WhoopLanding {
    private const val START_SCALE = 0.72f
    private const val PEAK_SCALE = 1.12f
    private const val FLIGHT_STRETCH = 1.18f
    private const val FADE_IN_FRACTION = 0.22f
    const val GHOSTS = 4
    private const val GHOST_LAG = 0.06f
    private const val HOP_AMPLITUDE = 0.026f
    private const val REDUCED_FADE_MS = 140L

    /** Zero-allocation frame evaluation writing into [out]. */
    fun render(
        elapsedMs: Long,
        reducedMotion: Boolean = false,
        maxGhosts: Int = GHOSTS,
        timing: LandingTiming = LandingTiming(),
        out: MutableLandingFrame
    ) {
        val e = max(0L, elapsedMs)
        if (reducedMotion) {
            val a = WhoopCurves.clamp01(e.toFloat() / REDUCED_FADE_MS)
            out.x = timing.targetX
            out.y = timing.targetY
            out.scale = 1f
            out.hopY = 0f
            out.stretch = 1f
            out.across = 1f
            out.alpha = a
            out.ring = 0f
            out.ringAlpha = 0f
            out.trailCount = 0
            out.settled = e >= REDUCED_FADE_MS
            return
        }
        if (e < timing.flightMs) {
            val t = e.toFloat() / max(1L, timing.flightMs)
            val p = WhoopCurves.easeOutCubic(t)
            val scale = WhoopCurves.lerp(START_SCALE, PEAK_SCALE, p)
            val alpha = WhoopCurves.clamp01(t / FADE_IN_FRACTION)
            val squash = WhoopCurves.lerp(FLIGHT_STRETCH, 1f, p)
            val along = Spring.squashAlong(squash)
            val across = Spring.squashAcross(squash)
            val ghosts = min(maxGhosts.coerceAtLeast(0), GHOSTS)
            for (i in 0 until ghosts) {
                val gp = WhoopCurves.easeOutCubic(max(0f, t - (i + 1) * GHOST_LAG))
                out.trail[i].set(
                    WhoopCurves.lerp(timing.startX, timing.targetX, gp),
                    WhoopCurves.lerp(timing.startY, timing.targetY, gp),
                    scale,
                    0.38f * (1f - (i + 1) / (GHOSTS + 1f)) * alpha
                )
            }
            out.x = WhoopCurves.lerp(timing.startX, timing.targetX, p)
            out.y = WhoopCurves.lerp(timing.startY, timing.targetY, p)
            out.scale = scale
            out.hopY = 0f
            out.stretch = along
            out.across = across
            out.alpha = alpha
            out.ring = 0f
            out.ringAlpha = 0f
            out.trailCount = ghosts
            out.settled = false
            return
        }
        val impactElapsed = e - timing.flightMs
        val u = WhoopCurves.clamp01(impactElapsed.toFloat() / max(1L, timing.impactMs))
        val hop = WhoopCurves.spring(impactElapsed, timing.impactMs)
        val rest = 1f - hop
        out.x = timing.targetX
        out.y = timing.targetY
        out.scale = 1f + (PEAK_SCALE - 1f) * rest
        out.hopY = HOP_AMPLITUDE * rest
        out.stretch = 1f
        out.across = 1f
        out.alpha = 1f
        out.ring = WhoopCurves.easeOutCubic(u)
        out.ringAlpha = (1f - u) * (1f - u) * 0.75f
        out.trailCount = 0
        out.settled = u >= 1f
    }

    /** Convenience pure snapshot for unit tests. */
    fun frame(
        elapsedMs: Long,
        reducedMotion: Boolean = false,
        timing: LandingTiming = LandingTiming(),
        maxGhosts: Int = GHOSTS
    ): LandingFrame {
        val out = MutableLandingFrame()
        render(elapsedMs, reducedMotion, maxGhosts, timing, out)
        return out.snapshot()
    }
}
