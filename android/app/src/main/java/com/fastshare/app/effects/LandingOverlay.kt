package com.fastshare.app.effects

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private const val GHOST_LAYERS = 4
private const val HOLD_AFTER_SETTLE_MS = 1200L

/**
 * Receiver side of the whoop: the photo streaks in from the sender edge, decelerates and lands with a
 * soft impact (see [WhoopLanding]). A new [token] (not 0) starts one landing; 0 shows nothing.
 * The frame is read only inside layout and draw lambdas, so a frame never recomposes this overlay.
 * Decorative: the status text stays the accessible signal.
 */
@Composable
fun LandingOverlay(
    token: Int,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
    photoSize: Dp = 160.dp,
    onImpact: () -> Unit = {},
    tier: GlassTier = GlassTier.PLAIN,
    content: @Composable () -> Unit
) {
    val frame = remember { mutableStateOf<LandingFrame?>(null) }
    val impact = rememberUpdatedState(onImpact)
    LaunchedEffect(token, reducedMotion) {
        if (token == 0) {
            frame.value = null
            return@LaunchedEffect
        }
        val timing = LandingTiming()
        var start = -1L
        var impacted = false
        var settled = false
        while (!settled) {
            withFrameMillis { now ->
                if (start < 0L) start = now
                val elapsed = now - start
                val f = WhoopLanding.frame(elapsed, reducedMotion, timing)
                if (!impacted && elapsed >= timing.flightMs) {
                    impacted = true
                    if (!reducedMotion) impact.value()
                }
                frame.value = f
                settled = f.settled
            }
        }
        delay(HOLD_AFTER_SETTLE_MS)
        frame.value = null
    }
    val ring = MaterialTheme.colorScheme.primary
    BoxWithConstraints(modifier) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val sizePx = with(LocalDensity.current) { photoSize.toPx() }
        if (token != 0) {
            for (i in 0 until GHOST_LAYERS) LandingLayer(frame, i, w, h, sizePx, photoSize, ring, GlassTier.PLAIN, content)
            LandingLayer(frame, -1, w, h, sizePx, photoSize, ring, tier, content)
        }
    }
}

@Composable
private fun LandingLayer(
    frame: State<LandingFrame?>,
    index: Int,
    w: Float,
    h: Float,
    sizePx: Float,
    size: Dp,
    ringColor: Color,
    tier: GlassTier,
    content: @Composable () -> Unit
) {
    Box(
        Modifier
            .offset {
                val f = frame.value
                if (f == null) {
                    IntOffset.Zero
                } else {
                    val g = if (index >= 0) f.trail.getOrNull(index) else null
                    val x = (g?.x ?: f.x) + (if (index < 0) f.shakeX else 0f)
                    val y = g?.y ?: f.y
                    IntOffset((x * w - sizePx / 2f).roundToInt(), (y * h - sizePx / 2f).roundToInt())
                }
            }
            .size(size)
            .glassSurface(tier)
            .graphicsLayer {
                val f = frame.value
                val g = if (f != null && index >= 0) f.trail.getOrNull(index) else null
                val s = g?.scale ?: f?.scale ?: 1f
                scaleX = s
                scaleY = s
                alpha = (g?.alpha ?: f?.alpha ?: 0f).coerceIn(0f, 1f)
            }
            .drawBehind {
                val f = frame.value
                if (index < 0 && f != null && f.ring > 0f && f.ring < 1f) {
                    drawCircle(
                        color = ringColor,
                        radius = this.size.minDimension * (0.5f + 0.6f * f.ring),
                        alpha = (1f - f.ring) * 0.6f,
                        style = Stroke(width = 3.dp.toPx())
                    )
                }
            }
    ) { GlassBacked(tier) { content() } }
}
