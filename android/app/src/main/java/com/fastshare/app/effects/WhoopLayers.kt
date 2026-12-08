package com.fastshare.app.effects

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Layer transform of one drawn photo, in pixels and degrees. Translation stays fractional: rounding
 * it to whole pixels is what made a slowly carried photo step and shimmer.
 */
data class LayerTransform(
    val translationX: Float,
    val translationY: Float,
    val scaleX: Float,
    val scaleY: Float,
    val rotationZ: Float,
    val rotationX: Float,
    val rotationY: Float,
    val alpha: Float
) {
    companion object {
        val HIDDEN = LayerTransform(0f, 0f, 1f, 1f, 0f, 0f, 0f, 0f)
    }
}

/** Pure mapping from a [WhoopFrame] to the layers of [WhoopOverlay], so it is unit-testable. */
object WhoopLayers {
    /** The held photo; [w], [h] is the overlay size and [sizePx] the photo size in pixels. */
    fun main(f: WhoopFrame, w: Float, h: Float, sizePx: Float): LayerTransform {
        if (!f.visible) return LayerTransform.HIDDEN
        val rad = f.directionDeg * PI.toFloat() / 180f
        val extra = f.stretch - 1f
        val thin = f.across
        val c = abs(cos(rad))
        val s = abs(sin(rad))
        return LayerTransform(
            translationX = f.x * w - sizePx / 2f,
            translationY = f.y * h - sizePx / 2f,
            // Stretch along the motion, thin across it: moving along x stretches x and thins y.
            scaleX = f.scale * (1f + extra * c) * (thin + (1f - thin) * c),
            scaleY = f.scale * (1f + extra * s) * (thin + (1f - thin) * s),
            rotationZ = f.rotationDeg,
            rotationX = f.rotationXDeg,
            rotationY = f.rotationYDeg,
            alpha = f.alpha.coerceIn(0f, 1f)
        )
    }

    /** Trail ghost [index]; hidden when the frame has fewer ghosts. */
    fun ghost(f: WhoopFrame, index: Int, w: Float, h: Float, sizePx: Float): LayerTransform {
        val g = (if (f.visible) f.trail.getOrNull(index) else null) ?: return LayerTransform.HIDDEN
        return LayerTransform(
            translationX = g.x * w - sizePx / 2f,
            translationY = g.y * h - sizePx / 2f,
            scaleX = g.scale,
            scaleY = g.scale,
            rotationZ = 0f,
            rotationX = 0f,
            rotationY = 0f,
            alpha = g.alpha.coerceIn(0f, 1f)
        )
    }
}
