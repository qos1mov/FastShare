package com.fastshare.app.effects

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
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
        // The layer is the photo plus a transparent edge; centring uses the layer size.
        val sizePx = with(LocalDensity.current) { (photoSize + PHOTO_EDGE * 2).toPx() }
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val shadow = GlassSupport.shadowDp(tier).dp
        // Ghosts have no shadow and no turn: a plain fading copy, nothing that adds edges.
        for (i in 0 until WhoopChoreographer.MAX_GHOSTS) {
            PhotoLayer(photoSize, 0.dp, false, { WhoopLayers.ghost(frame.value, i, w, h, sizePx) }, content)
        }
        PhotoLayer(photoSize, shadow, true, { WhoopLayers.main(frame.value, w, h, sizePx) }, content)
    }
}

@Composable
private fun PhotoLayer(size: Dp, shadow: Dp, offscreen: Boolean, transform: () -> LayerTransform, content: @Composable () -> Unit) {
    Box(
        Modifier
            .size(size + PHOTO_EDGE * 2)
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
                // The shadow comes from the same rounded outline as the photo, so it turns with it.
                shape = EdgeShape
                clip = false
                shadowElevation = shadow.toPx()
                // Drawn flat into its own buffer first, then turned and tilted as one filtered image:
                // the rounded clip and the transparent edge give smooth, not stair-stepped, borders.
                if (offscreen) compositingStrategy = CompositingStrategy.Offscreen
            }
            .padding(PHOTO_EDGE)
    ) { content() }
}

/** Transparent margin around the photo inside its layer, for anti-aliased edges when it turns. */
private val PHOTO_EDGE = 2.dp
private val EdgeShape = InsetShape(PHOTO_EDGE, HeldPhotoShape)

/** Perspective depth for the palm tilt, in multiples of the density (keeps the tilt gentle). */
private const val CAMERA_DISTANCE = 12f
