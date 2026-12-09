package com.fastshare.app.effects

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Draws the held photo ([content]) following [choreographer] at display refresh rate (60/120 Hz).
 * Zero per-frame allocations, zero recompositions, and zero layout passes: every frame writes
 * into a pre-allocated [MutableWhoopFrame] and transforms are read solely inside [graphicsLayer]
 * and [drawBehind].
 */
@Composable
fun WhoopOverlay(
    choreographer: WhoopChoreographer,
    running: Boolean,
    modifier: Modifier = Modifier,
    photoSize: Dp = 152.dp,
    effectsProfile: EffectsProfile = EffectsPolicy.profileFor(
        sdkInt = Build.VERSION.SDK_INT,
        lowTierDevice = false,
        reducedMotion = false
    ),
    backdropProgress: MutableFloatState? = null,
    onSlowFramesDetected: () -> Unit = {},
    content: @Composable () -> Unit
) {
    val frame = remember { MutableWhoopFrame() }
    val frameTick = remember { mutableLongStateOf(0L) }
    val monitor = remember { FrameBudgetMonitor() }
    val currentProfile = rememberUpdatedState(effectsProfile)
    val slowCallback = rememberUpdatedState(onSlowFramesDetected)

    LaunchedEffect(choreographer, running) {
        if (!running) {
            frame.setHidden()
            backdropProgress?.floatValue = 0f
            frameTick.longValue = 0L
            return@LaunchedEffect
        }
        var prevMs = -1L
        var slowReported = false
        var wasVisible = false
        while (true) {
            if (choreographer.phase == WhoopPhase.IDLE && !wasVisible) {
                // Idle: request no frames at all until a phase starts.
                prevMs = -1L
                choreographer.awaitActive()
            }
            withFrameMillis { now ->
                val prof = currentProfile.value
                choreographer.render(now, frame, prof.maxGhosts)
                backdropProgress?.floatValue = if (prof.enableBackdropDim) frame.backdropFraction else 0f
                if (frame.visible && prevMs >= 0L && !slowReported) {
                    val dt = (now - prevMs).toFloat()
                    if (monitor.recordFrame(dt)) {
                        slowReported = true
                        slowCallback.value()
                    }
                }
                prevMs = if (frame.visible) now else -1L
                wasVisible = frame.visible
                frameTick.longValue += 1L
            }
        }
    }

    val ringColor = MaterialTheme.colorScheme.primary
    val ringBrush = remember(effectsProfile.enableShader, ringColor) {
        createRingBrushOrNull(effectsProfile.enableShader, ringColor)
    }
    val ringWarmup = remember(ringBrush) { ShaderWarmup() }

    BoxWithConstraints(modifier) {
        val density = LocalDensity.current.density
        val sizePx = with(LocalDensity.current) { (photoSize + PHOTO_EDGE * 2).toPx() }
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val shadowPx = effectsProfile.shadowDp * density
        val maxGhosts = effectsProfile.maxGhosts
        val enableRing = effectsProfile.enableRing
        val enableBackdrop = effectsProfile.enableBackdropDim
        val strokePx = RING_STROKE_DP * density
        val ringStroke = remember(strokePx) { Stroke(width = strokePx) }

        val mainTransform = remember { MutableLayerTransform() }
        val ghostTransforms = remember { Array(WhoopChoreographer.MAX_GHOSTS) { MutableLayerTransform() } }

        // Background dim scrim driven purely in graphicsLayer.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    frameTick.longValue
                    alpha = if (enableBackdrop && frame.visible) {
                        (frame.backdropFraction * BACKDROP_DIM_ALPHA).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                }
                .background(Color.Black)
        )

        // Single expanding luminous ring on grab.
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    frameTick.longValue
                    warmRingShader(ringWarmup, ringBrush)
                    if (!enableRing || !frame.visible || frame.ringAlpha <= MIN_VISIBLE_ALPHA) return@drawBehind
                    val cx = frame.x * w + frame.handOffsetXDp * density
                    val cy = frame.y * h + frame.handOffsetYDp * density
                    val radius = sizePx * (RING_START_FACTOR + RING_SPAN_FACTOR * frame.ringProgress)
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

        for (i in 0 until WhoopChoreographer.MAX_GHOSTS) {
            val ghostBuf = ghostTransforms[i]
            PhotoLayer(
                size = photoSize,
                offscreen = false,
                frameTick = frameTick,
                applyTransform = {
                    if (i >= maxGhosts || !frame.visible) {
                        alpha = 0f
                        return@PhotoLayer
                    }
                    WhoopLayers.writeGhost(frame, i, w, h, sizePx, density, ghostBuf)
                    translationX = ghostBuf.translationX
                    translationY = ghostBuf.translationY
                    scaleX = ghostBuf.scaleX
                    scaleY = ghostBuf.scaleY
                    rotationZ = 0f
                    alpha = ghostBuf.alpha
                },
                content = content
            )
        }

        PhotoLayer(
            size = photoSize,
            offscreen = true,
            frameTick = frameTick,
            applyTransform = {
                WhoopLayers.writeMain(frame, w, h, sizePx, density, mainTransform)
                translationX = mainTransform.translationX
                translationY = mainTransform.translationY
                scaleX = mainTransform.scaleX
                scaleY = mainTransform.scaleY
                rotationZ = mainTransform.rotationZ
                alpha = mainTransform.alpha
                shape = EdgeShape
                clip = false
                shadowElevation = if (frame.visible) shadowPx * frame.shadowFraction else 0f
            },
            content = content
        )
    }
}

@Composable
private fun PhotoLayer(
    size: Dp,
    offscreen: Boolean,
    frameTick: MutableLongState,
    applyTransform: androidx.compose.ui.graphics.GraphicsLayerScope.() -> Unit,
    content: @Composable () -> Unit
) {
    Box(
        Modifier
            .size(size + PHOTO_EDGE * 2)
            .graphicsLayer {
                frameTick.longValue
                if (offscreen) compositingStrategy = CompositingStrategy.Offscreen
                applyTransform()
            }
            .padding(PHOTO_EDGE)
    ) { content() }
}

private val PHOTO_EDGE = 2.dp
private val EdgeShape = InsetShape(PHOTO_EDGE, HeldPhotoShape)
private const val BACKDROP_DIM_ALPHA = 0.56f
private const val RING_START_FACTOR = 0.46f
private const val RING_SPAN_FACTOR = 0.90f
private const val RING_STROKE_DP = 3f
private const val MIN_VISIBLE_ALPHA = 0.005f
