package com.fastshare.app.effects

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private const val HOLD_AFTER_SETTLE_MS = 1200L
private val LANDING_EDGE = 2.dp
private val LandingEdgeShape = InsetShape(LANDING_EDGE, HeldPhotoShape)
private const val RING_START_FACTOR = 0.45f
private const val RING_SPAN_FACTOR = 0.70f
private const val RING_STROKE_DP = 3f
private const val MIN_VISIBLE_ALPHA = 0.005f

/**
 * Receiver side of the whoop: the photo drops in from the top edge, decelerates and lands with a
 * single hop and expanding wave ripple (see [WhoopLanding]). A new [token] (not 0) starts one
 * landing; 0 shows nothing. Zero per-frame allocations, zero recompositions, and zero layout
 * passes: transforms are read solely inside [graphicsLayer] and [drawBehind].
 */
@Composable
fun LandingOverlay(
    token: Int,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
    photoSize: Dp = 160.dp,
    onImpact: () -> Unit = {},
    effectsProfile: EffectsProfile = EffectsPolicy.profileFor(
        sdkInt = Build.VERSION.SDK_INT,
        lowTierDevice = false,
        reducedMotion = reducedMotion
    ),
    onSlowFramesDetected: () -> Unit = {},
    content: @Composable () -> Unit
) {
    val frame = remember { MutableLandingFrame() }
    val frameTick = remember { mutableLongStateOf(0L) }
    val monitor = remember { FrameBudgetMonitor() }
    val impact = rememberUpdatedState(onImpact)
    val currentProfile = rememberUpdatedState(effectsProfile)
    val slowCallback = rememberUpdatedState(onSlowFramesDetected)

    LaunchedEffect(token, reducedMotion) {
        if (token == 0) {
            frame.reset()
            frameTick.longValue = 0L
            return@LaunchedEffect
        }
        val timing = LandingTiming()
        var start = -1L
        var prevMs = -1L
        var impacted = false
        var settled = false
        var slowReported = false
        while (!settled) {
            withFrameMillis { now ->
                if (start < 0L) start = now
                val elapsed = now - start
                val prof = currentProfile.value
                WhoopLanding.render(
                    elapsedMs = elapsed,
                    reducedMotion = reducedMotion,
                    maxGhosts = prof.maxGhosts,
                    timing = timing,
                    out = frame
                )
                if (prevMs >= 0L && !slowReported) {
                    if (monitor.recordFrame((now - prevMs).toFloat())) {
                        slowReported = true
                        slowCallback.value()
                    }
                }
                prevMs = now
                val impactAt = if (reducedMotion) 0L else timing.flightMs
                if (!impacted && elapsed >= impactAt) {
                    impacted = true
                    impact.value()
                }
                settled = frame.settled
                frameTick.longValue = now
            }
        }
        delay(HOLD_AFTER_SETTLE_MS)
        frame.reset()
        frameTick.longValue = -1L
    }

    val ringColor = MaterialTheme.colorScheme.primary
    val ringBrush = remember(effectsProfile.enableShader, ringColor) {
        createRingBrushOrNull(effectsProfile.enableShader, ringColor)
    }
    val ringWarmup = remember(ringBrush) { ShaderWarmup() }

    BoxWithConstraints(modifier) {
        val density = LocalDensity.current.density
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val sizePx = with(LocalDensity.current) { (photoSize + LANDING_EDGE * 2).toPx() }
        val shadowPx = effectsProfile.shadowDp * density
        val enableRing = effectsProfile.enableRing
        val strokePx = RING_STROKE_DP * density
        val ringStroke = remember(strokePx) { Stroke(width = strokePx) }

        if (token != 0) {
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val tick = frameTick.longValue
                        warmRingShader(ringWarmup, ringBrush)
                        if (tick <= 0L || !enableRing || frame.ringAlpha <= MIN_VISIBLE_ALPHA) return@drawBehind
                        val cx = frame.x * w
                        val cy = (frame.y + frame.hopY) * h
                        val radius = sizePx * (RING_START_FACTOR + RING_SPAN_FACTOR * frame.ring)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && ringBrush is AgslRingBrush) {
                            ringBrush.update(cx, cy, radius, strokePx * 1.8f, frame.ringAlpha)
                            drawCircle(
                                brush = ringBrush.brush,
                                radius = radius + strokePx * 3f,
                                center = Offset(cx, cy)
                            )
                        } else {
                            drawCircle(
                                color = ringColor,
                                radius = radius,
                                center = Offset(cx, cy),
                                alpha = frame.ringAlpha,
                                style = ringStroke
                            )
                        }
                    }
            )

            for (i in 0 until WhoopLanding.GHOSTS) {
                LandingLayer(
                    frame = frame,
                    frameTick = frameTick,
                    index = i,
                    w = w,
                    h = h,
                    sizePx = sizePx,
                    size = photoSize,
                    shadowPx = 0f,
                    offscreen = false,
                    content = content
                )
            }
            LandingLayer(
                frame = frame,
                frameTick = frameTick,
                index = -1,
                w = w,
                h = h,
                sizePx = sizePx,
                size = photoSize,
                shadowPx = shadowPx,
                offscreen = true,
                content = content
            )
        }
    }
}

@Composable
private fun LandingLayer(
    frame: MutableLandingFrame,
    frameTick: MutableLongState,
    index: Int,
    w: Float,
    h: Float,
    sizePx: Float,
    size: Dp,
    shadowPx: Float,
    offscreen: Boolean,
    content: @Composable () -> Unit
) {
    Box(
        Modifier
            .size(size + LANDING_EDGE * 2)
            .graphicsLayer {
                val tick = frameTick.longValue
                if (tick <= 0L) {
                    alpha = 0f
                    return@graphicsLayer
                }
                if (index >= 0) {
                    if (index >= frame.trailCount) {
                        alpha = 0f
                        return@graphicsLayer
                    }
                    val g = frame.trail[index]
                    translationX = g.x * w - sizePx / 2f
                    translationY = g.y * h - sizePx / 2f
                    scaleX = g.scale
                    scaleY = g.scale
                    alpha = g.alpha.coerceIn(0f, 1f)
                } else {
                    translationX = frame.x * w - sizePx / 2f
                    translationY = (frame.y + frame.hopY) * h - sizePx / 2f
                    scaleX = frame.scale * frame.across
                    scaleY = frame.scale * frame.stretch
                    alpha = frame.alpha.coerceIn(0f, 1f)
                    shape = LandingEdgeShape
                    clip = false
                    shadowElevation = shadowPx
                    if (offscreen) compositingStrategy = CompositingStrategy.Offscreen
                }
            }
            .padding(LANDING_EDGE)
    ) { content() }
}
