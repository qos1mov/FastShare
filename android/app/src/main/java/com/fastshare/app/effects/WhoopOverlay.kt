package com.fastshare.app.effects

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Draws the held photo ([content]) following [choreographer]: snap onto the hand, carry with a
 * motion trail, streak away on release. Decorative only; the gesture status text stays the
 * accessible signal. The frame loop runs only while [running].
 *
 * The frame is read only inside graphicsLayer blocks, so a new frame redraws the layers without
 * recomposing or re-laying out anything, and the translation keeps its sub-pixel part.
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
    val frame = remember { mutableStateOf(WhoopFrame.HIDDEN) }
    LaunchedEffect(choreographer, running) {
        if (!running) {
            frame.value = WhoopFrame.HIDDEN
            return@LaunchedEffect
        }
        while (true) {
            withFrameMillis { frame.value = choreographer.frame(it) }
        }
    }
    BoxWithConstraints(modifier) {
        val sizePx = with(LocalDensity.current) { photoSize.toPx() }
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        for (i in 0 until WhoopChoreographer.MAX_GHOSTS) {
            PhotoLayer(photoSize, GlassTier.PLAIN, { WhoopLayers.ghost(frame.value, i, w, h, sizePx) }, content)
        }
        PhotoLayer(photoSize, tier, { WhoopLayers.main(frame.value, w, h, sizePx) }, content)
    }
}

@Composable
private fun PhotoLayer(size: Dp, tier: GlassTier, transform: () -> LayerTransform, content: @Composable () -> Unit) {
    Box(
        Modifier
            .size(size)
            // Transform first, so the shadow below moves, turns and tilts together with the photo.
            .graphicsLayer {
                val t = transform()
                translationX = t.translationX
                translationY = t.translationY
                scaleX = t.scaleX
                scaleY = t.scaleY
                rotationZ = t.rotationZ
                rotationX = t.rotationX
                rotationY = t.rotationY
                cameraDistance = CAMERA_DISTANCE * density
                alpha = t.alpha
            }
            .glassSurface(tier)
    ) { GlassBacked(tier) { content() } }
}

/** Perspective depth for the palm tilt, in multiples of the density (keeps the tilt gentle). */
private const val CAMERA_DISTANCE = 12f
