package com.fastshare.app.effects

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Draws the held photo ([content]) following [choreographer]: snap onto the hand, carry with a
 * motion trail, streak away on release. Decorative only; the gesture status text stays the
 * accessible signal. The frame loop runs only while [running].
 * Callers must feed the choreographer with android.os.SystemClock.uptimeMillis() times.
 */
@Composable
fun WhoopOverlay(
    choreographer: WhoopChoreographer,
    running: Boolean,
    modifier: Modifier = Modifier,
    photoSize: Dp = 96.dp,
    tier: GlassTier = GlassTier.PLAIN,
    content: @Composable () -> Unit
) {
    var frame by remember { mutableStateOf(WhoopFrame.HIDDEN) }
    LaunchedEffect(choreographer, running) {
        if (!running) {
            frame = WhoopFrame.HIDDEN
            return@LaunchedEffect
        }
        while (true) {
            withFrameMillis { frame = choreographer.frame(it) }
        }
    }
    BoxWithConstraints(modifier) {
        val sizePx = with(LocalDensity.current) { photoSize.toPx() }
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val current = frame
        if (current.visible) {
            current.trail.forEach { g ->
                PhotoLayer(g.x, g.y, g.scale, 1f, 1f, 0f, 0f, 0f, g.alpha, w, h, sizePx, photoSize, GlassTier.PLAIN, content)
            }
            val rad = current.directionDeg * PI.toFloat() / 180f
            val extra = current.stretch - 1f
            val thin = current.across
            val sx = current.scale * (1f + extra * abs(cos(rad))) * (thin + (1f - thin) * abs(sin(rad)))
            val sy = current.scale * (1f + extra * abs(sin(rad))) * (thin + (1f - thin) * abs(cos(rad)))
            PhotoLayer(
                current.x, current.y, 1f, sx, sy,
                current.rotationDeg, current.rotationXDeg, current.rotationYDeg,
                current.alpha, w, h, sizePx, photoSize, tier, content
            )
        }
    }
}

@Composable
private fun PhotoLayer(
    x: Float,
    y: Float,
    ghostScale: Float,
    scaleX: Float,
    scaleY: Float,
    rotation: Float,
    rotationX: Float,
    rotationY: Float,
    alpha: Float,
    w: Float,
    h: Float,
    sizePx: Float,
    size: Dp,
    tier: GlassTier,
    content: @Composable () -> Unit
) {
    Box(
        Modifier
            .offset { IntOffset((x * w - sizePx / 2f).roundToInt(), (y * h - sizePx / 2f).roundToInt()) }
            .size(size)
            .glassSurface(tier)
            .graphicsLayer {
                this.scaleX = scaleX * ghostScale
                this.scaleY = scaleY * ghostScale
                rotationZ = rotation
                this.rotationX = rotationX
                this.rotationY = rotationY
                cameraDistance = CAMERA_DISTANCE * density
                this.alpha = alpha.coerceIn(0f, 1f)
            }
    ) { GlassBacked(tier) { content() } }
}

/** Perspective depth for the palm tilt, in multiples of the density (keeps the tilt gentle). */
private const val CAMERA_DISTANCE = 12f
